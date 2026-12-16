package com.jottix.app.data.psd

import android.graphics.Bitmap
import com.jottix.app.domain.model.BlendMode

/**
 * Decoded Adobe Photoshop `.psd` document with full-canvas premultiplied ARGB_8888 layer bitmaps.
 */
data class PsdDocument(
    val width: Int,
    val height: Int,
    val dpi: Int = 300,
    val layers: List<PsdLayerData>,
    val compositeBitmap: Bitmap? = null,
)

/**
 * Single raster layer extracted from a `.psd` document.
 */
data class PsdLayerData(
    val name: String,
    val opacity: Float = 1f,
    val blendMode: BlendMode = BlendMode.NORMAL,
    val isVisible: Boolean = true,
    val left: Int = 0,
    val top: Int = 0,
    val bitmap: Bitmap,
)

/**
 * Pure-JVM representation of a PSD layer using premultiplied ARGB_8888 pixel arrays
 * (matching Android Bitmap ARGB_8888 premultiplied semantics).
 */
data class PsdRawLayer(
    val name: String,
    val opacity: Float = 1f,
    val blendMode: BlendMode = BlendMode.NORMAL,
    val isVisible: Boolean = true,
    val left: Int = 0,
    val top: Int = 0,
    val width: Int,
    val height: Int,
    val premulArgbPixels: IntArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PsdRawLayer) return false
        return name == other.name &&
            opacity == other.opacity &&
            blendMode == other.blendMode &&
            isVisible == other.isVisible &&
            left == other.left &&
            top == other.top &&
            width == other.width &&
            height == other.height &&
            premulArgbPixels.contentEquals(other.premulArgbPixels)
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + opacity.hashCode()
        result = 31 * result + blendMode.hashCode()
        result = 31 * result + isVisible.hashCode()
        result = 31 * result + left
        result = 31 * result + top
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + premulArgbPixels.contentHashCode()
        return result
    }
}

/**
 * Pure-JVM representation of a PSD document for unit testing without Android Bitmap dependencies.
 */
data class PsdRawDocument(
    val width: Int,
    val height: Int,
    val dpi: Int = 300,
    val layers: List<PsdRawLayer>,
    val compositePremulArgb: IntArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PsdRawDocument) return false
        return width == other.width &&
            height == other.height &&
            dpi == other.dpi &&
            layers == other.layers &&
            (compositePremulArgb == null && other.compositePremulArgb == null ||
                compositePremulArgb != null && other.compositePremulArgb != null &&
                compositePremulArgb.contentEquals(other.compositePremulArgb))
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + dpi
        result = 31 * result + layers.hashCode()
        result = 31 * result + (compositePremulArgb?.contentHashCode() ?: 0)
        return result
    }
}
