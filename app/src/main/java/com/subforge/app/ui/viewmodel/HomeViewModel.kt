package com.subforge.app.ui.viewmodel

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.subforge.app.SubForgeApplication
import com.subforge.app.data.db.ProjectEntity
import com.subforge.app.data.repository.DeviceHardwareProfile
import com.subforge.app.engine.audio.AudioExtractor
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HomeViewModel(private val app: SubForgeApplication) : ViewModel() {

    val projects: StateFlow<List<ProjectEntity>> = app.database.dao()
        .observeProjects()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val hardwareProfile: DeviceHardwareProfile = app.modelManager.getDeviceHardwareProfile()

    fun createProjectFromVideo(uri: Uri, onCreated: (Long) -> Unit) {
        viewModelScope.launch {
            runCatching {
                app.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val meta = AudioExtractor.extractVideoMetadata(app, uri)
            val title = resolveFileName(uri) ?: "未命名视频"
            val settings = app.settingsRepository.getSettings()
            val entity = ProjectEntity(
                title = title.substringBeforeLast('.'),
                videoUri = uri.toString(),
                durationMs = meta.durationMs,
                videoWidth = meta.width,
                videoHeight = meta.height,
                clipStartMs = 0L,
                clipEndMs = meta.durationMs,
                sourceLanguage = settings.sourceLanguageCode,
                targetLanguage = settings.targetLanguageCode
            )
            val id = app.database.dao().insertProject(entity)
            onCreated(id)
        }
    }

    fun deleteProject(projectId: Long) {
        viewModelScope.launch {
            app.database.dao().deleteProject(projectId)
        }
    }

    private fun resolveFileName(uri: Uri): String? {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    companion object {
        fun factory(app: SubForgeApplication): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    HomeViewModel(app) as T
            }
    }
}
