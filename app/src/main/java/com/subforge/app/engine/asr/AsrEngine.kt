package com.subforge.app.engine.asr

import com.subforge.app.data.model.LocalModelSpec

data class TranscribedSegment(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

interface AsrEngine {
    suspend fun transcribe(
        pcm16kMono: FloatArray,
        asrModel: LocalModelSpec,
        asrModelDirPath: String,
        vadModelPath: String,
        sourceLanguageCode: String,
        numThreads: Int,
        vadThreshold: Float,
        vadMinSilenceSec: Float,
        vadMaxSpeechSec: Float,
        clipOffsetMs: Long = 0L,
        onProgress: (Float, String) -> Unit
    ): List<TranscribedSegment>
}
