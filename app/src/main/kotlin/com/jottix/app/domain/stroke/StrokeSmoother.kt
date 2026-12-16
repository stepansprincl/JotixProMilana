package com.jottix.app.domain.stroke

import com.jottix.app.domain.model.BrushConfig
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Converts raw input samples into smoothly interpolated, spacing-normalized [BrushStamp]s.
 *
 * Implements:
 * - StreamLine exponential low-pass stabilization
 * - Quadratic midpoint Bezier smoothing (prevents sharp polygonal kinks)
 * - Pressure & tilt dynamics for size and flow/opacity
 * - Deterministic scatter & stroke-following rotation
 */
class StrokeSmoother(
    private val brush: BrushConfig,
) {
    private var hasStarted = false
    private var smoothedX = 0f
    private var smoothedY = 0f
    private var smoothedPressure = 0.5f
    private var smoothedTilt = 0f

    // Quadratic midpoint control state
    private var lastMidX = 0f
    private var lastMidY = 0f
    private var lastMidPressure = 0.5f
    private var lastMidTilt = 0f

    private var prevCtrlX = 0f
    private var prevCtrlY = 0f
    private var prevCtrlPressure = 0.5f
    private var prevCtrlTilt = 0f

    private var residualDistance = 0f
    private var traveledDistance = 0f
    private var stampCounter = 0

    fun begin(point: StrokePoint): List<BrushStamp> {
        hasStarted = true
        smoothedX = point.x
        smoothedY = point.y
        smoothedPressure = point.pressure.coerceIn(0.02f, 1f)
        smoothedTilt = point.tilt.coerceIn(0f, (PI / 2.0).toFloat())

        lastMidX = smoothedX
        lastMidY = smoothedY
        lastMidPressure = smoothedPressure
        lastMidTilt = smoothedTilt

        prevCtrlX = smoothedX
        prevCtrlY = smoothedY
        prevCtrlPressure = smoothedPressure
        prevCtrlTilt = smoothedTilt

        residualDistance = 0f
        traveledDistance = 0f
        stampCounter = 0

        val initialAngle = if (brush.followStrokeAngle) {
            point.orientation
        } else {
            Math.toRadians(brush.angleDegrees.toDouble()).toFloat()
        }
        return listOf(
            createStamp(
                x = smoothedX,
                y = smoothedY,
                pressure = smoothedPressure,
                tilt = smoothedTilt,
                strokeAngleRad = initialAngle,
                distanceAlongStroke = 0f,
            )
        )
    }

    fun addPoint(point: StrokePoint): List<BrushStamp> {
        if (!hasStarted) return begin(point)

        val alpha = (1f - brush.streamLine.coerceIn(0f, 0.92f)).coerceIn(0.08f, 1f)
        smoothedX += (point.x - smoothedX) * alpha
        smoothedY += (point.y - smoothedY) * alpha
        smoothedPressure += (point.pressure.coerceIn(0.02f, 1f) - smoothedPressure) * max(alpha, 0.35f)
        smoothedTilt += (point.tilt.coerceIn(0f, (PI / 2.0).toFloat()) - smoothedTilt) * max(alpha, 0.35f)

        val newMidX = (prevCtrlX + smoothedX) * 0.5f
        val newMidY = (prevCtrlY + smoothedY) * 0.5f
        val newMidPressure = (prevCtrlPressure + smoothedPressure) * 0.5f
        val newMidTilt = (prevCtrlTilt + smoothedTilt) * 0.5f

        val stamps = sampleQuadraticSegment(
            p0x = lastMidX, p0y = lastMidY, p0p = lastMidPressure, p0t = lastMidTilt,
            cx = prevCtrlX, cy = prevCtrlY, cp = prevCtrlPressure, ct = prevCtrlTilt,
            p1x = newMidX, p1y = newMidY, p1p = newMidPressure, p1t = newMidTilt,
        )

        lastMidX = newMidX
        lastMidY = newMidY
        lastMidPressure = newMidPressure
        lastMidTilt = newMidTilt

        prevCtrlX = smoothedX
        prevCtrlY = smoothedY
        prevCtrlPressure = smoothedPressure
        prevCtrlTilt = smoothedTilt

        return stamps
    }

    fun end(point: StrokePoint? = null): List<BrushStamp> {
        if (!hasStarted) return emptyList()
        val stamps = mutableListOf<BrushStamp>()
        if (point != null) {
            stamps.addAll(addPoint(point))
        }
        // Flush final tail from lastMid to current smoothed endpoint
        stamps.addAll(
            sampleQuadraticSegment(
                p0x = lastMidX, p0y = lastMidY, p0p = lastMidPressure, p0t = lastMidTilt,
                cx = (lastMidX + smoothedX) * 0.5f, cy = (lastMidY + smoothedY) * 0.5f,
                cp = (lastMidPressure + smoothedPressure) * 0.5f, ct = (lastMidTilt + smoothedTilt) * 0.5f,
                p1x = smoothedX, p1y = smoothedY, p1p = smoothedPressure, p1t = smoothedTilt,
            )
        )
        if (brush.taperEnd > 0.001f && stamps.isNotEmpty()) {
            applyEndTaper(stamps)
        }
        hasStarted = false
        return stamps
    }

    private fun sampleQuadraticSegment(
        p0x: Float, p0y: Float, p0p: Float, p0t: Float,
        cx: Float, cy: Float, cp: Float, ct: Float,
        p1x: Float, p1y: Float, p1p: Float, p1t: Float,
    ): List<BrushStamp> {
        val chordApprox = hypot(cx - p0x, cy - p0y) + hypot(p1x - cx, p1y - cy)
        if (chordApprox < 0.05f) return emptyList()

        val subdivisions = max(4, (chordApprox / 2f).toInt().coerceAtMost(96))
        val out = ArrayList<BrushStamp>()

        var prevX = p0x
        var prevY = p0y
        var prevP = p0p
        var prevT = p0t

        for (i in 1..subdivisions) {
            val t = i.toFloat() / subdivisions
            val inv = 1f - t
            val w0 = inv * inv
            val w1 = 2f * inv * t
            val w2 = t * t

            val curX = w0 * p0x + w1 * cx + w2 * p1x
            val curY = w0 * p0y + w1 * cy + w2 * p1y
            val curP = w0 * p0p + w1 * cp + w2 * p1p
            val curT = w0 * p0t + w1 * ct + w2 * p1t

            val dx = curX - prevX
            val dy = curY - prevY
            val segLen = hypot(dx, dy)
            if (segLen < 1e-4f) continue

            val strokeAngle = atan2(dy, dx)
            val segStartDist = traveledDistance
            var walked = 0f

            while (true) {
                val radiusAtCurrent = computeRadiusPx(curP, curT, segStartDist + walked)
                val step = max(0.75f, radiusAtCurrent * 2f * brush.spacing.coerceIn(0.03f, 1.5f))
                val needed = step - residualDistance
                if (walked + needed <= segLen) {
                    walked += needed
                    val frac = (walked / segLen).coerceIn(0f, 1f)
                    val sx = prevX + dx * frac
                    val sy = prevY + dy * frac
                    val sp = prevP + (curP - prevP) * frac
                    val st = prevT + (curT - prevT) * frac
                    out.add(createStamp(sx, sy, sp, st, strokeAngle, segStartDist + walked))
                    residualDistance = 0f
                } else {
                    residualDistance += (segLen - walked)
                    break
                }
            }

            traveledDistance += segLen
            prevX = curX
            prevY = curY
            prevP = curP
            prevT = curT
        }

        return out
    }

    private fun computeStartTaperFactor(distanceAlongStroke: Float): Float {
        val taper = brush.taperStart.coerceIn(0f, 1f)
        if (taper <= 0.001f) return 1f
        val taperLength = max(brush.sizePx * 4.0f, 32f) * taper
        if (taperLength <= 0.01f) return 1f
        val t = (distanceAlongStroke / taperLength).coerceIn(0f, 1f)
        val smooth = t * (2f - t)
        val minScale = 1f - 0.82f * (taper * 4f).coerceIn(0f, 1f)
        return minScale + (1f - minScale) * smooth
    }

    private fun applyEndTaper(stamps: MutableList<BrushStamp>) {
        val taper = brush.taperEnd.coerceIn(0f, 1f)
        if (taper <= 0.001f || stamps.isEmpty()) return

        val minScale = 1f - 0.82f * (taper * 4f).coerceIn(0f, 1f)
        if (stamps.size == 1) {
            val only = stamps[0]
            val midFactor = (1f + minScale) * 0.5f
            stamps[0] = only.copy(
                radiusPx = (only.radiusPx * midFactor).coerceAtLeast(0.5f),
                alpha = (only.alpha * (0.6f + 0.4f * midFactor)).coerceIn(0.01f, 1f),
            )
            return
        }

        val distToTip = FloatArray(stamps.size)
        for (i in stamps.lastIndex - 1 downTo 0) {
            val a = stamps[i]
            val b = stamps[i + 1]
            distToTip[i] = distToTip[i + 1] + hypot(b.x - a.x, b.y - a.y)
        }

        val tailLen = distToTip[0]
        val useIndexFraction = tailLen <= 1f
        val targetTaperLen = max(brush.sizePx * 3.5f, 24f) * taper
        val effectiveLen = min(targetTaperLen, tailLen).coerceAtLeast(1f)

        for (i in stamps.indices) {
            val u = if (useIndexFraction) {
                (stamps.lastIndex - i).toFloat() / stamps.lastIndex.coerceAtLeast(1)
            } else {
                val d = distToTip[i]
                if (d >= effectiveLen) continue
                (d / effectiveLen).coerceIn(0f, 1f)
            }
            val smooth = u * (2f - u)
            val factor = minScale + (1f - minScale) * smooth
            val s = stamps[i]
            stamps[i] = s.copy(
                radiusPx = (s.radiusPx * factor).coerceAtLeast(0.5f),
                alpha = (s.alpha * (0.6f + 0.4f * factor)).coerceIn(0.01f, 1f),
            )
        }
    }

    private fun computeRadiusPx(
        pressure: Float,
        tilt: Float,
        distanceAlongStroke: Float = traveledDistance,
    ): Float {
        val baseRadius = (brush.sizePx * 0.5f).coerceAtLeast(0.5f)
        val curvedPressure = brush.pressureSizeCurve.evaluate(pressure)
        val pFactor = (1f - brush.pressureSizeSensitivity) + brush.pressureSizeSensitivity * curvedPressure
        // Stylus tilt (0..PI/2) widens shading brushes naturally
        val normalizedTilt = (tilt / (PI.toFloat() * 0.5f)).coerceIn(0f, 1f)
        val tiltBoost = 1f + brush.tiltSizeSensitivity * normalizedTilt * 1.8f
        val startTaper = computeStartTaperFactor(distanceAlongStroke)
        return (baseRadius * pFactor * tiltBoost * startTaper).coerceAtLeast(0.5f)
    }

    private fun createStamp(
        x: Float,
        y: Float,
        pressure: Float,
        tilt: Float,
        strokeAngleRad: Float,
        distanceAlongStroke: Float = traveledDistance,
    ): BrushStamp {
        stampCounter++
        val radius = computeRadiusPx(pressure, tilt, distanceAlongStroke)
        val curvedOpacityPressure = brush.pressureOpacityCurve.evaluate(pressure)
        val pOpacity = (1f - brush.pressureOpacitySensitivity) + brush.pressureOpacitySensitivity * curvedOpacityPressure
        val startTaper = computeStartTaperFactor(distanceAlongStroke)
        val startAlphaFactor = if (brush.taperStart > 0.001f) (0.55f + 0.45f * startTaper) else 1f
        val effectiveAlpha = (brush.flow * pOpacity * startAlphaFactor).coerceIn(0.01f, 1f)

        val baseAngle = Math.toRadians(brush.angleDegrees.toDouble()).toFloat()
        val angle = if (brush.followStrokeAngle) strokeAngleRad + baseAngle else baseAngle

        // Deterministic pseudo-random jitter from counter so strokes are reproducible & artifact-free
        val hash1 = fract(sin(stampCounter * 12.9898f) * 43758.547f)
        val hash2 = fract(sin(stampCounter * 78.233f) * 24634.635f)

        val scatterOffset = if (brush.scatter > 0.001f) {
            val jitterDist = (hash1 * 2f - 1f) * brush.scatter * radius * 2.5f
            val perpAngle = strokeAngleRad + (PI.toFloat() * 0.5f)
            Pair(cos(perpAngle) * jitterDist, sin(perpAngle) * jitterDist)
        } else {
            Pair(0f, 0f)
        }

        // Flatten aspect ratio slightly when shading with high stylus tilt
        val normalizedTilt = (tilt / (PI.toFloat() * 0.5f)).coerceIn(0f, 1f)
        val dynamicAspect = if (brush.tiltSizeSensitivity > 0.01f) {
            (brush.aspectRatio * (1f - 0.55f * brush.tiltSizeSensitivity * normalizedTilt)).coerceIn(0.18f, 1f)
        } else {
            brush.aspectRatio
        }

        return BrushStamp(
            x = x + scatterOffset.first,
            y = y + scatterOffset.second,
            radiusPx = radius,
            alpha = effectiveAlpha,
            angleRad = angle,
            aspectRatio = dynamicAspect,
            seed = hash2,
        )
    }

    private fun fract(value: Float): Float = value - kotlin.math.floor(value)
}
