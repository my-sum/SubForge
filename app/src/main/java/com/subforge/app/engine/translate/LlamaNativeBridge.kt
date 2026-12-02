package com.subforge.app.engine.translate

import com.subforge.app.BuildConfig

/**
 * JNI wrapper around our native libsubforge_llama.so compiled directly against llama.cpp.
 */
object LlamaNativeBridge {

    @Volatile
    private var libraryLoaded = false

    @Volatile
    private var loadError: String? = null

    fun ensureLoaded(): Boolean {
        if (libraryLoaded) return true
        if (!BuildConfig.LLAMA_NATIVE_ENABLED) {
            loadError = "当前 APK 未编译 llama.cpp 原生库，请通过 GitHub Actions 或 fetch-deps 后重新编译。"
            return false
        }
        return try {
            System.loadLibrary("subforge_llama")
            libraryLoaded = true
            true
        } catch (t: Throwable) {
            loadError = "加载 libsubforge_llama.so 失败: ${t.message}"
            false
        }
    }

    fun lastLoadError(): String? = loadError

    external fun nativeLoadModel(modelPath: String, nCtx: Int, nThreads: Int): Long

    external fun nativeComplete(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        stopSequences: Array<String>
    ): String

    external fun nativeRequestCancel(handle: Long)

    external fun nativeUnloadModel(handle: Long)
}
