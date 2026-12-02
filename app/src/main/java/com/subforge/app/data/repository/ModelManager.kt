package com.subforge.app.data.repository

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.subforge.app.data.db.CustomModelEntity
import com.subforge.app.data.db.SubForgeDao
import com.subforge.app.data.model.LocalModelSpec
import com.subforge.app.data.model.ModelCatalog
import com.subforge.app.data.model.ModelCategory
import com.subforge.app.data.model.PromptTemplateFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

data class DeviceHardwareProfile(
    val deviceName: String,
    val totalRamGb: Int,
    val availableRamGb: Float,
    val cpuCores: Int,
    val tierLabel: String,
    val recommendedLlmId: String,
    val recommendedAsrId: String
)

data class ModelDownloadProgress(
    val modelId: String,
    val currentFile: String,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val fraction: Float
)

class ModelManager(
    private val context: Context,
    private val dao: SubForgeDao
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _downloadProgress = MutableStateFlow<Map<String, ModelDownloadProgress>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, ModelDownloadProgress>> = _downloadProgress.asStateFlow()

    val modelsRootDir: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "models").apply {
            if (!exists()) mkdirs()
        }

    fun getDeviceHardwareProfile(): DeviceHardwareProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val totalRamGb = ((memInfo.totalMem + 512L * 1024 * 1024) / (1024L * 1024 * 1024)).toInt().coerceAtLeast(4)
        val availRamGb = memInfo.availMem.toFloat() / (1024f * 1024f * 1024f)
        val cores = Runtime.getRuntime().availableProcessors()
        val isFlagship = totalRamGb >= 12
        return DeviceHardwareProfile(
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            totalRamGb = totalRamGb,
            availableRamGb = availRamGb,
            cpuCores = cores,
            tierLabel = if (isFlagship) "旗舰档 (${totalRamGb}GB RAM · 畅跑 7B 模型)" else "标准档 (${totalRamGb}GB RAM · 推荐 1.5B–1.8B)",
            recommendedLlmId = if (isFlagship) "hy-mt15-7b-q4" else "hy-mt15-1.8b-q4",
            recommendedAsrId = if (isFlagship) "whisper-large-v3-turbo-int8" else "sensevoice-small-int8"
        )
    }

    fun observeAllModels(): Flow<List<LocalModelSpec>> =
        dao.observeCustomModels().map { customEntities ->
            val customSpecs = customEntities.map { entity ->
                val cat = runCatching { ModelCategory.valueOf(entity.categoryName) }
                    .getOrDefault(ModelCategory.LLM_TRANSLATE)
                val promptFmt = runCatching { PromptTemplateFormat.valueOf(entity.promptFormatName) }
                    .getOrDefault(PromptTemplateFormat.AUTO)
                LocalModelSpec(
                    id = entity.id,
                    name = entity.name,
                    subtitle = "本地导入模型 (${entity.localPath})",
                    category = cat,
                    recommendedPromptFormat = promptFmt,
                    minRamGb = 6,
                    sizeDisplay = formatFileSize(entity.sizeBytes),
                    languageTags = listOf("自定义导入"),
                    files = emptyList(),
                    isCustom = true,
                    customLocalPath = entity.localPath
                )
            }
            ModelCatalog.builtInModels + customSpecs
        }

    suspend fun findModelById(modelId: String): LocalModelSpec? {
        ModelCatalog.builtInModels.firstOrNull { it.id == modelId }?.let { return it }
        return dao.getCustomModels().firstOrNull { it.id == modelId }?.let { entity ->
            LocalModelSpec(
                id = entity.id,
                name = entity.name,
                subtitle = "本地导入模型",
                category = runCatching { ModelCategory.valueOf(entity.categoryName) }
                    .getOrDefault(ModelCategory.LLM_TRANSLATE),
                recommendedPromptFormat = runCatching { PromptTemplateFormat.valueOf(entity.promptFormatName) }
                    .getOrDefault(PromptTemplateFormat.AUTO),
                minRamGb = 6,
                sizeDisplay = formatFileSize(entity.sizeBytes),
                languageTags = listOf("自定义导入"),
                files = emptyList(),
                isCustom = true,
                customLocalPath = entity.localPath
            )
        }
    }

    fun getModelDirectory(modelId: String): File = File(modelsRootDir, modelId)

    fun isModelInstalled(spec: LocalModelSpec): Boolean {
        if (spec.isCustom) {
            val path = spec.customLocalPath ?: return false
            val f = File(path)
            return f.exists() && f.length() > 1024L
        }
        val dir = getModelDirectory(spec.id)
        return spec.files.isNotEmpty() && spec.files.all { asset ->
            val f = File(dir, asset.fileName)
            f.exists() && f.length() > 1024L
        }
    }

    fun getInstalledModelFilePath(spec: LocalModelSpec): String? {
        if (!isModelInstalled(spec)) return null
        if (spec.isCustom) return spec.customLocalPath
        val primary = spec.files.firstOrNull() ?: return null
        return File(getModelDirectory(spec.id), primary.fileName).absolutePath
    }

    fun getSileroVadPath(): String? {
        val vadSpec = ModelCatalog.builtInModels.first { it.id == ModelCatalog.VAD_SILERO_ID }
        return getInstalledModelFilePath(vadSpec)
    }

    suspend fun downloadModel(
        spec: LocalModelSpec,
        useHfMirror: Boolean
    ): Result<File> = withContext(Dispatchers.IO) {
        val modelDir = getModelDirectory(spec.id).apply { mkdirs() }
        val hfBase = if (useHfMirror) "https://hf-mirror.com" else "https://huggingface.co"

        try {
            val totalExpectedBytes = spec.files.sumOf { (it.expectedSizeMb.coerceAtLeast(1L)) * 1024L * 1024L }
            var completedBeforeCurrent = 0L

            for (asset in spec.files) {
                val targetFile = File(modelDir, asset.fileName)
                val partFile = File(modelDir, "${asset.fileName}.part")
                if (targetFile.exists() && targetFile.length() > 1024L) {
                    completedBeforeCurrent += targetFile.length()
                    continue
                }

                val candidateUrls = buildList {
                    asset.hfRelativePath?.let { add("$hfBase/$it") }
                    asset.directUrl?.let { add(it) }
                    if (useHfMirror && asset.hfRelativePath != null) {
                        add("https://huggingface.co/${asset.hfRelativePath}")
                    }
                }

                var downloaded = false
                var lastException: Exception? = null
                for (url in candidateUrls) {
                    try {
                        downloadFileResumable(
                            url = url,
                            partFile = partFile,
                            modelId = spec.id,
                            fileName = asset.fileName,
                            offsetBytes = completedBeforeCurrent,
                            overallExpectedBytes = totalExpectedBytes
                        )
                        if (targetFile.exists()) targetFile.delete()
                        if (!partFile.renameTo(targetFile)) {
                            partFile.copyTo(targetFile, overwrite = true)
                            partFile.delete()
                        }
                        completedBeforeCurrent += targetFile.length()
                        downloaded = true
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        lastException = e
                    }
                }
                if (!downloaded) {
                    throw lastException ?: IllegalStateException("无法下载 ${asset.fileName}")
                }
            }
            Result.success(modelDir)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            _downloadProgress.value = _downloadProgress.value - spec.id
        }
    }

    private suspend fun downloadFileResumable(
        url: String,
        partFile: File,
        modelId: String,
        fileName: String,
        offsetBytes: Long,
        overallExpectedBytes: Long
    ) {
        val existingLen = if (partFile.exists()) partFile.length() else 0L
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "SubForge-Android/1.0")
        if (existingLen > 0L) {
            reqBuilder.header("Range", "bytes=$existingLen-")
        }

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful && response.code != 206) {
                throw IllegalStateException("HTTP ${response.code}: $url")
            }
            val body = response.body ?: throw IllegalStateException("Empty body: $url")
            val appendMode = response.code == 206 && existingLen > 0L
            val startPos = if (appendMode) existingLen else 0L
            val contentLen = body.contentLength()
            val fileTotalBytes = if (contentLen > 0) startPos + contentLen else overallExpectedBytes

            FileOutputStream(partFile, appendMode).use { fos ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var written = startPos
                    var lastEmit = 0L
                    while (true) {
                        if (!coroutineContext.isActive) {
                            throw CancellationException("Download cancelled")
                        }
                        val read = input.read(buffer)
                        if (read <= 0) break
                        fos.write(buffer, 0, read)
                        written += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 180L) {
                            lastEmit = now
                            val combinedDownloaded = offsetBytes + written
                            val denom = maxOf(overallExpectedBytes, offsetBytes + fileTotalBytes, 1L)
                            _downloadProgress.value = _downloadProgress.value + (
                                modelId to ModelDownloadProgress(
                                    modelId = modelId,
                                    currentFile = fileName,
                                    bytesDownloaded = combinedDownloaded,
                                    totalBytes = denom,
                                    fraction = (combinedDownloaded.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
                                )
                            )
                        }
                    }
                    fos.flush()
                }
            }
        }
    }

    suspend fun importCustomGgufModel(
        uri: Uri,
        promptFormat: PromptTemplateFormat = PromptTemplateFormat.AUTO
    ): Result<CustomModelEntity> = withContext(Dispatchers.IO) {
        try {
            val displayName = resolveDisplayName(uri) ?: "custom-${System.currentTimeMillis()}.gguf"
            val id = "custom-llm-${UUID.randomUUID().toString().take(8)}"
            val destDir = File(modelsRootDir, id).apply { mkdirs() }
            val destFile = File(destDir, displayName)

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output, bufferSize = 128 * 1024)
                }
            } ?: return@withContext Result.failure(IllegalStateException("无法读取所选模型文件"))

            val inferredFormat = if (promptFormat != PromptTemplateFormat.AUTO) {
                promptFormat
            } else {
                inferPromptFormatFromName(displayName)
            }

            val entity = CustomModelEntity(
                id = id,
                name = displayName.removeSuffix(".gguf"),
                categoryName = ModelCategory.LLM_TRANSLATE.name,
                localPath = destFile.absolutePath,
                promptFormatName = inferredFormat.name,
                sizeBytes = destFile.length()
            )
            dao.upsertCustomModel(entity)
            Result.success(entity)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteModel(spec: LocalModelSpec) = withContext(Dispatchers.IO) {
        if (spec.isCustom) {
            spec.customLocalPath?.let { File(it).parentFile?.deleteRecursively() }
            dao.deleteCustomModel(spec.id)
        } else {
            getModelDirectory(spec.id).deleteRecursively()
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    companion object {
        fun inferPromptFormatFromName(name: String): PromptTemplateFormat {
            val lower = name.lowercase()
            return when {
                "hy-mt" in lower || "hunyuan" in lower -> PromptTemplateFormat.HY_MT
                "sakura" in lower -> PromptTemplateFormat.SAKURA
                "gemma" in lower -> PromptTemplateFormat.GEMMA
                else -> PromptTemplateFormat.CHATML
            }
        }

        fun formatFileSize(bytes: Long): String {
            val kb = bytes / 1024.0
            val mb = kb / 1024.0
            val gb = mb / 1024.0
            return when {
                gb >= 1.0 -> String.format("%.2f GB", gb)
                mb >= 1.0 -> String.format("%.1f MB", mb)
                else -> String.format("%.0f KB", kb)
            }
        }
    }
}
