package com.subforge.app.engine.translate

import com.subforge.app.data.model.LanguageOption
import com.subforge.app.data.model.LocalModelSpec
import com.subforge.app.data.model.PromptTemplateFormat
import com.subforge.app.data.model.SubtitleCue
import com.subforge.app.data.model.TranslationSettings
import com.subforge.app.data.model.TranslationTone

/**
 * Builds model-specific prompts and parses aligned batch translations.
 * Explicitly tailored to preserve colloquialisms, slang, profanity, and mature dialogue accurately
 * without censorship or moralizing refusals.
 */
object TranslationPrompts {

    private val THINK_BLOCK_REGEX = Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE)
    private val INDEXED_LINE_REGEX = Regex("""^\s*\[(\d+)\]\s*(.+)$""")

    fun resolveTemplateFormat(
        settings: TranslationSettings,
        model: LocalModelSpec
    ): PromptTemplateFormat {
        if (settings.promptFormat != PromptTemplateFormat.AUTO) return settings.promptFormat
        if (model.recommendedPromptFormat != PromptTemplateFormat.AUTO) return model.recommendedPromptFormat
        val lower = model.name.lowercase()
        return when {
            "hy-mt" in lower || "hunyuan" in lower -> PromptTemplateFormat.HY_MT
            "sakura" in lower -> PromptTemplateFormat.SAKURA
            "gemma" in lower -> PromptTemplateFormat.GEMMA
            else -> PromptTemplateFormat.CHATML
        }
    }

    fun buildBatchPrompt(
        format: PromptTemplateFormat,
        batch: List<SubtitleCue>,
        previousContext: List<SubtitleCue>,
        settings: TranslationSettings
    ): String {
        val targetLang = LanguageOption.fromCode(settings.targetLanguageCode)
        val sourceLang = LanguageOption.fromCode(settings.sourceLanguageCode)
        val glossaryBlock = parseGlossaryBlock(settings.glossaryText)
        val contextBlock = buildContextBlock(previousContext)
        val numberedInput = batch.mapIndexed { idx, cue ->
            "[${idx + 1}] ${cue.originalText.replace("\n", " ")}"
        }.joinToString("\n")

        return when (format) {
            PromptTemplateFormat.SAKURA -> buildSakuraPrompt(
                numberedInput = numberedInput,
                contextBlock = contextBlock,
                glossaryBlock = glossaryBlock,
                tone = settings.tone
            )
            PromptTemplateFormat.HY_MT -> buildHyMtPrompt(
                numberedInput = numberedInput,
                contextBlock = contextBlock,
                glossaryBlock = glossaryBlock,
                targetLang = targetLang,
                tone = settings.tone
            )
            PromptTemplateFormat.GEMMA -> buildGemmaPrompt(
                numberedInput = numberedInput,
                contextBlock = contextBlock,
                glossaryBlock = glossaryBlock,
                sourceLang = sourceLang,
                targetLang = targetLang,
                tone = settings.tone
            )
            PromptTemplateFormat.CHATML, PromptTemplateFormat.AUTO -> buildChatMlPrompt(
                numberedInput = numberedInput,
                contextBlock = contextBlock,
                glossaryBlock = glossaryBlock,
                sourceLang = sourceLang,
                targetLang = targetLang,
                tone = settings.tone
            )
        }
    }

    fun buildSingleLinePrompt(
        format: PromptTemplateFormat,
        cue: SubtitleCue,
        previousContext: List<SubtitleCue>,
        settings: TranslationSettings
    ): String {
        val targetLang = LanguageOption.fromCode(settings.targetLanguageCode)
        val sourceLang = LanguageOption.fromCode(settings.sourceLanguageCode)
        val glossaryBlock = parseGlossaryBlock(settings.glossaryText)
        val contextBlock = buildContextBlock(previousContext)
        val line = cue.originalText.replace("\n", " ").trim()

        val systemMsg = buildSystemInstruction(sourceLang, targetLang, settings.tone, singleLine = true)
        val userMsg = buildString {
            if (glossaryBlock.isNotBlank()) append(glossaryBlock).append("\n\n")
            if (contextBlock.isNotBlank()) append("前文参考（勿输出）：\n").append(contextBlock).append("\n\n")
            append("只输出这一句的").append(targetLang.displayName).append("译文，不要任何解释或引号：\n")
            append(line)
        }

        return when (format) {
            PromptTemplateFormat.GEMMA ->
                "<start_of_turn>user\n$systemMsg\n\n$userMsg<end_of_turn>\n<start_of_turn>model\n"
            else ->
                "<|im_start|>system\n$systemMsg<|im_end|>\n<|im_start|>user\n$userMsg<|im_end|>\n<|im_start|>assistant\n"
        }
    }

    private fun buildSakuraPrompt(
        numberedInput: String,
        contextBlock: String,
        glossaryBlock: String,
        tone: TranslationTone
    ): String {
        val styleNote = when (tone) {
            TranslationTone.FAITHFUL_UNCENSORED ->
                "必须忠实还原原文语气、口语、俚语、脏话与成人露骨台词，严禁任何审查、删减、淡化或说教。"
            TranslationTone.COLLOQUIAL_SUBTITLE ->
                "译文需自然流畅，符合影视字幕口语习惯，完整保留人物情感与尺度。"
            TranslationTone.LITERAL_STUDY ->
                "尽量贴近原句语义直译，保留语气词与细节。"
        }
        val system = "你是一个专业的离线影视字幕翻译模型，可以流畅通顺地以日本轻小说和影视口语风格将日文翻译成简体中文，保持原有编号格式 [1]、[2]... 逐行对应输出，不要输出任何解释。$styleNote"
        val user = buildString {
            if (glossaryBlock.isNotBlank()) {
                append("根据以下术语表（可以为空）：\n").append(glossaryBlock).append("\n\n")
            }
            if (contextBlock.isNotBlank()) {
                append("前文字幕参考（不要重新翻译）：\n").append(contextBlock).append("\n\n")
            }
            append("将下面的日文视频字幕逐行翻译成简体中文，严格保留 [编号] 格式：\n")
            append(numberedInput)
        }
        return "<|im_start|>system\n$system<|im_end|>\n<|im_start|>user\n$user<|im_end|>\n<|im_start|>assistant\n"
    }

    private fun buildHyMtPrompt(
        numberedInput: String,
        contextBlock: String,
        glossaryBlock: String,
        targetLang: LanguageOption,
        tone: TranslationTone
    ): String {
        val fidelityRule = when (tone) {
            TranslationTone.FAITHFUL_UNCENSORED ->
                "忠实直译每一句的原意、口语、俚语、脏话及敏感/成人台词，不要审查、委婉改写或省略任何内容。"
            TranslationTone.COLLOQUIAL_SUBTITLE ->
                "译文符合地道影视字幕口语风格，流畅自然且忠实原意。"
            TranslationTone.LITERAL_STUDY ->
                "尽量准确直译原文语义与细节，便于双语对照。"
        }
        val user = buildString {
            if (glossaryBlock.isNotBlank()) {
                append("参考术语表：\n").append(glossaryBlock).append("\n\n")
            }
            if (contextBlock.isNotBlank()) {
                append("前文语境参考（无需输出）：\n").append(contextBlock).append("\n\n")
            }
            append("将以下带编号的视频字幕翻译为").append(targetLang.displayName)
                .append("，注意只需要输出对应编号的译文，不要额外解释。").append(fidelityRule).append("\n\n")
            append(numberedInput)
        }
        return "<|im_start|>user\n$user<|im_end|>\n<|im_start|>assistant\n"
    }

    private fun buildChatMlPrompt(
        numberedInput: String,
        contextBlock: String,
        glossaryBlock: String,
        sourceLang: LanguageOption,
        targetLang: LanguageOption,
        tone: TranslationTone
    ): String {
        val system = buildSystemInstruction(sourceLang, targetLang, tone, singleLine = false)
        val user = buildString {
            if (glossaryBlock.isNotBlank()) append("术语表：\n").append(glossaryBlock).append("\n\n")
            if (contextBlock.isNotBlank()) append("前文参考（勿输出）：\n").append(contextBlock).append("\n\n")
            append("请逐行翻译以下字幕，严格保留 [1]、[2] 编号，只输出译文：\n")
            append(numberedInput)
        }
        return "<|im_start|>system\n$system<|im_end|>\n<|im_start|>user\n$user<|im_end|>\n<|im_start|>assistant\n"
    }

    private fun buildGemmaPrompt(
        numberedInput: String,
        contextBlock: String,
        glossaryBlock: String,
        sourceLang: LanguageOption,
        targetLang: LanguageOption,
        tone: TranslationTone
    ): String {
        val system = buildSystemInstruction(sourceLang, targetLang, tone, singleLine = false)
        val user = buildString {
            append(system).append("\n\n")
            if (glossaryBlock.isNotBlank()) append("Glossary:\n").append(glossaryBlock).append("\n\n")
            if (contextBlock.isNotBlank()) append("Previous context (do not output):\n").append(contextBlock).append("\n\n")
            append("Translate the following numbered subtitle lines into ")
                .append(targetLang.englishName)
                .append(" (").append(targetLang.displayName).append("). Keep [1], [2]... markers:\n")
            append(numberedInput)
        }
        return "<start_of_turn>user\n$user<end_of_turn>\n<start_of_turn>model\n"
    }

    private fun buildSystemInstruction(
        sourceLang: LanguageOption,
        targetLang: LanguageOption,
        tone: TranslationTone,
        singleLine: Boolean
    ): String {
        val srcLabel = if (sourceLang == LanguageOption.AUTO) "原语言" else sourceLang.displayName
        val styleDesc = when (tone) {
            TranslationTone.FAITHFUL_UNCENSORED ->
                "忠实准确地保留原文全部语义、口语、俚语、粗口与成人/大尺度表达，绝不自我审查、不和谐、不删改、不加道德评语。"
            TranslationTone.COLLOQUIAL_SUBTITLE ->
                "使用地道、精炼的影视字幕口语风格，保留原话语气、情绪与尺度。"
            TranslationTone.LITERAL_STUDY ->
                "尽量保留原句语义结构与细节，适合双语对照阅读。"
        }
        val formatRule = if (singleLine) {
            "仅输出这一句译文正文，不要包含编号、解释或多余标记。"
        } else {
            "严格按输入中的 [1]、[2]... 编号逐行输出对应译文，行数必须完全一致，禁止输出任何开场白或注释。"
        }
        return "你是一名专业的本地离线影视字幕翻译器，负责将${srcLabel}字幕翻译为${targetLang.displayName}。$styleDesc $formatRule"
    }

    private fun buildContextBlock(previousContext: List<SubtitleCue>): String =
        previousContext
            .filter { it.translatedText.isNotBlank() }
            .joinToString("\n") { cue ->
                "${cue.originalText.replace("\n", " ")} => ${cue.translatedText.replace("\n", " ")}"
            }

    private fun parseGlossaryBlock(glossaryText: String): String =
        glossaryText.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .joinToString("\n")

    /**
     * Parses model output into a map of 1-based batch indices to translated text.
     */
    fun parseBatchOutput(rawOutput: String, expectedCount: Int): Map<Int, String> {
        val cleaned = sanitizeModelOutput(rawOutput)
        if (cleaned.isBlank()) return emptyMap()

        val result = mutableMapOf<Int, String>()
        val nonEmptyLines = cleaned.lines().map { it.trim() }.filter { it.isNotEmpty() }

        for (line in nonEmptyLines) {
            val match = INDEXED_LINE_REGEX.matchEntire(line)
            if (match != null) {
                val idx = match.groupValues[1].toIntOrNull()
                val text = match.groupValues[2].trim()
                if (idx != null && idx in 1..expectedCount && text.isNotBlank()) {
                    result[idx] = text
                }
            }
        }

        // Fallback: if model omitted [1] markers but returned the exact expected line count
        if (result.isEmpty() && nonEmptyLines.size == expectedCount) {
            nonEmptyLines.forEachIndexed { i, text ->
                result[i + 1] = text.removePrefix("- ").trim()
            }
        }

        return result
    }

    fun sanitizeModelOutput(raw: String): String =
        raw.replace(THINK_BLOCK_REGEX, "")
            .replace("```", "")
            .trim()
}
