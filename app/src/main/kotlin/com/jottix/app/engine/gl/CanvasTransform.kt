package com.jottix.app.engine.gl

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure-Kotlin 2D viewport <-> canvas transform supporting zoom, pan, and rotation around any pivot.
 *
 * Canvas coordinate space: (0, 0) top-left -> (canvasWidth, canvasHeight) bottom-right.
 * Screen coordinate space: (0, 0) top-left -> (viewportWidth, viewportHeight) bottom-right.
 */
data class CanvasTransform(
    val canvasWidth: Int = 1920,
    val canvasHeight: Int = 1080,
    val viewportWidth: Int = 1920,
    val viewportHeight: Int = 1080,
    /** Screen X coordinate of canvas center */
    val offsetX: Float = 960f,
    /** Screen Y coordinate of canvas center */
    val offsetY: Float = 540f,
    /** Pixels on screen per 1 pixel on canvas */
    val scale: Float = 1f,
    /** Clockwise rotation in radians (in top-down screen space) */
    val rotationRad: Float = 0f,
    /** Horizontal mirror flip of canvas view */
    val flipHorizontal: Boolean = false,
    /** Vertical mirror flip of canvas view */
    val flipVertical: Boolean = false,
) {
    val zoomPercent: Int
        get() = (scale * 100f).toInt().coerceAtLeast(1)

    val rotationDegrees: Float
        get() {
            var deg = Math.toDegrees(rotationRad.toDouble()).toFloat() % 360f
            if (deg > 180f) deg -= 360f
            if (deg < -180f) deg += 360f
            return deg
        }

    fun fitToViewport(paddingPx: Float = 72f, resetFlip: Boolean = false): CanvasTransform {
        if (viewportWidth <= 0 || viewportHeight <= 0 || canvasWidth <= 0 || canvasHeight <= 0) {
            return this
        }
        val availW = (viewportWidth - paddingPx * 2f).coerceAtLeast(64f)
        val availH = (viewportHeight - paddingPx * 2f).coerceAtLeast(64f)
        val fitScale = min(availW / canvasWidth.toFloat(), availH / canvasHeight.toFloat())
            .coerceIn(MIN_SCALE, MAX_SCALE)
        return copy(
            offsetX = viewportWidth * 0.5f,
            offsetY = viewportHeight * 0.5f,
            scale = fitScale,
            rotationRad = 0f,
            flipHorizontal = if (resetFlip) false else flipHorizontal,
            flipVertical = if (resetFlip) false else flipVertical,
        )
    }

    /**
     * Applies simultaneous pan, zoom, and rotation anchored around screen coordinate ([pivotX], [pivotY]).
     * Because horizontal/vertical flip is applied in canvas-local space prior to screen rotation and offset,
     * pan direction and clockwise rotation always remain visually natural on screen even when flipped.
     */
    fun applyGesture(
        panDx: Float,
        panDy: Float,
        zoomFactor: Float,
        rotationDeltaRad: Float,
        pivotX: Float,
        pivotY: Float,
    ): CanvasTransform {
        val newScale = (scale * zoomFactor).coerceIn(MIN_SCALE, MAX_SCALE)
        val actualZoom = newScale / scale
        val newRot = normalizeAngle(rotationRad + rotationDeltaRad)

        // Vector from pivot to current canvas center
        val vx = offsetX - pivotX
        val vy = offsetY - pivotY

        val cosD = cos(rotationDeltaRad)
        val sinD = sin(rotationDeltaRad)

        val rx = (vx * cosD - vy * sinD) * actualZoom
        val ry = (vx * sinD + vy * cosD) * actualZoom

        val nextOffsetX = pivotX + rx + panDx
        val nextOffsetY = pivotY + ry + panDy

        // Keep canvas from being completely lost off-screen
        val maxSpan = maxOf(canvasWidth, canvasHeight) * newScale * 0.85f + maxOf(viewportWidth, viewportHeight) * 0.5f
        val clampedX = nextOffsetX.coerceIn(viewportWidth * 0.5f - maxSpan, viewportWidth * 0.5f + maxSpan)
        val clampedY = nextOffsetY.coerceIn(viewportHeight * 0.5f - maxSpan, viewportHeight * 0.5f + maxSpan)

        return copy(
            offsetX = clampedX,
            offsetY = clampedY,
            scale = newScale,
            rotationRad = newRot,
        )
    }

    /**
     * Converts screen pixel coordinates (top-down) to canvas pixel coordinates (top-down).
     */
    fun screenToCanvas(screenX: Float, screenY: Float): Pair<Float, Float> {
        val dx = (screenX - offsetX) / scale
        val dy = (screenY - offsetY) / scale
        val cosR = cos(-rotationRad)
        val sinR = sin(-rotationRad)
        val lx = dx * cosR - dy * sinR
        val ly = dx * sinR + dy * cosR
        val fx = if (flipHorizontal) -1f else 1f
        val fy = if (flipVertical) -1f else 1f
        val cx = lx * fx + canvasWidth * 0.5f
        val cy = ly * fy + canvasHeight * 0.5f
        return Pair(cx, cy)
    }

    /**
     * Converts canvas pixel coordinates (top-down) to screen pixel coordinates (top-down).
     */
    fun canvasToScreen(canvasX: Float, canvasY: Float): Pair<Float, Float> {
        val fx = if (flipHorizontal) -1f else 1f
        val fy = if (flipVertical) -1f else 1f
        val lx = (canvasX - canvasWidth * 0.5f) * fx
        val ly = (canvasY - canvasHeight * 0.5f) * fy
        val cosR = cos(rotationRad)
        val sinR = sin(rotationRad)
        val sx = (lx * cosR - ly * sinR) * scale + offsetX
        val sy = (lx * sinR + ly * cosR) * scale + offsetY
        return Pair(sx, sy)
    }

    /**
     * Builds a 4x4 column-major OpenGL MVP matrix mapping canvas coordinates
     * (0..canvasWidth, 0..canvasHeight top-down) directly into OpenGL NDC (-1..1, Y-up).
     */
    fun buildCanvasToNdcMatrix(): FloatArray {
        val vw = viewportWidth.coerceAtLeast(1).toFloat()
        val vh = viewportHeight.coerceAtLeast(1).toFloat()
        val halfW = canvasWidth * 0.5f
        val halfH = canvasHeight * 0.5f

        val fx = if (flipHorizontal) -1f else 1f
        val fy = if (flipVertical) -1f else 1f
        val cosR = cos(rotationRad) * scale
        val sinR = sin(rotationRad) * scale

        // Screen X = a * (cx - halfW) + b * (cy - halfH) + offsetX
        // Screen Y = c * (cx - halfW) + d * (cy - halfH) + offsetY
        val a = cosR * fx
        val b = -sinR * fy
        val c = sinR * fx
        val d = cosR * fy

        val tx = offsetX - a * halfW - b * halfH
        val ty = offsetY - c * halfW - d * halfH

        // NDC X = (2 / vw) * ScreenX - 1
        // NDC Y = 1 - (2 / vh) * ScreenY
        val sxToNdc = 2f / vw
        val syToNdc = -2f / vh

        val m00 = a * sxToNdc
        val m01 = b * sxToNdc
        val m03 = tx * sxToNdc - 1f

        val m10 = c * syToNdc
        val m11 = d * syToNdc
        val m13 = ty * syToNdc + 1f

        // OpenGL column-major 4x4
        return floatArrayOf(
            m00, m10, 0f, 0f,
            m01, m11, 0f, 0f,
            0f, 0f, 1f, 0f,
            m03, m13, 0f, 1f,
        )
    }

    companion object {
        const val MIN_SCALE = 0.08f
        const val MAX_SCALE = 32f

        private fun normalizeAngle(rad: Float): Float {
            val twoPi = (2.0 * PI).toFloat()
            var a = rad % twoPi
            if (a > PI) a -= twoPi
            if (a < -PI) a += twoPi
            return a
        }
    }
}
