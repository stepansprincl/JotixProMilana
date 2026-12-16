package com.jottix.app.domain.stroke

/**
 * Single stylus or finger sample in canvas pixel coordinates.
 *
 * @param x Canvas X coordinate in pixels (0..canvasWidth)
 * @param y Canvas Y coordinate in pixels (0..canvasHeight, top-down)
 * @param pressure Normalized pressure (0f..1f)
 * @param tilt Stylus tilt angle in radians (0 = perpendicular, PI/2 = flat)
 * @param orientation Stylus azimuth orientation in radians
 * @param timestampMs Event time in milliseconds
 */
data class StrokePoint(
    val x: Float,
    val y: Float,
    val pressure: Float = 1f,
    val tilt: Float = 0f,
    val orientation: Float = 0f,
    val timestampMs: Long = 0L,
)

/**
 * Discrete GPU stamp generated along a smoothed stroke path.
 */
data class BrushStamp(
    val x: Float,
    val y: Float,
    val radiusPx: Float,
    val alpha: Float,
    val angleRad: Float,
    val aspectRatio: Float,
    val seed: Float,
)
