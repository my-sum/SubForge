package com.subforge.app.data.model

enum class ModelCategory(val label: String) {
    VAD("语音切分 (VAD)"),
    ASR("语音识别 (ASR)"),
    LLM_TRANSLATE("本地翻译大模型 (GGUF)")
}

enum class AsrArchitecture {
    NONE,
    SENSE_VOICE,
    WHISPER
}

data class ModelFileAsset(
    val fileName: String,
    /**
     * HuggingFace path relative to host root, e.g. "tencent/HY-MT1.5-7B-GGUF/resolve/main/HY-MT1.5-7B-Q4_K_M.gguf"
     * OR full https URL for non-HF sources.
     */
    val hfRelativePath: String? = null,
    val directUrl: String? = null,
    val expectedSizeMb: Long = 0L
)

data class LocalModelSpec(
    val id: String,
    val name: String,
    val subtitle: String,
    val category: ModelCategory,
    val asrArch: AsrArchitecture = AsrArchitecture.NONE,
    val recommendedPromptFormat: PromptTemplateFormat = PromptTemplateFormat.AUTO,
    val minRamGb: Int = 6,
    val sizeDisplay: String,
    val languageTags: List<String>,
    val files: List<ModelFileAsset>,
    val isCustom: Boolean = false,
    val customLocalPath: String? = null
)

object ModelCatalog {
    const val VAD_SILERO_ID = "silero-vad-v5"

