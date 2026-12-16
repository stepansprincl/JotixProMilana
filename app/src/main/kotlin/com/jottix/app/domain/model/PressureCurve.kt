package com.jottix.app.domain.model

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Control point on a normalized 2D pressure transfer curve (x = input pressure, y = output value).
 */
data class CurvePoint(
    val x: Float,
    val y: Float,
)

/**
 * Smooth piecewise linear / monotone cubic Hermite (Fritsch-Carlson) pressure transfer curve.
 *
 * Maps raw input pressure `t` in `[0f, 1f]` to a remapped output in `[0f, 1f]`.
 * Default control points `[(0, 0), (1, 1)]` yield exact identity `evaluate(t) == t`.
 */
data class PressureCurve(
    val points: List<CurvePoint> = DEFAULT_POINTS,
) {
    /**
     * Evaluates the curve at normalized pressure [t] in `[0f, 1f]`.
     * Uses exact linear interpolation for 2 points and monotone cubic Hermite splines
     * for 3+ points so the curve passes through every control point without overshoot.
     */
    fun evaluate(t: Float): Float {
        val clampedT = t.coerceIn(0f, 1f)
        @Suppress("USELESS_ELVIS")
        val rawPoints = points ?: return clampedT
        if (rawPoints.isEmpty()) return clampedT
        if (rawPoints.size == 1) return rawPoints[0].y.coerceIn(0f, 1f)

        // Fast path for the default identity linear curve (zero allocations on hot stroke path)
        if (rawPoints.size == 2) {
            val p0 = rawPoints[0]
            val p1 = rawPoints[1]
            if (p0.x == 0f && p0.y == 0f && p1.x == 1f && p1.y == 1f) {
                return clampedT
            }
            val a = if (p0.x <= p1.x) p0 else p1
            val b = if (p0.x <= p1.x) p1 else p0
            val ax = a.x.coerceIn(0f, 1f)
            val ay = a.y.coerceIn(0f, 1f)
            val bx = b.x.coerceIn(0f, 1f)
            val by = b.y.coerceIn(0f, 1f)
            if (clampedT <= ax) return ay
            if (clampedT >= bx) return by
            val dx = bx - ax
            if (dx < EPSILON) return ((ay + by) * 0.5f).coerceIn(0f, 1f)
            val u = (clampedT - ax) / dx
            return (ay + (by - ay) * u).coerceIn(0f, 1f)
        }

        val sorted = prepareControlPoints(rawPoints)
        val n = sorted.size
        if (n == 1) return sorted[0].y
        if (clampedT <= sorted[0].x) return sorted[0].y
        if (clampedT >= sorted[n - 1].x) return sorted[n - 1].y

        if (n == 2) {
            val dx = sorted[1].x - sorted[0].x
            if (dx < EPSILON) return sorted[0].y
            val u = (clampedT - sorted[0].x) / dx
            return (sorted[0].y + (sorted[1].y - sorted[0].y) * u).coerceIn(0f, 1f)
        }

        // Compute segment secants
        val dx = FloatArray(n - 1)
        val delta = FloatArray(n - 1)
        for (i in 0 until n - 1) {
            dx[i] = (sorted[i + 1].x - sorted[i].x).coerceAtLeast(EPSILON)
            delta[i] = (sorted[i + 1].y - sorted[i].y) / dx[i]
        }

        // Initial Fritsch-Carlson tangents
        val m = FloatArray(n)
        m[0] = delta[0]
        m[n - 1] = delta[n - 2]
        for (i in 1 until n - 1) {
            if (delta[i - 1] * delta[i] <= 0f) {
                m[i] = 0f
            } else {
                m[i] = (delta[i - 1] + delta[i]) * 0.5f
            }
        }

        // Enforce monotonicity to prevent cubic overshoot
        for (i in 0 until n - 1) {
            if (abs(delta[i]) < EPSILON) {
                m[i] = 0f
                m[i + 1] = 0f
            } else {
                var alpha = m[i] / delta[i]
                var beta = m[i + 1] / delta[i]
                if (alpha < 0f) {
                    m[i] = 0f
                    alpha = 0f
                }
                if (beta < 0f) {
                    m[i + 1] = 0f
                    beta = 0f
                }
                val magSq = alpha * alpha + beta * beta
                if (magSq > 9f) {
                    val tau = 3f / sqrt(magSq)
                    m[i] = tau * alpha * delta[i]
                    m[i + 1] = tau * beta * delta[i]
                }
            }
        }

        // Locate containing segment
        var seg = n - 2
        for (i in 0 until n - 1) {
            if (clampedT <= sorted[i + 1].x) {
                seg = i
                break
            }
        }

        val h = dx[seg]
        val s = ((clampedT - sorted[seg].x) / h).coerceIn(0f, 1f)
        val s2 = s * s
        val s3 = s2 * s

        val h00 = 2f * s3 - 3f * s2 + 1f
        val h10 = s3 - 2f * s2 + s
        val h01 = -2f * s3 + 3f * s2
        val h11 = s3 - s2

        val y = h00 * sorted[seg].y +
            h10 * h * m[seg] +
            h01 * sorted[seg + 1].y +
            h11 * h * m[seg + 1]

        return y.coerceIn(0f, 1f)
    }

    /**
     * Returns a sanitized copy with points clamped to `[0, 1]`, sorted by `x`,
     * and guaranteed to contain valid start/end control points.
     */
    fun normalized(): PressureCurve {
        @Suppress("USELESS_ELVIS")
        val raw = points ?: return LINEAR
        if (raw.isEmpty()) return LINEAR
        val cleaned = prepareControlPoints(raw)
        if (cleaned.size < 2) return LINEAR
        return PressureCurve(cleaned)
    }

    /**
     * Returns a copy with control point at [index] moved to ([newX], [newY]).
     * Endpoints stay pinned horizontally (`x = 0` / `x = 1`); interior points stay
     * strictly ordered between neighbors.
     */
    fun withUpdatedPoint(index: Int, newX: Float, newY: Float): PressureCurve {
        val current = normalized().points.toMutableList()
        if (index !in current.indices) return PressureCurve(current)
        val clampedY = newY.coerceIn(0f, 1f)
        val clampedX = when (index) {
            0 -> 0f
            current.lastIndex -> 1f
            else -> {
                val minX = (current[index - 1].x + MIN_POINT_GAP).coerceAtMost(0.96f)
                val maxX = (current[index + 1].x - MIN_POINT_GAP).coerceAtLeast(minX)
                newX.coerceIn(minX, maxX)
            }
        }
        current[index] = CurvePoint(clampedX, clampedY)
        return PressureCurve(current)
    }

    /**
     * Adds an interior control point near ([x], [y]) if room exists and max points not exceeded.
     */
    fun withAddedPoint(x: Float, y: Float, maxPoints: Int = MAX_CONTROL_POINTS): PressureCurve {
        val current = normalized().points
        if (current.size >= maxPoints) return PressureCurve(current)
        val cx = x.coerceIn(MIN_POINT_GAP, 1f - MIN_POINT_GAP)
        val cy = y.coerceIn(0f, 1f)
        // Don't add directly on top of an existing point
        if (current.any { abs(it.x - cx) < MIN_POINT_GAP }) {
            return PressureCurve(current)
        }
        val updated = (current + CurvePoint(cx, cy)).sortedBy { it.x }
        return PressureCurve(updated)
    }

    /**
     * Removes an interior control point at [index]. Endpoints (0 and lastIndex) cannot be removed.
     */
    fun withRemovedPoint(index: Int): PressureCurve {
        val current = normalized().points
        if (index <= 0 || index >= current.lastIndex || current.size <= 2) {
            return PressureCurve(current)
        }
        val updated = current.filterIndexed { i, _ -> i != index }
        return PressureCurve(updated)
    }

    private fun prepareControlPoints(raw: List<CurvePoint>): List<CurvePoint> {
        val clamped = raw
            .map { CurvePoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
            .sortedBy { it.x }

        val deduped = ArrayList<CurvePoint>(clamped.size)
        for (pt in clamped) {
            if (deduped.isEmpty()) {
                deduped.add(pt)
            } else {
                val prev = deduped[deduped.lastIndex]
                if (abs(pt.x - prev.x) < EPSILON) {
                    // Replace duplicate X with latest clamped point
                    deduped[deduped.lastIndex] = pt
                } else {
                    deduped.add(pt)
                }
            }
        }
        return deduped
    }

    companion object {
        private const val EPSILON = 1e-5f
        private const val MIN_POINT_GAP = 0.04f
        const val MAX_CONTROL_POINTS = 6

        private val DEFAULT_POINTS = listOf(
            CurvePoint(0f, 0f),
            CurvePoint(1f, 1f),
        )

        /** 1:1 identity linear response. */
        val LINEAR = PressureCurve(DEFAULT_POINTS)

        /** Light touch ramps quickly to larger size / higher opacity. */
        val SOFT = PressureCurve(
            listOf(
                CurvePoint(0f, 0f),
                CurvePoint(0.28f, 0.58f),
                CurvePoint(0.65f, 0.88f),
                CurvePoint(1f, 1f),
            )
        )

        /** Requires firmer stylus pressure to reach peak output. */
        val FIRM = PressureCurve(
            listOf(
                CurvePoint(0f, 0f),
                CurvePoint(0.35f, 0.14f),
                CurvePoint(0.72f, 0.45f),
                CurvePoint(1f, 1f),
            )
        )

        /** Subtle light end, expressive mid-range ramp, controlled heavy plateau. */
        val S_CURVE = PressureCurve(
            listOf(
                CurvePoint(0f, 0f),
                CurvePoint(0.25f, 0.12f),
                CurvePoint(0.75f, 0.88f),
                CurvePoint(1f, 1f),
            )
        )
    }
}
