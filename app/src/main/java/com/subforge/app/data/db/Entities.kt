package com.subforge.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.subforge.app.data.model.SubtitleCue

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val videoUri: String,
    val durationMs: Long = 0L,
    val videoWidth: Int = 1920,
    val videoHeight: Int = 1080,
    val clipStartMs: Long = 0L,
    val clipEndMs: Long = 0L,
    val sourceLanguage: String = "auto",
    val targetLanguage: String = "zh",
    val styleJson: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "subtitle_cues",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["projectId"])]
)
data class CueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long,
    val cueIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val originalText: String,
    val translatedText: String = "",
    val isManuallyEdited: Boolean = false
) {
    fun toDomain(): SubtitleCue = SubtitleCue(
        id = id,
        projectId = projectId,
        cueIndex = cueIndex,
        startMs = startMs,
        endMs = endMs,
        originalText = originalText,
        translatedText = translatedText,
        isManuallyEdited = isManuallyEdited
    )

    companion object {
        fun fromDomain(cue: SubtitleCue, projectId: Long = cue.projectId): CueEntity = CueEntity(
            id = cue.id,
            projectId = projectId,
            cueIndex = cue.cueIndex,
            startMs = cue.startMs,
            endMs = cue.endMs,
            originalText = cue.originalText,
            translatedText = cue.translatedText,
            isManuallyEdited = cue.isManuallyEdited
        )
    }
}

@Entity(tableName = "custom_models")
data class CustomModelEntity(
    @PrimaryKey val id: String,
    val name: String,
    val categoryName: String,
    val localPath: String,
    val promptFormatName: String,
    val sizeBytes: Long,
    val importedAtMs: Long = System.currentTimeMillis()
)