    val builtInModels: List<LocalModelSpec> = listOf(
        // 1. Silero VAD (required by ASR pipeline to remove silence/BGM hallucinations)
        LocalModelSpec(
            id = VAD_SILERO_ID,
            name = "Silero VAD v5",
            subtitle = "人声活动检测（消除静音与背景音乐幻觉，所有 ASR 必备）",
            category = ModelCategory.VAD,
            minRamGb = 4,
            sizeDisplay = "2.2 MB",
            languageTags = listOf("全语种通用"),
            files = listOf(
                ModelFileAsset(
                    fileName = "silero_vad.onnx",
                    hfRelativePath = "csukuangfj/sherpa-onnx-models/resolve/main/silero_vad.onnx",
                    directUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
                    expectedSizeMb = 2
                )
            )
        ),

        // 2. ASR Models (sherpa-onnx)
        LocalModelSpec(
            id = "sensevoice-small-int8",
            name = "SenseVoiceSmall (INT8)",
            subtitle = "中/日/英/粤/韩极速高精识别，抗 BGM 与笑声干扰，手机端 10x+ 实时速",
            category = ModelCategory.ASR,
            asrArch = AsrArchitecture.SENSE_VOICE,
            minRamGb = 6,
            sizeDisplay = "239 MB",
            languageTags = listOf("中文", "日语", "英语", "粤语", "韩语"),
            files = listOf(
                ModelFileAsset(
                    fileName = "model.int8.onnx",
                    hfRelativePath = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx",
                    expectedSizeMb = 239
                ),
                ModelFileAsset(
                    fileName = "tokens.txt",
                    hfRelativePath = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt",
                    expectedSizeMb = 1
                )
            )
        ),
        LocalModelSpec(
            id = "whisper-large-v3-turbo-int8",
            name = "Whisper Large-v3-Turbo (INT8)",
            subtitle = "旗舰 99 语种顶级离线识别精度（16GB 旗舰机强推，覆盖欧美及小语种）",
            category = ModelCategory.ASR,
            asrArch = AsrArchitecture.WHISPER,
            minRamGb = 12,
            sizeDisplay = "1.03 GB",
            languageTags = listOf("99 语种全能", "英语", "日语", "欧洲语种"),
            files = listOf(
                ModelFileAsset(
                    fileName = "turbo-encoder.int8.onnx",
                    hfRelativePath = "csukuangfj/sherpa-onnx-whisper-turbo/resolve/main/turbo-encoder.int8.onnx",
                    expectedSizeMb = 675
                ),
                ModelFileAsset(
                    fileName = "turbo-decoder.int8.onnx",
                    hfRelativePath = "csukuangfj/sherpa-onnx-whisper-turbo/resolve/main/turbo-decoder.int8.onnx",
                    expectedSizeMb = 361
                ),
                ModelFileAsset(
                    fileName = "turbo-tokens.txt",
                    hfRelativePath = "csukuangfj/sherpa-onnx-whisper-turbo/resolve/main/turbo-tokens.txt",
                    expectedSizeMb = 1
                )
            )
        ),

        // 3. Offline Translation LLMs (llama.cpp GGUF)
        LocalModelSpec(
            id = "hy-mt15-7b-q4",
            name = "腾讯 HY-MT1.5-7B (Q4_K_M)",
            subtitle = "16GB 旗舰机首选！多语种专用翻译模型，上下文自然、口语俚语精准、无闲聊拒答",
            category = ModelCategory.LLM_TRANSLATE,
            recommendedPromptFormat = PromptTemplateFormat.HY_MT,
            minRamGb = 12,
            sizeDisplay = "4.5 GB",
            languageTags = listOf("多语种旗舰", "英/日/韩/欧 ⇄ 中"),
            files = listOf(
                ModelFileAsset(
                    fileName = "HY-MT1.5-7B-Q4_K_M.gguf",
                    hfRelativePath = "tencent/HY-MT1.5-7B-GGUF/resolve/main/HY-MT1.5-7B-Q4_K_M.gguf",
                    expectedSizeMb = 4500
                )
            )
        ),
        LocalModelSpec(
            id = "hy-mt15-1.8b-q4",
            name = "腾讯 HY-MT1.5-1.8B (Q4_K_M)",
            subtitle = "轻量极速多语种翻译主力，8GB+ 机型流畅运行，速度快、发热低",
            category = ModelCategory.LLM_TRANSLATE,
            recommendedPromptFormat = PromptTemplateFormat.HY_MT,
            minRamGb = 6,
            sizeDisplay = "1.1 GB",
            languageTags = listOf("多语种极速", "英/日/韩/欧 ⇄ 中"),
            files = listOf(
                ModelFileAsset(
                    fileName = "HY-MT1.5-1.8B-Q4_K_M.gguf",
                    hfRelativePath = "tencent/HY-MT1.5-1.8B-GGUF/resolve/main/HY-MT1.5-1.8B-Q4_K_M.gguf",
                    expectedSizeMb = 1100
                )
            )
        ),
        LocalModelSpec(
            id = "sakura-7b-qwen25-iq4xs",
            name = "SakuraLLM 7B v1.0 (IQ4_XS)",
            subtitle = "16GB 旗舰机日译中顶配神器！影视/ACG/亲密及大尺度口语台词直译不和谐",
            category = ModelCategory.LLM_TRANSLATE,
            recommendedPromptFormat = PromptTemplateFormat.SAKURA,
            minRamGb = 12,
            sizeDisplay = "4.3 GB",
            languageTags = listOf("日语 → 中文专精", "大尺度无审查"),
            files = listOf(
                ModelFileAsset(
                    fileName = "sakura-7b-qwen2.5-v1.0-iq4xs.gguf",
                    hfRelativePath = "SakuraLLM/Sakura-7B-Qwen2.5-v1.0-GGUF/resolve/main/sakura-7b-qwen2.5-v1.0-iq4xs.gguf",
                    expectedSizeMb = 4300
                )
            )
        ),
        LocalModelSpec(
            id = "sakura-1.5b-qwen25-q4km",
            name = "SakuraLLM 1.5B v1.0 (Q4_K_M)",
            subtitle = "超轻量日译中无审查模型，长视频极速批翻，手机发热量极低",
            category = ModelCategory.LLM_TRANSLATE,
            recommendedPromptFormat = PromptTemplateFormat.SAKURA,
            minRamGb = 6,
            sizeDisplay = "1.0 GB",
            languageTags = listOf("日语 → 中文轻量", "大尺度无审查"),
            files = listOf(
                ModelFileAsset(
                    fileName = "sakura-1.5b-qwen2.5-v1.0-q4km.gguf",
                    hfRelativePath = "SakuraLLM/Sakura-1.5B-Qwen2.5-v1.0-GGUF/resolve/main/sakura-1.5b-qwen2.5-v1.0-q4km.gguf",
                    expectedSizeMb = 1000
                )
            )
        )
    )
}
