package com.jottix.app.domain.text

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.roundToInt

/**
 * Built-in font families for rasterized text layers.
 */
enum class TextFontFamily {
    SANS,
    SERIF,
    MONOSPACE,
    CURSIVE,
}

/**
 * Horizontal paragraph alignment options for text layers.
 */
enum class TextAlignOption {
    LEFT,
    CENTER,
    RIGHT,
}

/**
 * Editable styling and placement metadata for a Jottix text layer.
 */
data class TextLayerConfig(
    val text: String = "",
    val fontFamily: TextFontFamily = TextFontFamily.SANS,
    val fontSizePx: Float = 72f,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val align: TextAlignOption = TextAlignOption.LEFT,
    /** Additional tracking in em units (0f = normal). */
    val letterSpacing: Float = 0f,
    /** Straight ARGB color (`0xAARRGGBB`). */
    val colorArgb: Int = 0xFF000000.toInt(),
    /** Anchor X coordinate in top-down canvas pixels. */
    val canvasX: Float = 120f,
    /** Anchor Y coordinate (top of text block) in top-down canvas pixels. */
    val canvasY: Float = 120f,
)

/**
 * Renders a [TextLayerConfig] onto a full-canvas premultiplied `ARGB_8888` [Bitmap]
 * using Android [TextPaint] and [StaticLayout].
 */
object TextLayerRenderer {

    fun renderToBitmap(
        config: TextLayerConfig,
        canvasWidth: Int,
        canvasHeight: Int,
    ): Bitmap {
        val safeW = canvasWidth.coerceAtLeast(1)
        val safeH = canvasHeight.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        if (config.text.isBlank()) return bitmap

        val baseTypeface = when (config.fontFamily) {
            TextFontFamily.SANS -> Typeface.SANS_SERIF
            TextFontFamily.SERIF -> Typeface.SERIF
            TextFontFamily.MONOSPACE -> Typeface.MONOSPACE
            TextFontFamily.CURSIVE -> Typeface.create("cursive", Typeface.NORMAL)
        }
        val style = when {
            config.isBold && config.isItalic -> Typeface.BOLD_ITALIC
            config.isBold -> Typeface.BOLD
            config.isItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = config.colorArgb
            textSize = config.fontSizePx.coerceIn(8f, 1024f)
            typeface = Typeface.create(baseTypeface, style)
            letterSpacing = config.letterSpacing.coerceIn(-0.2f, 1.0f)
        }

        val layoutAlignment = when (config.align) {
            TextAlignOption.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TextAlignOption.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignOption.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }

        val marginPx = 16f
        val layoutWidth = when (config.align) {
            TextAlignOption.LEFT -> (safeW - config.canvasX - marginPx).roundToInt().coerceIn(64, safeW)
            TextAlignOption.RIGHT -> (config.canvasX - marginPx).roundToInt().coerceIn(64, safeW)
            TextAlignOption.CENTER -> {
                val halfSpan = minOf(config.canvasX, safeW - config.canvasX)
                if (halfSpan >= 64f) {
                    (halfSpan * 2f).roundToInt().coerceIn(64, safeW)
                } else {
                    (safeW - marginPx * 2f).roundToInt().coerceIn(64, safeW)
                }
            }
        }

        val staticLayout = StaticLayout.Builder
            .obtain(config.text, 0, config.text.length, paint, layoutWidth)
            .setAlignment(layoutAlignment)
            .setIncludePad(false)
            .build()

        val drawX = when (config.align) {
            TextAlignOption.LEFT -> config.canvasX
            TextAlignOption.CENTER -> config.canvasX - layoutWidth * 0.5f
            TextAlignOption.RIGHT -> config.canvasX - layoutWidth.toFloat()
        }

        val canvas = Canvas(bitmap)
        canvas.save()
        canvas.translate(drawX, config.canvasY)
        staticLayout.draw(canvas)
        canvas.restore()

        return bitmap
    }
}
