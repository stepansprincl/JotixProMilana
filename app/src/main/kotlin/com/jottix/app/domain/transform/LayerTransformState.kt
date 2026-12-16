package com.jottix.app.domain.transform

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Interactive Free Transform manipulation modes.
 */
enum class TransformMode {
    /** Uniform aspect-ratio scaling + rotation + translation. */
    UNIFORM,
    /** Independent horizontal/vertical scaling + rotation + translation. */
    FREE,
    /** Independent 4-corner perspective/bilinear quad distortion. */
    DISTORT,
}

/**
 * Immutable state for interactive Free Transform on a layer or selected region.
 *
 * Source bounds ([srcLeft], [srcTop], [srcRight], [srcBottom]) and output quad corners
 * are in top-down canvas pixel space.
 */
data class LayerTransformState(
    val isActive: Boolean = false,
    val mode: TransformMode = TransformMode.UNIFORM,
    val srcLeft: Float = 0f,
    val srcTop: Float = 0f,
    val srcRight: Float = 0f,
    val srcBottom: Float = 0f,
    val tx: Float = 0f,
    val ty: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotationRad: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    /** Four quad corners `[TL, TR, BR, BL]` in canvas px, used directly in [TransformMode.DISTORT]. */
    val distortCorners: List<Pair<Float, Float>> = emptyList(),
) {
    val srcWidth: Float get() = (srcRight - srcLeft).coerceAtLeast(0f)
    val srcHeight: Float get() = (srcBottom - srcTop).coerceAtLeast(0f)
    val pivotX: Float get() = (srcLeft + srcRight) * 0.5f
    val pivotY: Float get() = (srcTop + srcBottom) * 0.5f

    /**
     * Computes the 4 transformed quad corners in canvas pixel coordinates as an 8-float array:
     * `[tlX, tlY, trX, trY, brX, brY, blX, blY]`, ready for GPU quad rendering.
     */
    fun computeQuadCorners(): FloatArray {
        if (mode == TransformMode.DISTORT && distortCorners.size == 4) {
            return floatArrayOf(
                distortCorners[0].first, distortCorners[0].second,
                distortCorners[1].first, distortCorners[1].second,
                distortCorners[2].first, distortCorners[2].second,
                distortCorners[3].first, distortCorners[3].second,
            )
        }

        val cx = pivotX
        val cy = pivotY
        val sx = scaleX * (if (flipH) -1f else 1f)
        val sy = scaleY * (if (flipV) -1f else 1f)
        val cosR = cos(rotationRad)
        val sinR = sin(rotationRad)
        val dstCx = cx + tx
        val dstCy = cy + ty

        fun mapX(srcX: Float, srcY: Float): Float {
            val lx = (srcX - cx) * sx
            val ly = (srcY - cy) * sy
            return dstCx + (lx * cosR - ly * sinR)
        }

        fun mapY(srcX: Float, srcY: Float): Float {
            val lx = (srcX - cx) * sx
            val ly = (srcY - cy) * sy
            return dstCy + (lx * sinR + ly * cosR)
        }

        return floatArrayOf(
            // TL
            mapX(srcLeft, srcTop), mapY(srcLeft, srcTop),
            // TR
            mapX(srcRight, srcTop), mapY(srcRight, srcTop),
            // BR
            mapX(srcRight, srcBottom), mapY(srcRight, srcBottom),
            // BL
            mapX(srcLeft, srcBottom), mapY(srcLeft, srcBottom),
        )
    }

    /**
     * Convenience helper returning the 4 transformed quad corners `[TL, TR, BR, BL]` as pairs.
     */
    fun computeCornerPairs(): List<Pair<Float, Float>> {
        val q = computeQuadCorners()
        return listOf(
            Pair(q[0], q[1]),
            Pair(q[2], q[3]),
            Pair(q[4], q[5]),
            Pair(q[6], q[7]),
        )
    }

    /**
     * Switches [mode] smoothly: when entering [TransformMode.DISTORT], snapshots the current
     * affine quad into [distortCorners] so there is no visual jump.
     */
    fun withMode(newMode: TransformMode): LayerTransformState {
        if (newMode == mode) return this
        return if (newMode == TransformMode.DISTORT) {
            copy(
                mode = newMode,
                distortCorners = computeCornerPairs(),
            )
        } else {
            copy(mode = newMode)
        }
    }

    /**
     * Resets translation, scale, rotation, flip, and distort corners back to the identity source box.
     */
    fun reset(): LayerTransformState = copy(
        tx = 0f,
        ty = 0f,
        scaleX = 1f,
        scaleY = 1f,
        rotationRad = 0f,
        flipH = false,
        flipV = false,
        distortCorners = defaultCorners(),
    )

    /**
     * Toggles horizontal flip. In [TransformMode.DISTORT], mirrors the 4 corners around their X centroid.
     */
    fun applyFlipH(): LayerTransformState {
        if (mode == TransformMode.DISTORT && distortCorners.size == 4) {
            val centerX = distortCorners.sumOf { it.first.toDouble() }.toFloat() * 0.25f
            val mirrored = distortCorners.map { (x, y) -> Pair(2f * centerX - x, y) }
            return copy(
                flipH = !flipH,
                distortCorners = mirrored,
            )
        }
        return copy(flipH = !flipH)
    }

    /**
     * Toggles vertical flip. In [TransformMode.DISTORT], mirrors the 4 corners around their Y centroid.
     */
    fun applyFlipV(): LayerTransformState {
        if (mode == TransformMode.DISTORT && distortCorners.size == 4) {
            val centerY = distortCorners.sumOf { it.second.toDouble() }.toFloat() * 0.25f
            val mirrored = distortCorners.map { (x, y) -> Pair(x, 2f * centerY - y) }
            return copy(
                flipV = !flipV,
                distortCorners = mirrored,
            )
        }
        return copy(flipV = !flipV)
    }

    /**
     * Rotates 90 degrees clockwise. In [TransformMode.DISTORT], rotates the 4 corners around their centroid.
     */
    fun applyRotate90(): LayerTransformState {
        val quarterTurn = (PI * 0.5).toFloat()
        if (mode == TransformMode.DISTORT && distortCorners.size == 4) {
            val cx = distortCorners.sumOf { it.first.toDouble() }.toFloat() * 0.25f
            val cy = distortCorners.sumOf { it.second.toDouble() }.toFloat() * 0.25f
            // Clockwise 90 deg in top-down space: (dx, dy) -> (-dy, dx)
            val rotated = distortCorners.map { (x, y) ->
                val dx = x - cx
                val dy = y - cy
                Pair(cx - dy, cy + dx)
            }
            return copy(
                rotationRad = normalizeAngle(rotationRad + quarterTurn),
                distortCorners = rotated,
            )
        }
        return copy(rotationRad = normalizeAngle(rotationRad + quarterTurn))
    }

    private fun defaultCorners(): List<Pair<Float, Float>> = listOf(
        Pair(srcLeft, srcTop),
        Pair(srcRight, srcTop),
        Pair(srcRight, srcBottom),
        Pair(srcLeft, srcBottom),
    )

    companion object {
        val INACTIVE = LayerTransformState()

        fun forBounds(
            left: Float,
            top: Float,
            right: Float,
            bottom: Float,
            mode: TransformMode = TransformMode.UNIFORM,
        ): LayerTransformState = LayerTransformState(
            isActive = true,
            mode = mode,
            srcLeft = left,
            srcTop = top,
            srcRight = right,
            srcBottom = bottom,
            distortCorners = listOf(
                Pair(left, top),
                Pair(right, top),
                Pair(right, bottom),
                Pair(left, bottom),
            ),
        )

        private fun normalizeAngle(rad: Float): Float {
            val twoPi = (2.0 * PI).toFloat()
            var a = rad % twoPi
            if (a > PI) a -= twoPi
            if (a <= -PI) a += twoPi
            return a
        }
    }
}
