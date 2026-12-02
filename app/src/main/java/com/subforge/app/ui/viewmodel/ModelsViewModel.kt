package com.subforge.app.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.subforge.app.SubForgeApplication
import com.subforge.app.data.model.LocalModelSpec
import com.subforge.app.data.model.PromptTemplateFormat
import com.subforge.app.data.model.TranslationSettings
import com.subforge.app.data.repository.DeviceHardwareProfile
import com.subforge.app.data.repository.ModelDownloadProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ModelsViewModel(private val app: SubForgeApplication) : ViewModel() {

    val hardwareProfile: DeviceHardwareProfile = app.modelManager.getDeviceHardwareProfile()

    val allModels: StateFlow<List<LocalModelSpec>> = app.modelManager.observeAllModels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<TranslationSettings> = app.settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TranslationSettings())

    val downloadProgress: StateFlow<Map<String, ModelDownloadProgress>> = app.modelManager.downloadProgress

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _installVersion = MutableStateFlow(0)
    val installVersion: StateFlow<Int> = _installVersion.asStateFlow()

    private val activeDownloadJobs = mutableMapOf<String, Job>()

    fun isInstalled(spec: LocalModelSpec): Boolean = app.modelManager.isModelInstalled(spec)

    fun startDownload(spec: LocalModelSpec) {
        if (activeDownloadJobs[spec.id]?.isActive == true) return
        val job = viewModelScope.launch {
            _statusBanner.value = "开始下载 ${spec.name}…"
            val useMirror = settings.value.useHfMirror
            val result = app.modelManager.downloadModel(spec, useHfMirror = useMirror)
            result.onSuccess {
                _installVersion.value += 1
                _statusBanner.value = "下载完成：${spec.name}"
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _statusBanner.value = "下载失败 (${spec.name})：${err.message}"
                }
            }
        }
        activeDownloadJobs[spec.id] = job
    }

    fun cancelDownload(modelId: String) {
        activeDownloadJobs.remove(modelId)?.cancel()
        _statusBanner.value = "已暂停下载（支持断点续传）"
    }

    fun deleteModel(spec: LocalModelSpec) {
        viewModelScope.launch {
            app.modelManager.deleteModel(spec)
            _installVersion.value += 1
            _statusBanner.value = "已删除模型：${spec.name}"
        }
    }

    fun selectAsrModel(modelId: String) {
        viewModelScope.launch {
            app.settingsRepository.updateSettings { it.copy(activeAsrModelId = modelId) }
        }
    }

    fun selectLlmModel(modelId: String) {
        viewModelScope.launch {
            app.settingsRepository.updateSettings { it.copy(activeLlmModelId = modelId) }
        }
    }

    fun toggleHfMirror(enabled: Boolean) {
        viewModelScope.launch {
            app.settingsRepository.updateSettings { it.copy(useHfMirror = enabled) }
        }
    }

    fun importLocalGguf(uri: Uri, format: PromptTemplateFormat = PromptTemplateFormat.AUTO) {
        viewModelScope.launch {
            _statusBanner.value = "正在复制本地 GGUF 模型到应用目录，请稍候…"
            val res = app.modelManager.importCustomGgufModel(uri, format)
            res.onSuccess { entity ->
                app.settingsRepository.updateSettings { it.copy(activeLlmModelId = entity.id) }
                _installVersion.value += 1
                _statusBanner.value = "导入成功并已设为当前翻译模型：${entity.name}"
            }.onFailure { err ->
                _statusBanner.value = "导入失败：${err.message}"
            }
        }
    }

    fun updateSettings(transform: (TranslationSettings) -> TranslationSettings) {
        viewModelScope.launch {
            app.settingsRepository.updateSettings(transform)
        }
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    companion object {
        fun factory(app: SubForgeApplication): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    ModelsViewModel(app) as T
            }
    }
}
