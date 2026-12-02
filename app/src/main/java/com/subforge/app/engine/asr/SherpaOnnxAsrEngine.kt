package com.subforge.app.engine.asr

import android.content.Context
import android.net.Uri
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.subforge.app.data.model.AsrArchitecture
import com.subforge.app.data.model.LocalModelSpec
import com.subforge.app.engine.audio.AudioExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

/**
 * Low-memory streaming VAD + ASR transcription engine powered by sherpa-onnx.
 *
 * Designed for 2+ hour videos without ever risking JVM OOM:
 * - Pass 1 (0%–25%): Streams decoded 16kHz PCM chunks from MediaCodec straight into Silero VAD
 *   in 512-sample frames, writing only detected speech windows as compact 16-bit PCM to a temp
 *   cache file, then immediately releases Silero VAD. Peak heap < 10 MB even on 10-hour movies.
 * - Pass 2 (25%–100%): Loads SenseVoiceSmall or Whisper Large-v3-Turbo, reads one speech window
 *   at a time from the temp file, decodes, reports live ETA, invokes [onSegmentRecognized], and
 *   releases native memory + temp file in finally.
 */
class SherpaOnnxAsrEngine : AsrEngine {

    private data class DiskSpeechMeta(
        val startMs: Long,
        val endMs: Long,
        val sampleCount: Int
    )

    override suspend fun transcribeVideoStreaming(
        context: Context,
        videoUri: Uri,
        clipStartMs: Long,
        clipEndMs: Long,
        asrModel: LocalModelSpec,
        asrModelDirPath: String,
        vadModelPath: String,
        sourceLanguageCode: String,
        numThreads: Int,
        vadThreshold: Float,
        vadMinSilenceSec: Float,
        vadMaxSpeechSec: Float,
        onSegmentRecognized: suspend (TranscribedSegment) -> Unit,
        onProgress: (Float, String) -> Unit
    ): List<TranscribedSegment> = withContext(Dispatchers.Default) {
        require(File(vadModelPath).exists()) { "未找到 Silero VAD 模型文件，请先在模型中心下载 Silero VAD v5。" }

        val tempPcmFile = File(context.cacheDir, "subforge_vad_${UUID.randomUUID()}.pcm16")
        try {
            // PASS 1: Streaming MediaCodec -> Silero VAD -> compact Int16 temp disk file
            onProgress(0.02f, "正在流式提取音轨并进行 Silero VAD 人声切分…")
            val metas = streamAudioThroughVadToDisk(
                context = context,
                videoUri = videoUri,
                clipStartMs = clipStartMs,
                clipEndMs = clipEndMs,
                vadModelPath = vadModelPath,
                threshold = vadThreshold,
                minSilenceSec = vadMinSilenceSec,
                maxSpeechSec = vadMaxSpeechSec,
                tempPcmFile = tempPcmFile,
                onProgress = { decodeProgress ->
                    val overall = 0.02f + decodeProgress * 0.23f
                    onProgress(overall, "流式人声切分 (${(decodeProgress * 100).toInt()}%)…")
                }
            )
            coroutineContext.ensureActive()

            if (metas.isEmpty()) {
                onProgress(1f, "未检测到有效人声片段")
                return@withContext emptyList()
            }

            // PASS 2: Load ASR model (after VAD is freed) and decode segments sequentially from disk
            onProgress(0.26f, "检测到 ${metas.size} 段人声，正在加载 ${asrModel.name}…")
            val recognizer = buildRecognizer(
                asrModel = asrModel,
                modelDir = File(asrModelDirPath),
                sourceLanguageCode = sourceLanguageCode,
                numThreads = numThreads
            )

            val results = mutableListOf<TranscribedSegment>()
            val asrStartMs = System.currentTimeMillis()
            try {
                DataInputStream(BufferedInputStream(FileInputStream(tempPcmFile), 64 * 1024)).use { dis ->
                    metas.forEachIndexed { idx, meta ->
                        coroutineContext.ensureActive()
                        val samples = FloatArray(meta.sampleCount)
                        for (i in 0 until meta.sampleCount) {
                            samples[i] = dis.readShort().toFloat() / 32768f
                        }

                        val stream = recognizer.createStream()
                        try {
                            stream.acceptWaveform(samples, SAMPLE_RATE)
                            recognizer.decode(stream)
                            val rawText = recognizer.getResult(stream).text
                            val cleaned = cleanTranscriptText(rawText)
                            if (cleaned.isNotBlank() && !isKnownHallucination(cleaned)) {
                                val segment = TranscribedSegment(
                                    startMs = meta.startMs,
                                    endMs = meta.endMs,
                                    text = cleaned
                                )
                                results += segment
                                onSegmentRecognized(segment)
                            }
                        } finally {
                            stream.release()
                        }

                        val done = idx + 1
                        val fraction = 0.26f + 0.74f * (done.toFloat() / metas.size.toFloat())
                        val etaText = formatEtaSuffix(asrStartMs, done, metas.size)
                        onProgress(fraction, "离线语音识别中 ($done/${metas.size})$etaText")
                    }
                }
            } finally {
                recognizer.release()
            }

            results
        } finally {
            runCatching { tempPcmFile.delete() }
        }
    }

