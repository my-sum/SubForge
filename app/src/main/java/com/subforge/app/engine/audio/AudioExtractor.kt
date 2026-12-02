package com.subforge.app.engine.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.floor

data class VideoMetadata(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int
)

/**
 * Pure Android MediaExtractor + MediaCodec audio extractor (zero FFmpeg dependency).
 * Decodes the video's primary audio track into a 16kHz Mono FloatArray normalized to [-1f, 1f],
 * ready for Silero VAD + sherpa-onnx ASR.
 */
object AudioExtractor {

    const val TARGET_SAMPLE_RATE = 16_000

    suspend fun extractVideoMetadata(context: Context, uri: Uri): VideoMetadata =
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 1920
                val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 1080
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.toIntOrNull() ?: 0
                val isPortraitRotated = rotation == 90 || rotation == 270
                VideoMetadata(
                    durationMs = duration,
                    width = if (isPortraitRotated) rawH else rawW,
                    height = if (isPortraitRotated) rawW else rawH,
                    rotationDegrees = rotation
                )
            } catch (_: Exception) {
                VideoMetadata(durationMs = 0L, width = 1920, height = 1080, rotationDegrees = 0)
            } finally {
                runCatching { retriever.release() }
            }
        }

    suspend fun extractPcm16kMono(
        context: Context,
        videoUri: Uri,
        clipStartMs: Long = 0L,
        clipEndMs: Long = 0L,
        onProgress: (Float) -> Unit = {}
    ): FloatArray = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, videoUri, null)
            var audioTrackIdx = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    audioFormat = fmt
                    break
                }
            }
            require(audioTrackIdx >= 0 && audioFormat != null) { "视频中未检测到音轨，无法执行语音识别。" }

            extractor.selectTrack(audioTrackIdx)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME)!!
            var srcSampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcChannelCount = audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val trackDurationUs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
                audioFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }

            val startUs = clipStartMs.coerceAtLeast(0L) * 1000L
            val endUs = if (clipEndMs > clipStartMs) clipEndMs * 1000L else Long.MAX_VALUE
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputEos = false
            var outputEos = false

            // Dynamic growing float buffer to hold resampled 16kHz mono audio
            val effectiveDurationSec = when {
                endUs < Long.MAX_VALUE -> ((endUs - startUs) / 1_000_000L).coerceAtLeast(1L)
                trackDurationUs > 0L -> ((trackDurationUs - startUs) / 1_000_000L).coerceAtLeast(1L)
                else -> 60L
            }
            var outBuffer = FloatArray((effectiveDurationSec * TARGET_SAMPLE_RATE).coerceIn(16_000L, 16_000L * 600L).toInt())
            var outSize = 0

            val progressSpanUs = if (endUs < Long.MAX_VALUE) {
                (endUs - startUs).coerceAtLeast(1L)
            } else {
                (trackDurationUs - startUs).coerceAtLeast(1L)
            }

            while (!outputEos) {
                coroutineContext.ensureActive()

                if (!inputEos) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        val sampleTimeUs = extractor.sampleTime
                        if (sampleSize < 0 || sampleTimeUs > endUs) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEos = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, sampleTimeUs, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFmt = codec.outputFormat
                        if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannelCount = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                    outIdx >= 0 -> {
                        val outByteBuf = codec.getOutputBuffer(outIdx)
                        if (outByteBuf != null && bufferInfo.size > 0 && bufferInfo.presentationTimeUs >= startUs) {
                            outByteBuf.position(bufferInfo.offset)
                            outByteBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outByteBuf.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val totalShorts = shortBuf.remaining()
                            val frameCount = totalShorts / srcChannelCount.coerceAtLeast(1)

                            if (frameCount > 0) {
                                val monoSrc = FloatArray(frameCount)
                                if (srcChannelCount <= 1) {
                                    for (i in 0 until frameCount) {
                                        monoSrc[i] = shortBuf.get(i) / 32768f
                                    }
                                } else {
                                    val ch = srcChannelCount
                                    for (i in 0 until frameCount) {
                                        var sum = 0f
                                        val base = i * ch
                                        for (c in 0 until ch) {
                                            sum += shortBuf.get(base + c)
                                        }
                                        monoSrc[i] = (sum / ch) / 32768f
                                    }
                                }

                                val resampled = if (srcSampleRate == TARGET_SAMPLE_RATE) {
                                    monoSrc
                                } else {
                                    linearResample(monoSrc, srcSampleRate, TARGET_SAMPLE_RATE)
                                }

                                if (outSize + resampled.size > outBuffer.size) {
                                    val newCap = maxOf(outBuffer.size * 2, outSize + resampled.size + TARGET_SAMPLE_RATE * 10)
                                    outBuffer = outBuffer.copyOf(newCap)
                                }
                                resampled.copyInto(outBuffer, outSize)
                                outSize += resampled.size
                            }

                            val progress = ((bufferInfo.presentationTimeUs - startUs).toFloat() / progressSpanUs.toFloat())
                                .coerceIn(0f, 1f)
                            onProgress(progress)
                        }

                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputEos = true
                        }
                    }
                }
            }

            onProgress(1f)
            outBuffer.copyOf(outSize)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun linearResample(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (input.isEmpty() || srcRate <= 0) return FloatArray(0)
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = maxOf(1, (input.size / ratio).toInt())
        val output = FloatArray(outLen)
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val idx0 = floor(srcPos).toInt().coerceIn(0, input.lastIndex)
            val idx1 = (idx0 + 1).coerceIn(0, input.lastIndex)
            val frac = (srcPos - idx0).toFloat()
            output[i] = input[idx0] * (1f - frac) + input[idx1] * frac
        }
        return output
    }
}
