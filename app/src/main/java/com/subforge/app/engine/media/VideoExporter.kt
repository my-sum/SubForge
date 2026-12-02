package com.subforge.app.engine.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import com.subforge.app.data.model.SubtitleCue
import com.subforge.app.data.model.SubtitleStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExportOutcome(
    val savedDisplayName: String,
    val mediaStoreUri: Uri?,
    val localCacheFile: File
)

/**
 * Hardware-accelerated MP4 hard-subtitle exporter using AndroidX Media3 Transformer.
 */
@OptIn(UnstableApi::class)
class VideoExporter(private val context: Context) {

    suspend fun exportHardSubVideo(
        sourceVideoUri: Uri,
        projectTitle: String,
        videoWidth: Int,
        videoHeight: Int,
        clipStartMs: Long,
        clipEndMs: Long,
        cues: List<SubtitleCue>,
        style: SubtitleStyle,
        onProgress: (Float, String) -> Unit
    ): ExportOutcome = withContext(Dispatchers.Main) {
        val exportDir = File(context.filesDir, "exports").apply { mkdirs() }
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safeTitle = projectTitle.replace(Regex("""[^\w\u4e00-\u9fa5\-]"""), "_").take(36).ifBlank { "SubForge" }
        val fileName = "${safeTitle}_sub_$timestamp.mp4"
        val tempOutputFile = File(exportDir, fileName)
        if (tempOutputFile.exists()) tempOutputFile.delete()

        val mediaItemBuilder = MediaItem.Builder().setUri(sourceVideoUri)
        val hasClip = clipStartMs > 0L || (clipEndMs > clipStartMs && clipEndMs > 0L)
        if (hasClip) {
            val clipBuilder = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(clipStartMs.coerceAtLeast(0L))
            if (clipEndMs > clipStartMs) {
                clipBuilder.setEndPositionMs(clipEndMs)
            }
            mediaItemBuilder.setClippingConfiguration(clipBuilder.build())
        }

        val subtitleOverlay = SubtitleBitmapOverlay(
            cues = cues,
            style = style,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            clipOffsetMs = clipStartMs.coerceAtLeast(0L)
        )
        val overlays: ImmutableList<TextureOverlay> = ImmutableList.of(subtitleOverlay)
        val overlayEffect = OverlayEffect(overlays)
        val editedMediaItem = EditedMediaItem.Builder(mediaItemBuilder.build())
            .setEffects(Effects(emptyList(), listOf(overlayEffect)))
            .build()

        val completion = CompletableDeferred<ExportResult>()
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    completion.complete(exportResult)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    completion.completeExceptionally(exportException)
                }
            })
            .build()

        onProgress(0.01f, "正在启动硬件编码压制硬字幕…")
        transformer.start(editedMediaItem, tempOutputFile.absolutePath)

        val pollJob = launch {
            val holder = ProgressHolder()
            while (isActive && !completion.isCompleted) {
                val state = transformer.getProgress(holder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    val fraction = (holder.progress / 100f).coerceIn(0.01f, 0.98f)
                    onProgress(fraction, "正在压制硬字幕 (${holder.progress}%)…")
                }
                delay(200L)
            }
        }

        try {
            completion.await()
        } catch (e: CancellationException) {
            transformer.cancel()
            tempOutputFile.delete()
            throw e
        } catch (e: Exception) {
            transformer.cancel()
            tempOutputFile.delete()
            throw e
        } finally {
            pollJob.cancel()
        }

        onProgress(0.99f, "正在保存到系统相册 Movies/SubForge…")
        val galleryUri = withContext(Dispatchers.IO) {
            saveVideoToGallery(tempOutputFile, fileName)
        }
        onProgress(1f, "导出完成：$fileName")

        ExportOutcome(
            savedDisplayName = fileName,
            mediaStoreUri = galleryUri,
            localCacheFile = tempOutputFile
        )
    }

    private fun saveVideoToGallery(sourceFile: File, displayName: String): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/SubForge")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 128 * 1024)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            uri
        } catch (_: Exception) {
            resolver.delete(uri, null, null)
            null
        }
    }
}
