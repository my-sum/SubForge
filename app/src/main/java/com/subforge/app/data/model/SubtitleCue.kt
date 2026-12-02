package com.subforge.app.data.model

import kotlinx.serialization.Serializable

@Serializable
data class SubtitleCue(
    val id: Long = 0L,
    val projectId: Long = 0L,
    val cueIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val originalText: String,
    val translatedText: String = "",
    val isManuallyEdited: Boolean = false
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)

    fun isActiveAt(positionMs: Long): Boolean =
        positionMs in startMs..endMs
}
