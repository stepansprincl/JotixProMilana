package com.jottix.app.domain.guides

/**
 * Available drawing guide and symmetry modes for the studio canvas.
 */
enum class GuideMode {
    NONE,
    GRID_2D,
    SYMMETRY_VERTICAL,
    SYMMETRY_HORIZONTAL,
    SYMMETRY_QUADRANT,
    SYMMETRY_RADIAL,
    PERSPECTIVE_1PT,
    PERSPECTIVE_2PT,
}

/**
 * Normalized 2D coordinate in canvas space where (0, 0) is top-left and (1, 1) is bottom-right.
 * Perspective vanishing points are permitted to lie outside [0, 1] for off-canvas perspective.
 */
data class NormalizedPoint(
    val x: Float = 0.5f,
    val y: Float = 0.5f,
) {
    fun toCanvasX(canvasWidth: Int): Float = x * canvasWidth
    fun toCanvasY(canvasHeight: Int): Float = y * canvasHeight
}

/**
 * Configuration for visual drawing guides, live symmetry mirroring, assisted drawing snapping,
 * and QuickShape hold recognition.
 */
data class DrawingGuideConfig(
    val mode: GuideMode = GuideMode.NONE,
    val gridSpacingPx: Float = 64f,
    val centerXNorm: Float = 0.5f,
    val centerYNorm: Float = 0.5f,
    val radialSegments: Int = 8,
    val radialRotationalOnly: Boolean = false,
    val vanishingPoint1Norm: NormalizedPoint = NormalizedPoint(0.5f, 0.5f),
    val vanishingPoint2Norm: NormalizedPoint = NormalizedPoint(0.85f, 0.5f),
    val assistedDrawing: Boolean = false,
    val quickShapeEnabled: Boolean = true,
    val opacity: Float = 0.55f,
) {
    val isSymmetryMode: Boolean
        get() = when (mode) {
            GuideMode.SYMMETRY_VERTICAL,
            GuideMode.SYMMETRY_HORIZONTAL,
            GuideMode.SYMMETRY_QUADRANT,
            GuideMode.SYMMETRY_RADIAL,
            -> true
            else -> false
        }

    val isPerspectiveMode: Boolean
        get() = mode == GuideMode.PERSPECTIVE_1PT || mode == GuideMode.PERSPECTIVE_2PT

    val isAssistableMode: Boolean
        get() = mode == GuideMode.GRID_2D || isPerspectiveMode

    /**
     * Returns a copy with all numeric fields coerced to safe valid ranges.
     */
    fun clamped(): DrawingGuideConfig = copy(
        gridSpacingPx = gridSpacingPx.coerceIn(MIN_GRID_SPACING_PX, MAX_GRID_SPACING_PX),
        centerXNorm = centerXNorm.coerceIn(0f, 1f),
        centerYNorm = centerYNorm.coerceIn(0f, 1f),
        radialSegments = radialSegments.coerceIn(MIN_RADIAL_SEGMENTS, MAX_RADIAL_SEGMENTS),
        vanishingPoint1Norm = NormalizedPoint(
            x = vanishingPoint1Norm.x.coerceIn(MIN_VP_NORM, MAX_VP_NORM),
            y = vanishingPoint1Norm.y.coerceIn(MIN_VP_NORM, MAX_VP_NORM),
        ),
        vanishingPoint2Norm = NormalizedPoint(
            x = vanishingPoint2Norm.x.coerceIn(MIN_VP_NORM, MAX_VP_NORM),
            y = vanishingPoint2Norm.y.coerceIn(MIN_VP_NORM, MAX_VP_NORM),
        ),
        opacity = opacity.coerceIn(MIN_OPACITY, MAX_OPACITY),
    )

    /**
     * Switches [mode] while placing sensible default vanishing points when entering
     * 1-point or 2-point perspective from another mode.
     */
    fun withMode(newMode: GuideMode): DrawingGuideConfig {
        if (newMode == mode) return this
        return when (newMode) {
            GuideMode.PERSPECTIVE_1PT -> copy(
                mode = newMode,
                vanishingPoint1Norm = if (mode == GuideMode.PERSPECTIVE_2PT) {
                    NormalizedPoint(0.5f, (vanishingPoint1Norm.y + vanishingPoint2Norm.y) * 0.5f)
                } else {
                    vanishingPoint1Norm
                },
            )
            GuideMode.PERSPECTIVE_2PT -> copy(
                mode = newMode,
                vanishingPoint1Norm = if (vanishingPoint1Norm == NormalizedPoint(0.5f, 0.5f)) {
                    NormalizedPoint(0.15f, 0.5f)
                } else {
                    vanishingPoint1Norm
                },
                vanishingPoint2Norm = if (vanishingPoint2Norm == vanishingPoint1Norm) {
                    NormalizedPoint(0.85f, 0.5f)
                } else {
                    vanishingPoint2Norm
                },
            )
            else -> copy(mode = newMode)
        }
    }

    companion object {
        const val MIN_GRID_SPACING_PX = 8f
        const val MAX_GRID_SPACING_PX = 512f
        const val MIN_RADIAL_SEGMENTS = 3
        const val MAX_RADIAL_SEGMENTS = 16
        const val MIN_VP_NORM = -2f
        const val MAX_VP_NORM = 3f
        const val MIN_OPACITY = 0.05f
        const val MAX_OPACITY = 1f
    }
}
