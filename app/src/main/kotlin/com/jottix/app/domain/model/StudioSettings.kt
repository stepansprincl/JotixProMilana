package com.jottix.app.domain.model

enum class InputMode {
    /** Stylus draws; fingers exclusively control canvas gestures (zoom, pan, rotate, undo/redo). */
    STYLUS_ONLY_DRAW,

    /** Both stylus and single-finger drag draw; 2+ fingers control gestures. */
    STYLUS_AND_FINGER_DRAW,
}

enum class ThemeMode {
    DARK,
    LIGHT,
    SYSTEM,
}

enum class ActiveTool {
    BRUSH,
    SMUDGE,
    ERASER,
    FILL,
    EYEDROPPER,
    SELECT,
    TRANSFORM,
    LIQUIFY,
    TEXT,
}

enum class ExportFormat(val extension: String, val mimeType: String, val label: String) {
    PNG("png", "image/png", "PNG"),
    JPEG("jpg", "image/jpeg", "JPG"),
    WEBP("webp", "image/webp", "WebP"),
}

data class StudioSettings(
    val inputMode: InputMode = InputMode.STYLUS_ONLY_DRAW,
    val leftHandedMode: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val pinnedLayersPanel: Boolean = false,
    val pinnedColorPanel: Boolean = false,
    val showStylusHoverCursor: Boolean = true,
    val twoFingerUndoEnabled: Boolean = true,
    val threeFingerRedoEnabled: Boolean = true,
    val longPressEyedropperEnabled: Boolean = true,
    val quickShapeEnabled: Boolean = true,
    val fourFingerZenEnabled: Boolean = true,
    val threeFingerQuickMenuEnabled: Boolean = true,
    val fillTolerance: Float = 0.15f,
    val showReferenceWindow: Boolean = false,
    val timelapseEnabled: Boolean = true,
    val recentColors: List<Int> = listOf(
        0xFF1A1C20.toInt(),
        0xFFFFFFFF.toInt(),
        0xFFE63946.toInt(),
        0xFFF4A261.toInt(),
        0xFFE9C46A.toInt(),
        0xFF2A9D8F.toInt(),
        0xFF457B9D.toInt(),
        0xFF6C5CE7.toInt(),
    ),
)
