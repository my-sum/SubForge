package com.subforge.app.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class TranslationTone(val label: String, val description: String) {
    FAITHFUL_UNCENSORED(
        "忠实直译（无审查）",
        "完整保留口语、俚语、粗口与原始尺度，不美化、不删减、不说教"
    ),
    COLLOQUIAL_SUBTITLE(
        "影视口语自然风",
        "贴合字幕阅读节奏，自然流畅，保留人物语气与情绪"
    ),
    LITERAL_STUDY(
        "精准对照学习风",
        "尽量贴近原句词序与语义，便于对照原声学习"
    )
}

@Serializable
enum class PromptTemplateFormat(val label: String) {
    AUTO("自动识别模型模板"),
    HY_MT("腾讯 HY-MT1.5 专用模板"),
    SAKURA("SakuraLLM 日译中模板"),
    CHATML("ChatML（Qwen / 通用微调）"),
    GEMMA("Gemma / TranslateGemma")
}

@Serializable
enum class LanguageOption(val code: String, val displayName: String, val englishName: String) {
    AUTO("auto", "自动检测", "Auto"),
    ZH("zh", "简体中文", "Simplified Chinese"),
    ZH_TW("zh-TW", "繁体中文", "Traditional Chinese"),
    JA("ja", "日语", "Japanese"),
    EN("en", "英语", "English"),
    KO("ko", "韩语", "Korean"),
    YUE("yue", "粤语", "Cantonese"),
    FR("fr", "法语", "French"),
    DE("de", "德语", "German"),
    ES("es", "西班牙语", "Spanish"),
    RU("ru", "俄语", "Russian");

    companion object {
        fun fromCode(code: String): LanguageOption =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: AUTO
    }
}

@Serializable
data class TranslationSettings(
    val sourceLanguageCode: String = LanguageOption.AUTO.code,
    val targetLanguageCode: String = LanguageOption.ZH.code,
    val tone: TranslationTone = TranslationTone.FAITHFUL_UNCENSORED,
    val promptFormat: PromptTemplateFormat = PromptTemplateFormat.AUTO,
    val batchSize: Int = 6,
    val contextWindow: Int = 3,
    val temperature: Float = 0.25f,
    val maxTokensPerBatch: Int = 1024,
    val cpuThreads: Int = 6,
    val contextLength: Int = 4096,
    val glossaryText: String = "",
    val activeAsrModelId: String = "sensevoice-small-int8",
    val activeLlmModelId: String = "hy-mt15-1.8b-q4",
    val useHfMirror: Boolean = true,
    val vadThreshold: Float = 0.45f,
    val vadMinSilenceSec: Float = 0.35f,
    val vadMaxSpeechSec: Float = 12.0f
)
