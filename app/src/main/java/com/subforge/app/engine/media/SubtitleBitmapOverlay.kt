package com.subforge.app.engine.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.annotation.OptIn
import androidx.media3.common.OverlaySettings
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.StaticOverlaySettings
import com.subforge.app.data.model.SubtitleCue
import com.subforge.app.data.model.SubtitleDisplayMode
import com.subforge.app.data.model.SubtitleStyle
import kotlin.math.roundToInt

/**
 * High-speed hardware-compatible Media3 BitmapOverlay for burning crisp bilingual subtitles.
 * Caches the rasterized Bitmap per active cue so a 60fps video only draws once per subtitle line
 * instead of re-rasterizing every frame.
 */
@OptIn(UnstableApi::class)
class SubtitleBitmapOverlay(
    cues: List<SubtitleCue>,
    private val style: SubtitleStyle,
    private val videoWidth: Int,
    private val videoHeight: Int,
    private val clipOffsetMs: Long = 0L
) : BitmapOverlay() {

    private val sortedCues = cues.sortedBy { it.startMs }
    private val safeWidth = videoWidth.coerceIn(320, 3840)
    private val safeHeight = videoHeight.coerceIn(240, 3840)

    // Scale font sizes proportionally to video height (baseline = 720p)
    private val heightScale = safeHeight / 720f
    private val bandHeight = (safeHeight * 0.34f).roundToInt().coerceIn(160, safeHeight)

    private val overlaySettings: OverlaySettings = StaticOverlaySettings.Builder()
        .setBackgroundFrameAnchor(0f, -1f)
        .setOverlayFrameAnchor(0f, -1f)
        .setAlphaScale(1f)
        .build()

    private val emptyBitmap: Bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
    private var cachedCueKey: String? = null
    private var cachedBitmap: Bitmap? = null

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = overlaySettings

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val currentMs = clipOffsetMs + presentationTimeUs / 1_000L
        val activeCue = findActiveCue(currentMs) ?: return emptyBitmap

        val (primaryText, secondaryText) = resolveLines(activeCue)
        if (primaryText.isBlank() && secondaryText.isBlank()) return emptyBitmap

        val key = "${activeCue.id}|$primaryText|$secondaryText"
        if (key == cachedCueKey && cachedBitmap != null && !cachedBitmap!!.isRecycled) {
            return cachedBitmap!!
        }

        val rendered = renderSubtitleBand(primaryText, secondaryText)
        cachedCueKey = key
        cachedBitmap = rendered
        return rendered
    }

    override fun release() {
        super.release()
        cachedBitmap = null
        cachedCueKey = null
    }

    private fun findActiveCue(positionMs: Long): SubtitleCue? {
        // Binary search on sortedCues for fast frame-by-frame lookup
        var lo = 0
        var hi = sortedCues.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cue = sortedCues[mid]
            when {
                positionMs < cue.startMs -> hi = mid - 1
                positionMs > cue.endMs -> lo = mid + 1
                else -> return cue
            }
        }
        return null
    }

    private fun resolveLines(cue: SubtitleCue): Pair<String, String> {
        val orig = cue.originalText.trim()
        val trans = cue.translatedText.trim()
        return when (style.displayMode) {
            SubtitleDisplayMode.ORIGINAL_ONLY -> orig to ""
            SubtitleDisplayMode.TRANSLATED_ONLY -> trans.ifBlank { orig } to ""
            SubtitleDisplayMode.BILINGUAL_TRANSLATED_TOP -> when {
                trans.isNotBlank() && orig.isNotBlank() -> trans to orig
                trans.isNotBlank() -> trans to ""
                else -> orig to ""
            }
            SubtitleDisplayMode.BILINGUAL_ORIGINAL_TOP -> when {
                orig.isNotBlank() && trans.isNotBlank() -> orig to trans
                orig.isNotBlank() -> orig to ""
                else -> trans to ""
            }
        }
    }

    private fun renderSubtitleBand(primary: String, secondary: String): Bitmap {
        val bmp = Bitmap.createBitmap(safeWidth, bandHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT)

        val hMargin = (safeWidth * style.horizontalPaddingFraction.coerceIn(0.03f, 0.15f)).roundToInt()
        val maxTextWidth = (safeWidth - hMargin * 2).coerceAtLeast(160)

        val primaryPx = style.primaryTextSizeSp * 1.45f * heightScale
        val secondaryPx = style.secondaryTextSizeSp * 1.40f * heightScale
        val strokePx = style.strokeWidthPx * heightScale

        val primaryFill = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.primaryTextColorArgb.toInt()
            textSize = primaryPx
            typeface = if (style.boldPrimary) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val primaryStroke = TextPaint(primaryFill).apply {
            this.style = Paint.Style.STROKE
            strokeWidth = strokePx
            strokeJoin = Paint.Join.ROUND
            color = style.strokeColorArgb.toInt()
        }

        val secondaryFill = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.secondaryTextColorArgb.toInt()
            textSize = secondaryPx
            typeface = Typeface.DEFAULT
        }
        val secondaryStroke = TextPaint(secondaryFill).apply {
            this.style = Paint.Style.STROKE
            strokeWidth = (strokePx * 0.85f).coerceAtLeast(1.5f)
            strokeJoin = Paint.Join.ROUND
            color = style.strokeColorArgb.toInt()
        }

        val primaryLayout = if (primary.isNotBlank()) buildLayout(primary, primaryFill, maxTextWidth) else null
        val primaryStrokeLayout = if (primary.isNotBlank()) buildLayout(primary, primaryStroke, maxTextWidth) else null
        val secondaryLayout = if (secondary.isNotBlank()) buildLayout(secondary, secondaryFill, maxTextWidth) else null
        val secondaryStrokeLayout = if (secondary.isNotBlank()) buildLayout(secondary, secondaryStroke, maxTextWidth) else null

        val gapBetween = if (primaryLayout != null && secondaryLayout != null) (8f * heightScale) else 0f
        val totalTextHeight = (primaryLayout?.height ?: 0) + (secondaryLayout?.height ?: 0) + gapBetween
        val maxMeasuredLineWidth = maxOf(
            measureMaxLineWidth(primaryLayout),
            measureMaxLineWidth(secondaryLayout)
        )

        val padX = 18f * heightScale
        val padY = 10f * heightScale
        val bottomOffset = (safeHeight * style.bottomMarginFraction.coerceIn(0.02f, 0.25f))
        val boxBottom = (bandHeight - bottomOffset).coerceIn(totalTextHeight + padY * 2f, bandHeight.toFloat())
        val boxTop = (boxBottom - totalTextHeight - padY * 2f).coerceAtLeast(4f)

        // Draw translucent backdrop pill if alpha > 0
        if (style.backgroundAlpha > 0.01f && maxMeasuredLineWidth > 0f) {
            val boxWidth = (maxMeasuredLineWidth + padX * 2f).coerceAtMost(safeWidth - hMargin.toFloat())
            val boxLeft = (safeWidth - boxWidth) / 2f
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = style.backgroundColorArgb.toInt()
                alpha = (style.backgroundAlpha.coerceIn(0f, 1f) * 255f).roundToInt()
            }
            val radius = 12f * heightScale
            canvas.drawRoundRect(RectF(boxLeft, boxTop, boxLeft + boxWidth, boxBottom), radius, radius, bgPaint)
        }

        var cursorY = boxTop + padY
        val layoutLeft = (safeWidth - maxTextWidth) / 2f

        if (primaryLayout != null && primaryStrokeLayout != null) {
            canvas.save()
            canvas.translate(layoutLeft, cursorY)
            if (strokePx > 0.5f) primaryStrokeLayout.draw(canvas)
            primaryLayout.draw(canvas)
            canvas.restore()
            cursorY += primaryLayout.height + gapBetween
        }

        if (secondaryLayout != null && secondaryStrokeLayout != null) {
            canvas.save()
            canvas.translate(layoutLeft, cursorY)
            if (strokePx > 0.5f) secondaryStrokeLayout.draw(canvas)
            secondaryLayout.draw(canvas)
            canvas.restore()
        }

        return bmp
    }

    private fun buildLayout(text: String, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, style.lineSpacingMultiplier)
            .setIncludePad(false)
            .build()

    private fun measureMaxLineWidth(layout: StaticLayout?): Float {
        if (layout == null) return 0f
        var maxW = 0f
        for (i in 0 until layout.lineCount) {
            maxW = maxOf(maxW, layout.getLineWidth(i))
        }
        return maxW
    }
}
