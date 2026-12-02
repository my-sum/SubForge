package com.subforge.app.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.subforge.app.SubForgeApplication
import com.subforge.app.data.db.CueEntity
import com.subforge.app.data.db.ProjectEntity
import com.subforge.app.data.model.SubtitleCue
import com.subforge.app.data.model.SubtitleDisplayMode
import com.subforge.app.data.model.SubtitleStyle
import com.subforge.app.data.srt.SrtCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class PipelineTaskUiState(
    val isRunning: Boolean = false,
    val progress: Float = 0f,
    val message: String = "",
    val lastError: String? = null,
    val lastSuccess: String? = null
)

class EditorViewModel(
    private val app: SubForgeApplication,
    private val projectId: Long
) : ViewModel() {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val project: StateFlow<ProjectEntity?> = app.database.dao()
        .observeProject(projectId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val cues: StateFlow<List<SubtitleCue>> = app.database.dao()
        .observeCues(projectId)
        .map { list -> list.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val subtitleStyle: StateFlow<SubtitleStyle> = project.map { entity ->
        val raw = entity?.styleJson
        if (raw.isNullOrBlank()) {
            SubtitleStyle()
        } else {
            runCatching { json.decodeFromString<SubtitleStyle>(raw) }.getOrDefault(SubtitleStyle())
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SubtitleStyle())

    private val _taskState = MutableStateFlow(PipelineTaskUiState())
    val taskState: StateFlow<PipelineTaskUiState> = _taskState.asStateFlow()

    private var activeTaskJob: Job? = null

    fun cancelActiveTask() {
        app.orchestrator.requestTranslationCancel()
        activeTaskJob?.cancel()
        activeTaskJob = null
        _taskState.value = PipelineTaskUiState(lastError = "已取消当前任务")
    }

    fun dismissNotice() {
        _taskState.value = _taskState.value.copy(lastError = null, lastSuccess = null)
    }

    fun runTranscribeOnly() {
        launchPipelineTask("离线语音识别") {
            val result = app.orchestrator.transcribeProject(projectId) { p, msg ->
                _taskState.value = PipelineTaskUiState(isRunning = true, progress = p, message = msg)
            }
            "识别完成，共生成 ${result.size} 条原文字幕"
        }
    }

    fun runTranslateOnly(forceRetranslate: Boolean = false) {
        launchPipelineTask("本地离线翻译") {
            val result = app.orchestrator.translateProject(
                projectId = projectId,
                forceRetranslate = forceRetranslate
            ) { p, msg ->
                _taskState.value = PipelineTaskUiState(isRunning = true, progress = p, message = msg)
            }
            "离线翻译完成，共 ${result.count { it.translatedText.isNotBlank() }} 条译文"
        }
    }

    fun runTranscribeAndTranslate() {
        launchPipelineTask("一键离线识别与翻译") {
            val recognized = app.orchestrator.transcribeProject(projectId) { p, msg ->
                _taskState.value = PipelineTaskUiState(isRunning = true, progress = p * 0.45f, message = "[1/2] $msg")
            }
            if (recognized.isEmpty()) {
                return@launchPipelineTask "未检测到有效人声片段"
            }
            val translated = app.orchestrator.translateProject(
                projectId = projectId,
                forceRetranslate = true
            ) { p, msg ->
                _taskState.value = PipelineTaskUiState(isRunning = true, progress = 0.45f + p * 0.55f, message = "[2/2] $msg")
            }
            "一键完成：识别 ${recognized.size} 条，翻译 ${translated.count { it.translatedText.isNotBlank() }} 条"
        }
    }

    fun retranslateSingleCue(cueId: Long) {
        launchPipelineTask("单句重译") {
            app.orchestrator.retranslateSingleCue(projectId, cueId) { p, msg ->
                _taskState.value = PipelineTaskUiState(isRunning = true, progress = p, message = msg)
            }
            "单句重译完成"
        }
    }

    fun exportHardSubMp4() {
        launchPipelineTask("硬件压制硬字幕 MP4") {
            val outcome = app.orchestrator.exportVideo(
                projectId = projectId,
                style = subtitleStyle.value
            ) { p, msg ->
                _taskState.value = PipelineTaskUiState(isRunning = true, progress = p, message = msg)
            }
            "已导出至系统相册 Movies/SubForge/${outcome.savedDisplayName}"
        }
    }

    fun importSrtFromUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                } ?: error("无法读取字幕文件")
                val parsed = SrtCodec.parse(text, projectId)
                require(parsed.isNotEmpty()) { "未在文件中解析到有效 SRT/VTT 字幕条目" }
                app.database.dao().replaceProjectCues(
                    projectId,
                    parsed.map { CueEntity.fromDomain(it, projectId) }
                )
                _taskState.value = PipelineTaskUiState(lastSuccess = "已导入 ${parsed.size} 条字幕，可直接离线翻译或压制")
            } catch (e: Exception) {
                _taskState.value = PipelineTaskUiState(lastError = "导入字幕失败：${e.message}")
            }
        }
    }

    fun exportSrtToUri(uri: Uri, mode: SubtitleDisplayMode) {
        viewModelScope.launch {
            try {
                val srtText = SrtCodec.encodeSrt(cues.value, mode)
                withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(srtText)
                    } ?: error("无法写入目标文件")
                }
                _taskState.value = PipelineTaskUiState(lastSuccess = "已保存 SRT 字幕文件（${mode.label}）")
            } catch (e: Exception) {
                _taskState.value = PipelineTaskUiState(lastError = "保存 SRT 失败：${e.message}")
            }
        }
    }

    fun updateCue(cue: SubtitleCue) {
        viewModelScope.launch {
            app.database.dao().updateCue(
                CueEntity.fromDomain(cue.copy(isManuallyEdited = true), projectId)
            )
        }
    }

    fun addCueAt(positionMs: Long) {
        viewModelScope.launch {
            val nextIdx = (cues.value.maxOfOrNull { it.cueIndex } ?: 0) + 1
            val start = positionMs.coerceAtLeast(0L)
            val end = start + 2500L
            app.database.dao().insertCue(
                CueEntity(
                    projectId = projectId,
                    cueIndex = nextIdx,
                    startMs = start,
                    endMs = end,
                    originalText = "新字幕",
                    translatedText = ""
                )
            )
        }
    }

    fun deleteCue(cueId: Long) {
        viewModelScope.launch {
            app.database.dao().deleteCue(cueId)
        }
    }

    fun mergeCueWithNext(cue: SubtitleCue) {
        viewModelScope.launch {
            val list = cues.value.sortedBy { it.startMs }
            val idx = list.indexOfFirst { it.id == cue.id }
            if (idx < 0 || idx >= list.lastIndex) return@launch
            val next = list[idx + 1]
            val merged = cue.copy(
                endMs = maxOf(cue.endMs, next.endMs),
                originalText = listOf(cue.originalText, next.originalText).filter { it.isNotBlank() }.joinToString(" "),
                translatedText = listOf(cue.translatedText, next.translatedText).filter { it.isNotBlank() }.joinToString(" "),
                isManuallyEdited = true
            )
            app.database.dao().updateCue(CueEntity.fromDomain(merged, projectId))
            app.database.dao().deleteCue(next.id)
        }
    }

    fun updateLanguages(sourceCode: String, targetCode: String) {
        viewModelScope.launch {
            val current = project.value ?: return@launch
            app.database.dao().updateProject(
                current.copy(
                    sourceLanguage = sourceCode,
                    targetLanguage = targetCode,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    fun updateClipRange(startMs: Long, endMs: Long) {
        viewModelScope.launch {
            val current = project.value ?: return@launch
            app.database.dao().updateProject(
                current.copy(
                    clipStartMs = startMs.coerceAtLeast(0L),
                    clipEndMs = endMs.coerceAtLeast(startMs + 500L),
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    fun updateSubtitleStyle(transform: (SubtitleStyle) -> SubtitleStyle) {
        viewModelScope.launch {
            val current = project.value ?: return@launch
            val nextStyle = transform(subtitleStyle.value)
            app.database.dao().updateProject(
                current.copy(
                    styleJson = json.encodeToString(nextStyle),
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    private fun launchPipelineTask(label: String, block: suspend () -> String) {
        if (activeTaskJob?.isActive == true) return
        activeTaskJob = viewModelScope.launch {
            _taskState.value = PipelineTaskUiState(isRunning = true, progress = 0.01f, message = "正在启动 $label…")
            try {
                val successMsg = block()
                _taskState.value = PipelineTaskUiState(isRunning = false, progress = 1f, lastSuccess = successMsg)
            } catch (_: CancellationException) {
                _taskState.value = PipelineTaskUiState(isRunning = false, lastError = "已取消 $label")
            } catch (e: Exception) {
                _taskState.value = PipelineTaskUiState(
                    isRunning = false,
                    lastError = "$label 失败：${e.message ?: e.javaClass.simpleName}"
                )
            } finally {
                activeTaskJob = null
            }
        }
    }

    companion object {
        fun factory(app: SubForgeApplication, projectId: Long): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    EditorViewModel(app, projectId) as T
            }
    }
}
