package com.subforge.app.engine.pipeline

import android.content.Context
import android.net.Uri
import com.subforge.app.data.db.CueEntity
import com.subforge.app.data.db.SubForgeDao
import com.subforge.app.data.model.SubtitleCue
import com.subforge.app.data.model.SubtitleStyle
import com.subforge.app.data.repository.ModelManager
import com.subforge.app.data.repository.SettingsRepository
import com.subforge.app.engine.asr.AsrEngine
import com.subforge.app.engine.media.ExportOutcome
import com.subforge.app.engine.media.VideoExporter
import com.subforge.app.engine.translate.SubtitleTranslator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Memory-isolated sequential orchestrator optimized for 2+ hour videos:
 * 1) Streaming Audio -> Silero VAD (disk Int16 temp) -> ASR (incremental DB persistence) -> Native freed
 * 2) Offline LLM translation (llama.cpp GGUF, live ETA, per-cue Room persistence for resume) -> Native freed
 * 3) Hardware MP4 hard-subtitle burn (Media3 Transformer)
 */
class SubtitlePipelineOrchestrator(
    private val context: Context,
    private val dao: SubForgeDao,
    private val modelManager: ModelManager,
    private val settingsRepository: SettingsRepository,
    private val asrEngine: AsrEngine,
    private val translator: SubtitleTranslator,
    private val videoExporter: VideoExporter
) {
    fun requestTranslationCancel() {
        translator.requestCancel()
    }

    suspend fun transcribeProject(
        projectId: Long,
        onProgress: (Float, String) -> Unit
    ): List<SubtitleCue> {
        val project = dao.getProject(projectId) ?: error("找不到项目 #$projectId")
        val settings = settingsRepository.getSettings()

        val vadPath = modelManager.getSileroVadPath()
            ?: error("尚未下载 Silero VAD v5，请先前往「模型中心」下载。")
        val asrSpec = modelManager.findModelById(settings.activeAsrModelId)
            ?: error("尚未选择语音识别模型，请前往「模型中心」配置。")
        require(modelManager.isModelInstalled(asrSpec)) {
            "所选语音模型「${asrSpec.name}」未下载，请先在「模型中心」下载。"
        }
        val asrDir = modelManager.getModelDirectory(asrSpec.id).absolutePath

        SubForgeProcessingService.startOrUpdate(context, "正在流式提取音轨与人声切分…", 2)
        try {
            withContext(Dispatchers.IO) {
                dao.deleteAllCuesForProject(projectId)
            }

            var runningCueIndex = 0
            var lastNotificationMs = 0L
            asrEngine.transcribeVideoStreaming(
                context = context,
                videoUri = Uri.parse(project.videoUri),
                clipStartMs = project.clipStartMs,
                clipEndMs = project.clipEndMs,
                asrModel = asrSpec,
                asrModelDirPath = asrDir,
                vadModelPath = vadPath,
                sourceLanguageCode = project.sourceLanguage.ifBlank { settings.sourceLanguageCode },
                numThreads = settings.cpuThreads,
                vadThreshold = settings.vadThreshold,
                vadMinSilenceSec = settings.vadMinSilenceSec,
                vadMaxSpeechSec = settings.vadMaxSpeechSec,
                onSegmentRecognized = { seg ->
                    runningCueIndex += 1
                    withContext(Dispatchers.IO) {
                        dao.insertCue(
                            CueEntity(
                                projectId = projectId,
                                cueIndex = runningCueIndex,
                                startMs = seg.startMs,
                                endMs = seg.endMs,
                                originalText = seg.text,
                                translatedText = ""
                            )
                        )
                    }
                },
                onProgress = { p, msg ->
                    onProgress(p, msg)
                    val now = System.currentTimeMillis()
                    if (now - lastNotificationMs >= 1000L || p >= 0.99f) {
                        lastNotificationMs = now
                        SubForgeProcessingService.startOrUpdate(context, msg, (p * 100).toInt())
                    }
                }
            )

            withContext(Dispatchers.IO) {
                dao.updateProject(project.copy(updatedAtMs = System.currentTimeMillis()))
            }

            val saved = dao.getCues(projectId).map { it.toDomain() }
            onProgress(1f, "语音识别完成，共生成 ${saved.size} 条字幕")
            return saved
        } finally {
            SubForgeProcessingService.stop(context)
        }
    }

    suspend fun translateProject(
        projectId: Long,
        forceRetranslate: Boolean = false,
        onProgress: (Float, String) -> Unit
    ): List<SubtitleCue> {
        val project = dao.getProject(projectId) ?: error("找不到项目 #$projectId")
        val settings = settingsRepository.getSettings().copy(
            sourceLanguageCode = project.sourceLanguage,
            targetLanguageCode = project.targetLanguage
        )
        val cues = dao.getCues(projectId).map { it.toDomain() }
        require(cues.isNotEmpty()) { "当前项目尚无原文字幕，请先执行「识别字幕」或导入 SRT 文件。" }

        val llmSpec = modelManager.findModelById(settings.activeLlmModelId)
            ?: error("未配置本地翻译模型，请前往「模型中心」下载或导入 GGUF 文件。")
        val ggufPath = modelManager.getInstalledModelFilePath(llmSpec)
            ?: error("本地翻译模型「${llmSpec.name}」尚未就绪，请前往「模型中心」下载。")

        SubForgeProcessingService.startOrUpdate(context, "正在加载本地翻译模型…", 2)
        try {
            var lastNotificationMs = 0L
            val translated = translator.translateCues(
                cues = cues,
                modelSpec = llmSpec,
                ggufPath = ggufPath,
                settings = settings,
                forceRetranslate = forceRetranslate,
                onCueTranslated = { cue, text ->
                    dao.updateCueTranslation(cue.id, text)
                },
                onProgress = { p, msg ->
                    onProgress(p, msg)
                    val now = System.currentTimeMillis()
                    if (now - lastNotificationMs >= 1000L || p >= 0.99f) {
                        lastNotificationMs = now
                        SubForgeProcessingService.startOrUpdate(context, msg, (p * 100).toInt())
                    }
                }
            )
            dao.updateProject(project.copy(updatedAtMs = System.currentTimeMillis()))
            return translated
        } finally {
            SubForgeProcessingService.stop(context)
        }
    }

    suspend fun retranslateSingleCue(
        projectId: Long,
        cueId: Long,
        onProgress: (Float, String) -> Unit
    ) {
        val project = dao.getProject(projectId) ?: error("找不到项目 #$projectId")
        val allCues = dao.getCues(projectId).map { it.toDomain() }
        val targetIdx = allCues.indexOfFirst { it.id == cueId }
        if (targetIdx < 0) return

        val settings = settingsRepository.getSettings().copy(
            sourceLanguageCode = project.sourceLanguage,
            targetLanguageCode = project.targetLanguage,
            batchSize = 1
        )
        val llmSpec = modelManager.findModelById(settings.activeLlmModelId)
            ?: error("未配置本地翻译模型")
        val ggufPath = modelManager.getInstalledModelFilePath(llmSpec)
            ?: error("本地翻译模型未下载")

        val sliceStart = maxOf(0, targetIdx - settings.contextWindow)
        val slice = allCues.subList(sliceStart, targetIdx + 1).mapIndexed { i, cue ->
            if (sliceStart + i == targetIdx) cue.copy(translatedText = "") else cue
        }

        translator.translateCues(
            cues = slice,
            modelSpec = llmSpec,
            ggufPath = ggufPath,
            settings = settings,
            forceRetranslate = false,
            onCueTranslated = { cue, text ->
                if (cue.id == cueId) {
                    dao.updateCueTranslation(cueId, text)
                }
            },
            onProgress = onProgress
        )
    }

    suspend fun exportVideo(
        projectId: Long,
        style: SubtitleStyle,
        onProgress: (Float, String) -> Unit
    ): ExportOutcome {
        val project = dao.getProject(projectId) ?: error("找不到项目 #$projectId")
        val cues = dao.getCues(projectId).map { it.toDomain() }

        SubForgeProcessingService.startOrUpdate(context, "正在压制硬字幕视频…", 2)
        return try {
            videoExporter.exportHardSubVideo(
                sourceVideoUri = Uri.parse(project.videoUri),
                projectTitle = project.title,
                videoWidth = project.videoWidth,
                videoHeight = project.videoHeight,
                clipStartMs = project.clipStartMs,
                clipEndMs = project.clipEndMs,
                cues = cues,
                style = style,
                onProgress = { p, msg ->
                    onProgress(p, msg)
                    SubForgeProcessingService.startOrUpdate(context, msg, (p * 100).toInt())
                }
            )
        } finally {
            SubForgeProcessingService.stop(context)
        }
    }
}