    private suspend fun streamAudioThroughVadToDisk(
        context: Context,
        videoUri: Uri,
        clipStartMs: Long,
        clipEndMs: Long,
        vadModelPath: String,
        threshold: Float,
        minSilenceSec: Float,
        maxSpeechSec: Float,
        tempPcmFile: File,
        onProgress: (Float) -> Unit
    ): List<DiskSpeechMeta> {
        val windowSize = 512
        val vadConfig = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = vadModelPath,
                threshold = threshold.coerceIn(0.15f, 0.85f),
                minSilenceDuration = minSilenceSec.coerceIn(0.15f, 1.5f),
                minSpeechDuration = 0.20f,
                windowSize = windowSize,
                maxSpeechDuration = maxSpeechSec.coerceIn(4.0f, 25.0f)
            ),
            sampleRate = SAMPLE_RATE,
            numThreads = 2,
            provider = "cpu",
            debug = false
        )

        val vad = Vad(assetManager = null, config = vadConfig)
        val metas = mutableListOf<DiskSpeechMeta>()
        val ringBuf = FloatArray(windowSize)
        var ringFill = 0
        val clipOffsetMs = clipStartMs.coerceAtLeast(0L)

        try {
            DataOutputStream(BufferedOutputStream(FileOutputStream(tempPcmFile), 64 * 1024)).use { dos ->
                AudioExtractor.streamPcm16kMono(
                    context = context,
                    videoUri = videoUri,
                    clipStartMs = clipStartMs,
                    clipEndMs = clipEndMs,
                    onProgress = onProgress
                ) { chunk ->
                    var srcPos = 0
                    while (srcPos < chunk.size) {
                        val copyLen = minOf(windowSize - ringFill, chunk.size - srcPos)
                        chunk.copyInto(ringBuf, ringFill, srcPos, srcPos + copyLen)
                        ringFill += copyLen
                        srcPos += copyLen
                        if (ringFill == windowSize) {
                            vad.acceptWaveform(ringBuf)
                            drainVadToDisk(vad, dos, metas, clipOffsetMs)
                            ringFill = 0
                        }
                    }
                }

                if (ringFill > 0) {
                    ringBuf.fill(0f, ringFill, windowSize)
                    vad.acceptWaveform(ringBuf)
                }
                vad.flush()
                drainVadToDisk(vad, dos, metas, clipOffsetMs)
                dos.flush()
            }
        } finally {
            vad.release()
        }

        return metas
    }

    private fun drainVadToDisk(
        vad: Vad,
        dos: DataOutputStream,
        metas: MutableList<DiskSpeechMeta>,
        clipOffsetMs: Long
    ) {
        while (!vad.empty()) {
            val seg = vad.front()
            vad.pop()
            if (seg.samples.isNotEmpty()) {
                val startMs = clipOffsetMs + (seg.start.toLong() * 1000L / SAMPLE_RATE)
                val durationMs = (seg.samples.size.toLong() * 1000L / SAMPLE_RATE).coerceAtLeast(250L)
                for (sample in seg.samples) {
                    val s16 = (sample.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                    dos.writeShort(s16.toInt())
                }
                metas += DiskSpeechMeta(
                    startMs = startMs,
                    endMs = startMs + durationMs,
                    sampleCount = seg.samples.size
                )
            }
        }
    }

    private fun buildRecognizer(
        asrModel: LocalModelSpec,
        modelDir: File,
        sourceLanguageCode: String,
        numThreads: Int
    ): OfflineRecognizer {
        val safeThreads = numThreads.coerceIn(2, 8)
        val normalizedLang = if (sourceLanguageCode.equals("auto", ignoreCase = true)) {
            "auto"
        } else {
            sourceLanguageCode.lowercase()
        }

        val modelConfig = when (asrModel.asrArch) {
            AsrArchitecture.SENSE_VOICE -> {
                val onnxFile = File(modelDir, "model.int8.onnx").takeIf { it.exists() }
                    ?: File(modelDir, "model.onnx")
                val tokensFile = File(modelDir, "tokens.txt")
                require(onnxFile.exists() && tokensFile.exists()) {
                    "SenseVoice 模型文件不完整：${modelDir.absolutePath}"
                }
                val svLang = when (normalizedLang) {
                    "zh", "en", "ja", "ko", "yue", "auto" -> normalizedLang
                    else -> "auto"
                }
                OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(
                        model = onnxFile.absolutePath,
                        language = svLang,
                        useInverseTextNormalization = true
                    ),
                    tokens = tokensFile.absolutePath,
                    numThreads = safeThreads,
                    provider = "cpu",
                    debug = false
                )
            }

            AsrArchitecture.WHISPER -> {
                val encoderFile = modelDir.listFiles()
                    ?.firstOrNull { it.name.contains("encoder") && it.name.endsWith(".onnx") }
                    ?: error("缺少 Whisper encoder .onnx 文件")
                val decoderFile = modelDir.listFiles()
                    ?.firstOrNull { it.name.contains("decoder") && it.name.endsWith(".onnx") }
                    ?: error("缺少 Whisper decoder .onnx 文件")
                val tokensFile = modelDir.listFiles()
                    ?.firstOrNull { it.name.endsWith("tokens.txt") }
                    ?: error("缺少 Whisper tokens.txt 文件")
                val whisperLang = if (normalizedLang == "auto") "" else normalizedLang.substringBefore("-")
                OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = encoderFile.absolutePath,
                        decoder = decoderFile.absolutePath,
                        language = whisperLang,
                        task = "transcribe"
                    ),
                    tokens = tokensFile.absolutePath,
                    numThreads = safeThreads,
                    provider = "cpu",
                    debug = false
                )
            }

            AsrArchitecture.NONE -> error("不支持的 ASR 模型架构：${asrModel.id}")
        }

        return OfflineRecognizer(
            assetManager = null,
            config = OfflineRecognizerConfig(modelConfig = modelConfig)
        )
    }

    companion object {
        const val SAMPLE_RATE = 16_000

        private val SPECIAL_TAG_REGEX = Regex("""<\|[^|>]+\|>""")
        private val HALLUCINATION_SET = setOf(
            "ご視聴ありがとうございました",
            "ご視聴ありがとうございました。",
            "ありがとうございました",
            "字幕提供",
            "Thank you for watching.",
            "Thanks for watching.",
            "MBC 뉴스 이덕영입니다."
        )

        internal fun cleanTranscriptText(raw: String): String =
            raw.replace(SPECIAL_TAG_REGEX, "")
                .replace(Regex("""\s+"""), " ")
                .trim()

        internal fun isKnownHallucination(text: String): Boolean {
            if (text.isBlank()) return true
            if (text.all { !it.isLetterOrDigit() }) return true
            return text in HALLUCINATION_SET
        }

        internal fun formatEtaSuffix(startMs: Long, done: Int, total: Int): String {
            if (done < 3 || done >= total) return ""
            val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000.0).coerceAtLeast(0.5)
            val remainSec = ((elapsedSec / done) * (total - done)).roundToInt().coerceAtLeast(1)
            val mins = remainSec / 60
            val secs = remainSec % 60
            return if (mins > 0) " · 预计剩余 ${mins}分${secs}秒" else " · 预计剩余 ${secs}秒"
        }
    }
}
