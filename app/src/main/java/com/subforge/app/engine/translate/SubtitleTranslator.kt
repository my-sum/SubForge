package com.subforge.app.engine.translate

import com.subforge.app.data.model.LocalModelSpec
import com.subforge.app.data.model.SubtitleCue
import com.subforge.app.data.model.TranslationSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Offline batched context-window subtitle translator running on llama.cpp JNI.
 * Supports:
 * - Resumable translation (skips cues that already have translations unless forceRetranslate=true)
 * - Sliding context window (previous N translated lines) for consistent pronouns & tone
 * - Automatic single-line fallback whenever a batch output has missing index alignments
 * - Explicit native memory release in finally blocks
 */
class SubtitleTranslator {

    @Volatile
    private var activeHandle: Long = 0L

    fun requestCancel() {
        val h = activeHandle
        if (h != 0L) {
            LlamaNativeBridge.nativeRequestCancel(h)
        }
    }

    suspend fun translateCues(
        cues: List<SubtitleCue>,
        modelSpec: LocalModelSpec,
        ggufPath: String,
        settings: TranslationSettings,
        forceRetranslate: Boolean = false,
        onCueTranslated: suspend (cue: SubtitleCue, translatedText: String) -> Unit,
        onProgress: (Float, String) -> Unit
    ): List<SubtitleCue> = withContext(Dispatchers.Default) {
        require(File(ggufPath).exists()) { "未找到本地翻译模型文件：$ggufPath" }
        require(LlamaNativeBridge.ensureLoaded()) {
            LlamaNativeBridge.lastLoadError() ?: "llama.cpp 原生引擎未就绪"
        }

        val format = TranslationPrompts.resolveTemplateFormat(settings, modelSpec)
        val batchSize = settings.batchSize.coerceIn(1, 10)
        val ctxWindow = settings.contextWindow.coerceIn(0, 6)

        onProgress(0.02f, "正在加载本地翻译模型 ${modelSpec.name}…")
        val handle = LlamaNativeBridge.nativeLoadModel(
            modelPath = ggufPath,
            nCtx = settings.contextLength.coerceIn(2048, 8192),
            nThreads = settings.cpuThreads.coerceIn(2, 8)
        )
        require(handle != 0L) { "加载 GGUF 模型失败，请检查文件是否完整或内存是否充足。" }
        activeHandle = handle

        val updated = cues.toMutableList()
        val stopSeqs = arrayOf("<|im_end|>", "<end_of_turn>", "<|eot_id|>", "</s>")

        try {
            val indicesToTranslate = updated.indices.filter { idx ->
                val cue = updated[idx]
                cue.originalText.isNotBlank() && (forceRetranslate || cue.translatedText.isBlank())
            }
            if (indicesToTranslate.isEmpty()) {
                onProgress(1f, "所有字幕均已有译文")
                return@withContext updated
            }

            val totalWork = indicesToTranslate.size
            var completed = 0
            var cursor = 0

            while (cursor < indicesToTranslate.size) {
                coroutineContext.ensureActive()
                val batchPositions = indicesToTranslate.subList(
                    cursor,
                    minOf(cursor + batchSize, indicesToTranslate.size)
                )
                val batchCues = batchPositions.map { updated[it] }
                val firstPos = batchPositions.first()
                val prevContext = if (ctxWindow > 0 && firstPos > 0) {
                    updated.subList(maxOf(0, firstPos - ctxWindow), firstPos)
                } else {
                    emptyList()
                }

                onProgress(
                    0.05f + 0.95f * (completed.toFloat() / totalWork.toFloat()),
                    "离线翻译中 (${completed + 1}–${minOf(completed + batchCues.size, totalWork)} / $totalWork)"
                )

                val parsedMap = if (batchCues.size == 1) {
                    val prompt = TranslationPrompts.buildSingleLinePrompt(
                        format = format,
                        cue = batchCues.first(),
                        previousContext = prevContext,
                        settings = settings
                    )
                    val out = LlamaNativeBridge.nativeComplete(
                        handle = handle,
                        prompt = prompt,
                        maxTokens = settings.maxTokensPerBatch.coerceIn(128, 1024),
                        temperature = settings.temperature,
                        stopSequences = stopSeqs
                    )
                    val clean = TranslationPrompts.sanitizeModelOutput(out)
                        .lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                    if (clean.isNotBlank()) mapOf(1 to clean) else emptyMap()
                } else {
                    val prompt = TranslationPrompts.buildBatchPrompt(
                        format = format,
                        batch = batchCues,
                        previousContext = prevContext,
                        settings = settings
                    )
                    val out = LlamaNativeBridge.nativeComplete(
                        handle = handle,
                        prompt = prompt,
                        maxTokens = settings.maxTokensPerBatch.coerceIn(256, 1536),
                        temperature = settings.temperature,
                        stopSequences = stopSeqs
                    )
                    TranslationPrompts.parseBatchOutput(out, batchCues.size)
                }

                // Commit aligned results; auto-fallback to single-line translation for any missed cue
                for ((offsetInBatch, cuePos) in batchPositions.withIndex()) {
                    coroutineContext.ensureActive()
                    val cue = updated[cuePos]
                    var translated = parsedMap[offsetInBatch + 1].orEmpty()

                    if (translated.isBlank()) {
                        val singlePrev = if (ctxWindow > 0 && cuePos > 0) {
                            updated.subList(maxOf(0, cuePos - ctxWindow), cuePos)
                        } else {
                            emptyList()
                        }
                        val fallbackPrompt = TranslationPrompts.buildSingleLinePrompt(
                            format = format,
                            cue = cue,
                            previousContext = singlePrev,
                            settings = settings
                        )
                        val singleOut = LlamaNativeBridge.nativeComplete(
                            handle = handle,
                            prompt = fallbackPrompt,
                            maxTokens = 256,
                            temperature = settings.temperature,
                            stopSequences = stopSeqs
                        )
                        translated = TranslationPrompts.sanitizeModelOutput(singleOut)
                            .lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                    }

                    if (translated.isNotBlank()) {
                        val newCue = cue.copy(translatedText = translated)
                        updated[cuePos] = newCue
                        onCueTranslated(newCue, translated)
                    }
                    completed += 1
                }
                cursor += batchPositions.size
            }

            onProgress(1f, "离线翻译完成，共处理 $totalWork 条字幕")
            updated
        } finally {
            activeHandle = 0L
            LlamaNativeBridge.nativeUnloadModel(handle)
        }
    }
}
