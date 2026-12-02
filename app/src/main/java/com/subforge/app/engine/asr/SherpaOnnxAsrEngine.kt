package com.subforge.app.engine.asr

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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Fully offline VAD + ASR transcription engine powered by sherpa-onnx.
 * Stage 1: Silero VAD slices the 16kHz PCM audio into accurate voice-only windows (eliminating silence/BGM hallucinations).
 * Stage 2: SenseVoiceSmall or Whisper Large-v3-Turbo decodes each voice segment.
 * Native buffers are released immediately in finally blocks before LLM translation runs.
 */
class SherpaOnnxAsrEngine : AsrEngine {

    private data class SpeechWindow(
        val startMs: Long,
        val endMs: Long,
        val samples: FloatArray
    )

    override suspend fun transcribe(
        pcm16kMono: FloatArray,
        asrModel: LocalModelSpec,
        asrModelDirPath: String,
        vadModelPath: String,
        sourceLanguageCode: String,
        numThreads: Int,
        vadThreshold: Float,
        vadMinSilenceSec: Float,
        vadMaxSpeechSec: Float,
        clipOffsetMs: Long,
        onProgress: (Float, String) -> Unit
    ): List<TranscribedSegment> = withContext(Dispatchers.Default) {
        if (pcm16kMono.isEmpty()) return@withContext emptyList()
        require(File(vadModelPath).exists()) { "未找到 Silero VAD 模型文件，请先在模型中心下载 Silero VAD v5。" }

        onProgress(0.05f, "正在运行 Silero VAD 人声切分…")
        val speechWindows = runSileroVad(
            pcm16kMono = pcm16kMono,
            vadModelPath = vadModelPath,
            threshold = vadThreshold,
            minSilenceSec = vadMinSilenceSec,
            maxSpeechSec = vadMaxSpeechSec,
            clipOffsetMs = clipOffsetMs
        )
        coroutineContext.ensureActive()

        if (speechWindows.isEmpty()) {
            onProgress(1f, "未检测到有效人声片段")
            return@withContext emptyList()
        }

        onProgress(0.15f, "检测到 ${speechWindows.size} 段人声，正在加载 ${asrModel.name}…")
        val recognizer = buildRecognizer(
            asrModel = asrModel,
            modelDir = File(asrModelDirPath),
            sourceLanguageCode = sourceLanguageCode,
            numThreads = numThreads
        )

        val results = mutableListOf<TranscribedSegment>()
        try {
            speechWindows.forEachIndexed { idx, window ->
                coroutineContext.ensureActive()
                val stream = recognizer.createStream()
                try {
                    stream.acceptWaveform(window.samples, SAMPLE_RATE)
                    recognizer.decode(stream)
                    val rawText = recognizer.getResult(stream).text
                    val cleaned = cleanTranscriptText(rawText)
                    if (cleaned.isNotBlank() && !isKnownHallucination(cleaned)) {
                        results += TranscribedSegment(
                            startMs = window.startMs,
                            endMs = window.endMs,
                            text = cleaned
                        )
                    }
                } finally {
                    stream.release()
                }
                val fraction = 0.15f + 0.85f * ((idx + 1).toFloat() / speechWindows.size.toFloat())
                onProgress(fraction, "离线语音识别中 (${idx + 1}/${speechWindows.size})")
            }
        } finally {
            recognizer.release()
        }

        results
    }

    private suspend fun runSileroVad(
        pcm16kMono: FloatArray,
        vadModelPath: String,
        threshold: Float,
        minSilenceSec: Float,
        maxSpeechSec: Float,
        clipOffsetMs: Long
    ): List<SpeechWindow> {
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
        val windows = mutableListOf<SpeechWindow>()
        try {
            var offset = 0
            while (offset < pcm16kMono.size) {
                coroutineContext.ensureActive()
                val end = minOf(offset + windowSize, pcm16kMono.size)
                val chunk = if (end - offset == windowSize) {
                    pcm16kMono.copyOfRange(offset, end)
                } else {
                    FloatArray(windowSize).also { padded ->
                        pcm16kMono.copyInto(padded, 0, offset, end)
                    }
                }
                vad.acceptWaveform(chunk)
                drainVadQueue(vad, windows, clipOffsetMs)
                offset += windowSize
            }
            vad.flush()
            drainVadQueue(vad, windows, clipOffsetMs)
        } finally {
            vad.release()
        }
        return windows
    }

    private fun drainVadQueue(
        vad: Vad,
        out: MutableList<SpeechWindow>,
        clipOffsetMs: Long
    ) {
        while (!vad.empty()) {
            val seg = vad.front()
            vad.pop()
            if (seg.samples.isNotEmpty()) {
                val startMs = clipOffsetMs + (seg.start.toLong() * 1000L / SAMPLE_RATE)
                val durationMs = (seg.samples.size.toLong() * 1000L / SAMPLE_RATE).coerceAtLeast(250L)
                out += SpeechWindow(
                    startMs = startMs,
                    endMs = startMs + durationMs,
                    samples = seg.samples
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
    }
}
