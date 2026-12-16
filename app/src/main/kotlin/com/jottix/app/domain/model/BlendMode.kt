package com.jottix.app.domain.model

/**
 * Full pro blend mode catalog aligned with OpenGL ES 3.0 shader IDs and Photoshop PSD 4-char keys.
 */
enum class BlendMode(
    val glShaderId: Int,
    val psdKey: String,
    val displayName: String,
) {
    NORMAL(0, "norm", "Normal"),
    MULTIPLY(1, "mul ", "Multiply"),
    SCREEN(2, "scrn", "Screen"),
    OVERLAY(3, "over", "Overlay"),
    SOFT_LIGHT(4, "sLit", "Soft Light"),
    HARD_LIGHT(5, "hLit", "Hard Light"),
    ADD(6, "lddg", "Add (Linear Dodge)"),
    COLOR_DODGE(7, "div ", "Color Dodge"),
    COLOR_BURN(8, "idiv", "Color Burn"),
    DARKEN(9, "dark", "Darken"),
    LIGHTEN(10, "lite", "Lighten"),
    DIFFERENCE(11, "diff", "Difference"),
    HUE(12, "hue ", "Hue"),
    SATURATION(13, "sat ", "Saturation"),
    COLOR(14, "colr", "Color"),
    LUMINOSITY(15, "lum ", "Luminosity");

    companion object {
        fun fromPsdKey(key: String): BlendMode =
            entries.firstOrNull { it.psdKey == key } ?: NORMAL
    }
}
