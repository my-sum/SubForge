package com.subforge.app.engine.asr

import android.content.Context
import android.net.Uri
import com.subforge.app.data.model.LocalModelSpec

data class TranscribedSegment(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

interface AsrEngine {
    suspend fun transcribeVideoStreaming(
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
        onSegmentRecognized: suspend (TranscribedSegment) -> Unit = {},
        onProgress: (Float, String) -> Unit
    ): List<TranscribedSegment>
}
