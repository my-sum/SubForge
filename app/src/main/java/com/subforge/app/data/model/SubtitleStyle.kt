package com.subforge.app.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class SubtitleDisplayMode(val label: String) {
    BILINGUAL_TRANSLATED_TOP("双语（上译下原）"),
    BILINGUAL_ORIGINAL_TOP("双语（上原下译）"),
    TRANSLATED_ONLY("仅译文"),
    ORIGINAL_ONLY("仅原文")
}

@Serializable
data class SubtitleStyle(
    val displayMode: SubtitleDisplayMode = SubtitleDisplayMode.BILINGUAL_TRANSLATED_TOP,
    val primaryTextSizeSp: Float = 22f,
    val secondaryTextSizeSp: Float = 16f,
    val primaryTextColorArgb: Long = 0xFFFFFFFFL,
    val secondaryTextColorArgb: Long = 0xFFE2E8F0L,
    val strokeColorArgb: Long = 0xFF000000L,
    val strokeWidthPx: Float = 4.5f,
    val backgroundColorArgb: Long = 0xFF000000L,
    val backgroundAlpha: Float = 0.48f,
    val bottomMarginFraction: Float = 0.06f,
    val horizontalPaddingFraction: Float = 0.06f,
    val boldPrimary: Boolean = true,
    val lineSpacingMultiplier: Float = 1.15f
)
