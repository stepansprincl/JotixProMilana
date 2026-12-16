package com.jottix.app.domain.guides

import com.jottix.app.domain.stroke.StrokePoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geometric primitive types recognized by [QuickShapeRecognizer].
 */
enum class QuickShapeType {
    LINE,
    CIRCLE,
    ELLIPSE,
    RECTANGLE,
    TRIANGLE,
}

/**
 * Result of a successful QuickShape recognition, containing the matched [shapeType]
 * and densely resampled [snappedPoints] ready to feed into `StrokeSmoother`.
 */
data class QuickShapeResult(
    val shapeType: QuickShapeType,
    val snappedPoints: List<StrokePoint>,
)

/**
 * Pure-Kotlin shape recognizer converting a raw hand-drawn stroke (held at stroke end)
 * into a clean geometric primitive: Line, Circle, Ellipse, Rectangle, or Triangle.
 */
object QuickShapeRecognizer {

    private const val TWO_PI = (2.0 * PI).toFloat()
    private const val PI_F = PI.toFloat()
    private const val RESAMPLE_COUNT = 96
    private const val MIN_STROKE_LENGTH_PX = 20f
    private const val MIN_BBOX_DIAG_PX = 15f

    private data class Vec2(val x: Float, val y: Float)

    private data class CandidateFit(
        val type: QuickShapeType,
        val rmsPx: Float,
        val maxPx: Float,
        val buildPoints: () -> List<StrokePoint>,
    )

    /**
     * Attempts to recognize a geometric shape from [rawPoints].
     *
     * @param rawPoints Raw canvas-space [StrokePoint] samples captured during the stroke.
     * @param sampleSpacingPx Target arc-length spacing in pixels between generated snapped points.
     * @return [QuickShapeResult] if a Line, Circle, Ellipse, Rectangle, or Triangle matches within
     *   geometric tolerances, or `null` for freehand scribbles / unrecognized shapes.
     */
    fun recognize(
        rawPoints: List<StrokePoint>,
        sampleSpacingPx: Float = 3f,
    ): QuickShapeResult? {
        if (rawPoints.size < 2) return null

        val spacing = sampleSpacingPx.coerceIn(1f, 32f)
        val filtered = filterNearDuplicates(rawPoints)
        if (filtered.size < 2) return null

        val pathLength = computePathLength(filtered)
        if (pathLength < MIN_STROKE_LENGTH_PX) return null

        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var pressureSum = 0.0
        var tiltSum = 0.0
        for (p in rawPoints) {
            if (p.x < minX) minX = p.x
            if (p.x > maxX) maxX = p.x
            if (p.y < minY) minY = p.y
            if (p.y > maxY) maxY = p.y
            pressureSum += p.pressure.coerceIn(0.05f, 1f)
            tiltSum += p.tilt
        }
        val bboxDiag = hypot(maxX - minX, maxY - minY)
        if (bboxDiag < MIN_BBOX_DIAG_PX) return null

        val avgPressure = (pressureSum / rawPoints.size).toFloat().coerceIn(0.05f, 1f)
        val avgTilt = (tiltSum / rawPoints.size).toFloat()
        val baseTimestamp = rawPoints.last().timestampMs

        // 1. Check Straight LINE first (open straight stroke)
        tryFitLine(filtered, pathLength, spacing, avgPressure, avgTilt, baseTimestamp)?.let {
            return it
        }

        // Closed shapes require enough samples to form an enclosed contour
        if (filtered.size < 6) return null

        // 2. Validate closure (handling both slight under-closure and slight overshoot)
        val closedContour = extractClosedContour(filtered, pathLength, bboxDiag) ?: return null
        val closedPerimeter = computeClosedPerimeter(closedContour)
        if (closedPerimeter < 40f) return null

        // Signed area & isoperimetric quotient reject figure-8s, collapsed loops, and flat strokes
        val signedArea = computeSignedArea(closedContour)
        val absArea = abs(signedArea)
        val isoperimetric = (4f * PI_F * absArea) / (closedPerimeter * closedPerimeter)
        if (absArea < 120f || isoperimetric < 0.18f) return null

        // Resample closed contour uniformly by arc length for scale/speed-independent fitting
        val resampled = resampleClosedLoop(closedContour, RESAMPLE_COUNT)

        // Reject spirals / multi-loop scribbles via coarse total turning angle
        val coarse = resampleClosedLoop(closedContour, 24)
        val totalTurn = computeClosedTotalTurningAngle(coarse)
        if (totalTurn > 3.7f * PI_F) return null

        val charRadius = max(8f, closedPerimeter / TWO_PI)
        val rmsLimit = max(4.5f, charRadius * 0.115f)
        val maxLimit = max(11f, charRadius * 0.27f)

        val isClockwise = signedArea > 0f // in canvas top-down Y-down coords, shoelace > 0 is CW
        val startRef = Vec2(rawPoints.first().x, rawPoints.first().y)

        // 3. Evaluate all 4 closed shape candidates on the exact same resampled contour
        val circleCandidate = fitCircle(
            pts = resampled,
            charRadius = charRadius,
            rmsLimit = rmsLimit,
            maxLimit = maxLimit,
            startRef = startRef,
            isClockwise = isClockwise,
            spacing = spacing,
            avgPressure = avgPressure,
            avgTilt = avgTilt,
            baseTimestamp = baseTimestamp,
        )

        val ellipseFit = fitEllipse(
            pts = resampled,
            rmsLimit = rmsLimit,
            maxLimit = maxLimit,
            startRef = startRef,
            isClockwise = isClockwise,
            spacing = spacing,
            avgPressure = avgPressure,
            avgTilt = avgTilt,
            baseTimestamp = baseTimestamp,
        )

        val triangleCandidate = fitTriangle(
            pts = resampled,
            rmsLimit = rmsLimit,
            maxLimit = maxLimit,
            startRef = startRef,
            spacing = spacing,
            avgPressure = avgPressure,
            avgTilt = avgTilt,
            baseTimestamp = baseTimestamp,
        )

        val rectangleCandidate = fitRectangle(
            pts = resampled,
            rmsLimit = rmsLimit,
            maxLimit = maxLimit,
            startRef = startRef,
            isClockwise = isClockwise,
            spacing = spacing,
            avgPressure = avgPressure,
            avgTilt = avgTilt,
            baseTimestamp = baseTimestamp,
        )

        // Choose between Circle and Ellipse first: prefer Circle when nearly circular
        val bestConic: CandidateFit? = when {
            circleCandidate != null && ellipseFit != null -> {
                if (ellipseFit.aspectRatio >= 0.85f &&
                    circleCandidate.rmsPx <= ellipseFit.candidate.rmsPx * 1.4f + 2.5f
                ) {
                    circleCandidate
                } else {
                    ellipseFit.candidate
                }
            }
            circleCandidate != null -> circleCandidate
            ellipseFit != null -> ellipseFit.candidate
            else -> null
        }

        // Compare best conic against Triangle and Rectangle by apples-to-apples pixel RMS error
        val candidates = listOfNotNull(bestConic, triangleCandidate, rectangleCandidate)
        if (candidates.isEmpty()) return null

        val winner = candidates.minByOrNull { it.rmsPx } ?: return null
        return QuickShapeResult(
            shapeType = winner.type,
            snappedPoints = winner.buildPoints(),
        )
    }

    // -------------------------------------------------------------------------
    // Line Fitting
    // -------------------------------------------------------------------------

    private fun tryFitLine(
        pts: List<Vec2>,
        pathLength: Float,
        spacing: Float,
        avgPressure: Float,
        avgTilt: Float,
        baseTimestamp: Long,
    ): QuickShapeResult? {
        val start = pts.first()
        val end = pts.last()
        val chordLen = hypot(end.x - start.x, end.y - start.y)
        if (chordLen < MIN_STROKE_LENGTH_PX) return null

        // Ratio of chord length to actual stroke length eliminates bent paths and closed shapes
        if (chordLen / pathLength < 0.90f) return null

        val resampled = resampleOpenPolyline(pts, 48)
        var maxDev = 0f
        var sqSum = 0.0
        for (p in resampled) {
            val d = pointToSegmentDistance(p, start, end)
            if (d > maxDev) maxDev = d
            sqSum += d * d
        }
        val rmsDev = sqrt(sqSum / resampled.size).toFloat()

        val maxAllowed = max(10f, chordLen * 0.085f)
        val rmsAllowed = max(5f, chordLen * 0.045f)
        if (maxDev > maxAllowed || rmsDev > rmsAllowed) return null

        val snapped = sampleSegmentPoints(
            a = start,
            b = end,
            spacing = spacing,
            pressure = avgPressure,
            tilt = avgTilt,
            baseTimestamp = baseTimestamp,
            includeEnd = true,
        )
        return QuickShapeResult(QuickShapeType.LINE, snapped)
    }

    // -------------------------------------------------------------------------
    // Closure Detection & Mild Overshoot Trimming
    // -------------------------------------------------------------------------

    private fun extractClosedContour(
        pts: List<Vec2>,
        pathLength: Float,
        bboxDiag: Float,
    ): List<Vec2>? {
        val n = pts.size
        val cumLen = FloatArray(n)
        for (i in 1 until n) {
            cumLen[i] = cumLen[i - 1] + hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        }

        val endGap = hypot(pts.first().x - pts.last().x, pts.first().y - pts.last().y)
        val maxClosureGap = max(35f, min(bboxDiag * 0.36f, pathLength * 0.24f))

        // Check for slight overshoot where tail crosses near the beginning
        var bestI = 0
        var bestJ = n - 1
        var bestDist = endGap

        val startLimitLen = pathLength * 0.18f
        val endMinLen = pathLength * 0.82f
        val overshootDistThreshold = min(endGap * 0.6f, bboxDiag * 0.14f)

        for (i in 0 until n) {
            if (cumLen[i] > startLimitLen) break
            for (j in n - 1 downTo i + 5) {
                if (cumLen[j] < endMinLen) break
                val loopLen = cumLen[j] - cumLen[i]
                if (loopLen < pathLength * 0.72f) continue
                val d = hypot(pts[i].x - pts[j].x, pts[i].y - pts[j].y)
                if (d < bestDist && d <= overshootDistThreshold) {
                    bestDist = d
                    bestI = i
                    bestJ = j
                }
            }
        }

        if (bestDist > maxClosureGap) return null
        return pts.subList(bestI, bestJ + 1)
    }

    // -------------------------------------------------------------------------
    // Circle Fitting
    // -------------------------------------------------------------------------

    private fun fitCircle(
        pts: List<Vec2>,
        charRadius: Float,
        rmsLimit: Float,
        maxLimit: Float,
        startRef: Vec2,
        isClockwise: Boolean,
        spacing: Float,
        avgPressure: Float,
        avgTilt: Float,
        baseTimestamp: Long,
    ): CandidateFit? {
        var cx = 0f
        var cy = 0f
        for (p in pts) {
            cx += p.x
            cy += p.y
        }
        cx /= pts.size
        cy /= pts.size

        var radius = charRadius
        // Fixed-point geometric circle refinement
        repeat(8) {
            var rSum = 0.0
            var nx = 0.0
            var ny = 0.0
            for (p in pts) {
                val dx = p.x - cx
                val dy = p.y - cy
                val d = hypot(dx, dy).coerceAtLeast(1e-4f)
                rSum += d
                nx += p.x - radius * (dx / d)
                ny += p.y - radius * (dy / d)
            }
            radius = (rSum / pts.size).toFloat()
            cx = (nx / pts.size).toFloat()
            cy = (ny / pts.size).toFloat()
        }

        if (radius < 8f) return null

        // Check angular coverage across 12 buckets (require >= 10 covered)
        val buckets = BooleanArray(12)
        var sqSum = 0.0
        var maxErr = 0f
        for (p in pts) {
            val dx = p.x - cx
            val dy = p.y - cy
            val d = hypot(dx, dy)
            val err = abs(d - radius)
            sqSum += err * err
            if (err > maxErr) maxErr = err

            val angle = atan2(dy, dx)
            val norm = ((angle + PI_F) / TWO_PI * 12f).toInt().coerceIn(0, 11)
            buckets[norm] = true
        }
        if (buckets.count { it } < 10) return null

        val rms = sqrt(sqSum / pts.size).toFloat()
        if (rms > rmsLimit || maxErr > maxLimit) return null

        val finalCx = cx
        val finalCy = cy
        val finalR = radius
        return CandidateFit(
            type = QuickShapeType.CIRCLE,
            rmsPx = rms,
            maxPx = maxErr,
            buildPoints = {
                sampleCirclePoints(
                    cx = finalCx,
                    cy = finalCy,
                    radius = finalR,
                    startAngle = atan2(startRef.y - finalCy, startRef.x - finalCx),
                    clockwise = isClockwise,
                    spacing = spacing,
                    pressure = avgPressure,
                    tilt = avgTilt,
                    baseTimestamp = baseTimestamp,
                )
            },
        )
    }

    // -------------------------------------------------------------------------
    // Ellipse Fitting (PCA + Iterative Parametric Least-Squares)
    // -------------------------------------------------------------------------

    private data class EllipseFitResult(
        val candidate: CandidateFit,
        val aspectRatio: Float,
    )

    private fun fitEllipse(
        pts: List<Vec2>,
        rmsLimit: Float,
        maxLimit: Float,
        startRef: Vec2,
        isClockwise: Boolean,
        spacing: Float,
        avgPressure: Float,
        avgTilt: Float,
        baseTimestamp: Long,
    ): EllipseFitResult? {
        var cx = 0f
        var cy = 0f
        for (p in pts) {
            cx += p.x
            cy += p.y
        }
        cx /= pts.size
        cy /= pts.size

        // Covariance matrix for exact principal axes of uniformly resampled loop
        var cxx = 0.0
        var cyy = 0.0
        var cxy = 0.0
        for (p in pts) {
            val dx = (p.x - cx).toDouble()
            val dy = (p.y - cy).toDouble()
            cxx += dx * dx
            cyy += dy * dy
            cxy += dx * dy
        }
        cxx /= pts.size
        cyy /= pts.size
        cxy /= pts.size

        val theta = (0.5 * atan2(2.0 * cxy, cxx - cyy)).toFloat()
        val cosT = cos(theta)
        val sinT = sin(theta)

        // Initial semi-axis estimates from principal-frame variance
        var uSq = 0.0
        var vSq = 0.0
        for (p in pts) {
            val dx = p.x - cx
            val dy = p.y - cy
            val u = dx * cosT + dy * sinT
            val v = -dx * sinT + dy * cosT
            uSq += u * u
            vSq += v * v
        }
        var a = sqrt(2.0 * uSq / pts.size).toFloat().coerceAtLeast(4f)
        var b = sqrt(2.0 * vSq / pts.size).toFloat().coerceAtLeast(4f)

        // Iterative closed-form least-squares refinement of (a, b, cx, cy)
        repeat(8) {
            var sumUCos = 0.0
            var sumCos2 = 0.0
            var sumVSin = 0.0
            var sumSin2 = 0.0
            var duSum = 0.0
            var dvSum = 0.0

            for (p in pts) {
                val dx = p.x - cx
                val dy = p.y - cy
                val u = dx * cosT + dy * sinT
                val v = -dx * sinT + dy * cosT

                val phi = atan2(v / b, u / a)
                val cp = cos(phi)
                val sp = sin(phi)
                sumUCos += u * cp
                sumCos2 += cp * cp
                sumVSin += v * sp
                sumSin2 += sp * sp
                duSum += u - a * cp
                dvSum += v - b * sp
            }

            if (sumCos2 > 1e-4) a = (sumUCos / sumCos2).toFloat().coerceAtLeast(4f)
            if (sumSin2 > 1e-4) b = (sumVSin / sumSin2).toFloat().coerceAtLeast(4f)

            val du = (duSum / pts.size).toFloat()
            val dv = (dvSum / pts.size).toFloat()
            cx += du * cosT - dv * sinT
            cy += du * sinT + dv * cosT
        }

        val minAxis = min(a, b)
        val maxAxis = max(a, b)
        if (minAxis < 8f || maxAxis < 10f) return null

        // Exact Euclidean distance to fitted ellipse via Newton closest-point projection
        val buckets = BooleanArray(12)
        var sqSum = 0.0
        var maxErr = 0f
        for (p in pts) {
            val dx = p.x - cx
            val dy = p.y - cy
            val u = dx * cosT + dy * sinT
            val v = -dx * sinT + dy * cosT

            val err = pointToEllipseDistance(u, v, a, b)
            sqSum += err * err
            if (err > maxErr) maxErr = err

            val phi = atan2(v / b, u / a)
            val norm = ((phi + PI_F) / TWO_PI * 12f).toInt().coerceIn(0, 11)
            buckets[norm] = true
        }
        if (buckets.count { it } < 10) return null

        val rms = sqrt(sqSum / pts.size).toFloat()
        if (rms > rmsLimit || maxErr > maxLimit) return null

        val finalCx = cx
        val finalCy = cy
        val finalA = a
        val finalB = b
        return EllipseFitResult(
            candidate = CandidateFit(
                type = QuickShapeType.ELLIPSE,
                rmsPx = rms,
                maxPx = maxErr,
                buildPoints = {
                    val sdx = startRef.x - finalCx
                    val sdy = startRef.y - finalCy
                    val su = sdx * cosT + sdy * sinT
                    val sv = -sdx * sinT + sdy * cosT
                    val startPhi = atan2(sv / finalB, su / finalA)
                    sampleEllipsePoints(
                        cx = finalCx,
                        cy = finalCy,
                        rx = finalA,
                        ry = finalB,
                        angleRad = theta,
                        startPhi = startPhi,
                        clockwise = isClockwise,
                        spacing = spacing,
                        pressure = avgPressure,
                        tilt = avgTilt,
                        baseTimestamp = baseTimestamp,
                    )
                },
            ),
            aspectRatio = minAxis / maxAxis,
        )
    }

    private fun pointToEllipseDistance(u: Float, v: Float, a: Float, b: Float): Float {
        var t = atan2(v / b, u / a)
        repeat(4) {
            val ct = cos(t)
            val st = sin(t)
            val ex = a * ct
            val ey = b * st
            val g = -a * (ex - u) * st + b * (ey - v) * ct
            val gp = (a * a - b * b) * (st * st - ct * ct) + a * u * ct + b * v * st
            if (gp > 1e-4f) {
                t -= (g / gp).coerceIn(-0.5f, 0.5f)
            }
        }
        return hypot(u - a * cos(t), v - b * sin(t))
    }

    // -------------------------------------------------------------------------
    // Triangle Fitting (Cyclic Max-Area Inscribed Corner Search)
    // -------------------------------------------------------------------------

    private fun fitTriangle(
        pts: List<Vec2>,
        rmsLimit: Float,
        maxLimit: Float,
        startRef: Vec2,
        spacing: Float,
        avgPressure: Float,
        avgTilt: Float,
        baseTimestamp: Long,
    ): CandidateFit? {
        val n = pts.size
        var cx = 0f
        var cy = 0f
        for (p in pts) {
            cx += p.x
            cy += p.y
        }
        cx /= n
        cy /= n

        // Vertex 0: point farthest from centroid (guaranteed to sit at a polygon corner)
        var i0 = 0
        var maxD0 = -1f
        for (i in 0 until n) {
            val d = (pts[i].x - cx) * (pts[i].x - cx) + (pts[i].y - cy) * (pts[i].y - cy)
            if (d > maxD0) {
                maxD0 = d
                i0 = i
            }
        }

        // Vertex 1: point farthest from vertex 0
        var i1 = (i0 + n / 3) % n
        var maxD1 = -1f
        for (i in 0 until n) {
            val d = (pts[i].x - pts[i0].x) * (pts[i].x - pts[i0].x) +
                (pts[i].y - pts[i0].y) * (pts[i].y - pts[i0].y)
            if (d > maxD1) {
                maxD1 = d
                i1 = i
            }
        }

        // Vertex 2: point maximizing triangle area with (i0, i1)
        var i2 = (i1 + n / 3) % n
        var maxArea = -1f
        for (i in 0 until n) {
            val area = triangleArea2(pts[i0], pts[i1], pts[i])
            if (area > maxArea) {
                maxArea = area
                i2 = i
            }
        }

        // Sort indices in cyclic order along the loop
        val sorted = intArrayOf(i0, i1, i2)
        sorted.sort()
        i0 = sorted[0]
        i1 = sorted[1]
        i2 = sorted[2]

        // Refine each vertex along its cyclic arc to lock onto exact corners
        repeat(3) {
            i0 = findBestCornerInArc(pts, i2, i1, pts[i1], pts[i2])
            i1 = findBestCornerInArc(pts, i0, i2, pts[i0], pts[i2])
            i2 = findBestCornerInArc(pts, i1, i0, pts[i0], pts[i1])
        }

        val v0 = pts[i0]
        val v1 = pts[i1]
        val v2 = pts[i2]

        val e01 = hypot(v1.x - v0.x, v1.y - v0.y)
        val e12 = hypot(v2.x - v1.x, v2.y - v1.y)
        val e20 = hypot(v0.x - v2.x, v0.y - v2.y)
        val triPerim = e01 + e12 + e20
        val minEdge = min(e01, min(e12, e20))
        if (minEdge < max(12f, triPerim * 0.12f)) return null

        // Verify non-degenerate interior angles (15°..155°)
        val ang0 = interiorAngleRad(v2, v0, v1)
        val ang1 = interiorAngleRad(v0, v1, v2)
        val ang2 = interiorAngleRad(v1, v2, v0)
        val minAng = Math.toRadians(15.0).toFloat()
        val maxAng = Math.toRadians(155.0).toFloat()
        if (ang0 !in minAng..maxAng || ang1 !in minAng..maxAng || ang2 !in minAng..maxAng) {
            return null
        }

        // Measure distance of every stroke point to closest triangle edge + edge coverage
        val edgeCounts = IntArray(3)
        var sqSum = 0.0
        var maxErr = 0f
        for (p in pts) {
            val d0 = pointToSegmentDistance(p, v0, v1)
            val d1 = pointToSegmentDistance(p, v1, v2)
            val d2 = pointToSegmentDistance(p, v2, v0)
            val bestD: Float
            if (d0 <= d1 && d0 <= d2) {
                bestD = d0
                edgeCounts[0]++
            } else if (d1 <= d2) {
                bestD = d1
                edgeCounts[1]++
            } else {
                bestD = d2
                edgeCounts[2]++
            }
            sqSum += bestD * bestD
            if (bestD > maxErr) maxErr = bestD
        }
        if (edgeCounts[0] < 4 || edgeCounts[1] < 4 || edgeCounts[2] < 4) return null

        val rms = sqrt(sqSum / n).toFloat()
        if (rms > rmsLimit || maxErr > maxLimit) return null

        val vertices = listOf(v0, v1, v2)
        return CandidateFit(
            type = QuickShapeType.TRIANGLE,
            rmsPx = rms,
            maxPx = maxErr,
            buildPoints = {
                val ordered = rotatePolygonToClosestVertex(vertices, startRef)
                sampleClosedPolygonPoints(ordered, spacing, avgPressure, avgTilt, baseTimestamp)
            },
        )
    }

    private fun findBestCornerInArc(
        pts: List<Vec2>,
        fromExclusive: Int,
        toExclusive: Int,
        otherA: Vec2,
        otherB: Vec2,
    ): Int {
        val n = pts.size
        var idx = (fromExclusive + 1) % n
        var bestIdx = idx
        var bestArea = -1f
        while (idx != toExclusive) {
            val area = triangleArea2(otherA, otherB, pts[idx])
            if (area > bestArea) {
                bestArea = area
                bestIdx = idx
            }
            idx = (idx + 1) % n
        }
        return bestIdx
    }

    // -------------------------------------------------------------------------
    // Rectangle Fitting (Oriented Bounding Rectangle Search + Edge Refinement)
    // -------------------------------------------------------------------------

    private data class RectEval(
        val angleRad: Float,
        val leftU: Float,
        val rightU: Float,
        val topV: Float,
        val bottomV: Float,
        val rmsPx: Float,
        val maxPx: Float,
        val valid: Boolean,
    )

    private fun fitRectangle(
        pts: List<Vec2>,
        rmsLimit: Float,
        maxLimit: Float,
        startRef: Vec2,
        isClockwise: Boolean,
        spacing: Float,
        avgPressure: Float,
        avgTilt: Float,
        baseTimestamp: Long,
    ): CandidateFit? {
        // Coarse orientation search over [0, PI/2) in 3° increments
        var best: RectEval? = null
        val coarseStep = Math.toRadians(3.0).toFloat()
        var stepIdx = 0
        while (stepIdx < 30) {
            val angle = stepIdx * coarseStep
            val eval = evaluateRectangleAtAngle(pts, angle)
            if (eval.valid && (best == null || eval.rmsPx < best.rmsPx)) {
                best = eval
            }
            stepIdx++
        }
        var bestRect = best ?: return null

        // Fine orientation search around best coarse angle (±3° in 0.5° increments)
        val fineStep = Math.toRadians(0.5).toFloat()
        val centerAngle = bestRect.angleRad
        for (k in -6..6) {
            var angle = centerAngle + k * fineStep
            while (angle < 0f) angle += PI_F * 0.5f
            while (angle >= PI_F * 0.5f) angle -= PI_F * 0.5f
            val eval = evaluateRectangleAtAngle(pts, angle)
            if (eval.valid && eval.rmsPx < bestRect.rmsPx) {
                bestRect = eval
            }
        }

        // Gently snap near-axis-aligned rectangles (< 3.5° from horizontal) to 0° if error stays tight
        val bestAngle = bestRect.angleRad
        val snapThreshold = Math.toRadians(3.5).toFloat()
        if (bestAngle < snapThreshold || bestAngle > (PI_F * 0.5f - snapThreshold)) {
            val axisEval = evaluateRectangleAtAngle(pts, 0f)
            if (axisEval.valid && axisEval.rmsPx <= bestRect.rmsPx * 1.15f + 1.5f) {
                bestRect = axisEval
            }
        }

        val finalRect = bestRect
        if (finalRect.rmsPx > rmsLimit || finalRect.maxPx > maxLimit) return null

        return CandidateFit(
            type = QuickShapeType.RECTANGLE,
            rmsPx = finalRect.rmsPx,
            maxPx = finalRect.maxPx,
            buildPoints = {
                val c = cos(finalRect.angleRad)
                val s = sin(finalRect.angleRad)
                fun toWorld(u: Float, v: Float) = Vec2(u * c - v * s, u * s + v * c)
                val cwCorners = listOf(
                    toWorld(finalRect.leftU, finalRect.topV),
                    toWorld(finalRect.rightU, finalRect.topV),
                    toWorld(finalRect.rightU, finalRect.bottomV),
                    toWorld(finalRect.leftU, finalRect.bottomV),
                )
                val oriented = if (isClockwise) cwCorners else cwCorners.reversed()
                val ordered = rotatePolygonToClosestVertex(oriented, startRef)
                sampleClosedPolygonPoints(ordered, spacing, avgPressure, avgTilt, baseTimestamp)
            },
        )
    }

    private fun evaluateRectangleAtAngle(pts: List<Vec2>, angleRad: Float): RectEval {
        val c = cos(angleRad)
        val s = sin(angleRad)
        val n = pts.size
        val us = FloatArray(n)
        val vs = FloatArray(n)

        var minU = Float.POSITIVE_INFINITY
        var maxU = Float.NEGATIVE_INFINITY
        var minV = Float.POSITIVE_INFINITY
        var maxV = Float.NEGATIVE_INFINITY

        for (i in 0 until n) {
            val u = pts[i].x * c + pts[i].y * s
            val v = -pts[i].x * s + pts[i].y * c
            us[i] = u
            vs[i] = v
            if (u < minU) minU = u
            if (u > maxU) maxU = u
            if (v < minV) minV = v
            if (v > maxV) maxV = v
        }

        var leftU = minU
        var rightU = maxU
        var topV = minV
        var bottomV = maxV

        // 2 iterations of edge refinement (snap each side to the mean of points closest to it)
        repeat(2) {
            var sumL = 0.0; var cntL = 0
            var sumR = 0.0; var cntR = 0
            var sumT = 0.0; var cntT = 0
            var sumB = 0.0; var cntB = 0

            for (i in 0 until n) {
                val u = us[i]
                val v = vs[i]
                val dL = pointToAxisAlignedSegmentDist(u, v, leftU, topV, leftU, bottomV)
                val dR = pointToAxisAlignedSegmentDist(u, v, rightU, topV, rightU, bottomV)
                val dT = pointToAxisAlignedSegmentDist(u, v, leftU, topV, rightU, topV)
                val dB = pointToAxisAlignedSegmentDist(u, v, leftU, bottomV, rightU, bottomV)

                val m = min(min(dL, dR), min(dT, dB))
                when (m) {
                    dL -> { sumL += u; cntL++ }
                    dR -> { sumR += u; cntR++ }
                    dT -> { sumT += v; cntT++ }
                    else -> { sumB += v; cntB++ }
                }
            }
            if (cntL >= 3) leftU = (sumL / cntL).toFloat()
            if (cntR >= 3) rightU = (sumR / cntR).toFloat()
            if (cntT >= 3) topV = (sumT / cntT).toFloat()
            if (cntB >= 3) bottomV = (sumB / cntB).toFloat()
        }

        val w = rightU - leftU
        val h = bottomV - topV
        if (w < 10f || h < 10f) {
            return RectEval(angleRad, leftU, rightU, topV, bottomV, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, false)
        }

        var cntL = 0; var cntR = 0; var cntT = 0; var cntB = 0
        var c0Min = Float.POSITIVE_INFINITY
        var c1Min = Float.POSITIVE_INFINITY
        var c2Min = Float.POSITIVE_INFINITY
        var c3Min = Float.POSITIVE_INFINITY
        var sqSum = 0.0
        var maxErr = 0f

        for (i in 0 until n) {
            val u = us[i]
            val v = vs[i]
            val dL = pointToAxisAlignedSegmentDist(u, v, leftU, topV, leftU, bottomV)
            val dR = pointToAxisAlignedSegmentDist(u, v, rightU, topV, rightU, bottomV)
            val dT = pointToAxisAlignedSegmentDist(u, v, leftU, topV, rightU, topV)
            val dB = pointToAxisAlignedSegmentDist(u, v, leftU, bottomV, rightU, bottomV)

            val m = min(min(dL, dR), min(dT, dB))
            when (m) {
                dL -> cntL++
                dR -> cntR++
                dT -> cntT++
                else -> cntB++
            }
            sqSum += m * m
            if (m > maxErr) maxErr = m

            val dc0 = hypot(u - leftU, v - topV)
            val dc1 = hypot(u - rightU, v - topV)
            val dc2 = hypot(u - rightU, v - bottomV)
            val dc3 = hypot(u - leftU, v - bottomV)
            if (dc0 < c0Min) c0Min = dc0
            if (dc1 < c1Min) c1Min = dc1
            if (dc2 < c2Min) c2Min = dc2
            if (dc3 < c3Min) c3Min = dc3
        }

        // Every side must be represented and all 4 corners must be approached by the stroke
        val cornerLimit = max(20f, min(w, h) * 0.34f)
        val sidesCovered = cntL >= 3 && cntR >= 3 && cntT >= 3 && cntB >= 3
        val cornersCovered = c0Min <= cornerLimit && c1Min <= cornerLimit &&
            c2Min <= cornerLimit && c3Min <= cornerLimit

        val rms = sqrt(sqSum / n).toFloat()
        return RectEval(
            angleRad = angleRad,
            leftU = leftU,
            rightU = rightU,
            topV = topV,
            bottomV = bottomV,
            rmsPx = rms,
            maxPx = maxErr,
            valid = sidesCovered && cornersCovered,
        )
    }

    // -------------------------------------------------------------------------
    // Dense Evenly-Spaced Point Generation
    // -------------------------------------------------------------------------

    private fun sampleSegmentPoints(
        a: Vec2,
        b: Vec2,
        spacing: Float,
        pressure: Float,
        tilt: Float,
        baseTimestamp: Long,
        includeEnd: Boolean,
    ): List<StrokePoint> {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len = hypot(dx, dy)
        val steps = max(1, ceil(len / spacing).toInt())
        val orientation = atan2(dy, dx)
        val count = if (includeEnd) steps + 1 else steps
        val out = ArrayList<StrokePoint>(count)
        for (i in 0 until count) {
            val t = i.toFloat() / steps
            out.add(
                StrokePoint(
                    x = a.x + dx * t,
                    y = a.y + dy * t,
                    pressure = pressure,
                    tilt = tilt,
                    orientation = orientation,
                    timestampMs = baseTimestamp + i,
                )
            )
        }
        return out
    }

    private fun sampleClosedPolygonPoints(
        vertices: List<Vec2>,
        spacing: Float,
        pressure: Float,
        tilt: Float,
        baseTimestamp: Long,
    ): List<StrokePoint> {
        val out = ArrayList<StrokePoint>()
        var time = baseTimestamp
        for (i in vertices.indices) {
            val a = vertices[i]
            val b = vertices[(i + 1) % vertices.size]
            val isLastEdge = i == vertices.lastIndex
            val segPts = sampleSegmentPoints(
                a = a,
                b = b,
                spacing = spacing,
                pressure = pressure,
                tilt = tilt,
                baseTimestamp = time,
                includeEnd = isLastEdge,
            )
            out.addAll(segPts)
            time += segPts.size
        }
        return out
    }

    private fun sampleCirclePoints(
        cx: Float,
        cy: Float,
        radius: Float,
        startAngle: Float,
        clockwise: Boolean,
        spacing: Float,
        pressure: Float,
        tilt: Float,
        baseTimestamp: Long,
    ): List<StrokePoint> {
        val circumference = TWO_PI * radius
        val steps = max(24, ceil(circumference / spacing).toInt())
        val dir = if (clockwise) 1f else -1f
        val out = ArrayList<StrokePoint>(steps + 1)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val theta = startAngle + dir * TWO_PI * t
            val x = cx + radius * cos(theta)
            val y = cy + radius * sin(theta)
            val tangentAngle = theta + dir * (PI_F * 0.5f)
            out.add(
                StrokePoint(
                    x = x,
                    y = y,
                    pressure = pressure,
                    tilt = tilt,
                    orientation = tangentAngle,
                    timestampMs = baseTimestamp + i,
                )
            )
        }
        return out
    }

    private fun sampleEllipsePoints(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        angleRad: Float,
        startPhi: Float,
        clockwise: Boolean,
        spacing: Float,
        pressure: Float,
        tilt: Float,
        baseTimestamp: Long,
    ): List<StrokePoint> {
        val cosT = cos(angleRad)
        val sinT = sin(angleRad)
        val dir = if (clockwise) 1f else -1f

        // Build high-res parametric polyline first, then resample uniformly by arc length
        val denseN = 256
        val dense = ArrayList<Vec2>(denseN + 1)
        for (i in 0..denseN) {
            val phi = startPhi + dir * TWO_PI * (i.toFloat() / denseN)
            val u = rx * cos(phi)
            val v = ry * sin(phi)
            dense.add(Vec2(cx + u * cosT - v * sinT, cy + u * sinT + v * cosT))
        }

        val perimeter = computePathLength(dense)
        val steps = max(24, ceil(perimeter / spacing).toInt())
        val uniform = resampleOpenPolyline(dense, steps + 1)
        val out = ArrayList<StrokePoint>(uniform.size)
        for (i in uniform.indices) {
            val cur = uniform[i]
            val next = uniform[(i + 1).coerceAtMost(uniform.lastIndex)]
            val prev = uniform[(i - 1).coerceAtLeast(0)]
            val orientation = atan2(next.y - prev.y, next.x - prev.x)
            out.add(
                StrokePoint(
                    x = cur.x,
                    y = cur.y,
                    pressure = pressure,
                    tilt = tilt,
                    orientation = orientation,
                    timestampMs = baseTimestamp + i,
                )
            )
        }
        return out
    }

    // -------------------------------------------------------------------------
    // Geometry Utilities
    // -------------------------------------------------------------------------

    private fun filterNearDuplicates(raw: List<StrokePoint>): List<Vec2> {
        val out = ArrayList<Vec2>(raw.size)
        val first = raw.first()
        out.add(Vec2(first.x, first.y))
        var lastX = first.x
        var lastY = first.y
        for (i in 1 until raw.size) {
            val p = raw[i]
            if (hypot(p.x - lastX, p.y - lastY) >= 0.5f || i == raw.lastIndex) {
                out.add(Vec2(p.x, p.y))
                lastX = p.x
                lastY = p.y
            }
        }
        return out
    }

    private fun computePathLength(pts: List<Vec2>): Float {
        var total = 0f
        for (i in 1 until pts.size) {
            total += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        }
        return total
    }

    private fun computeClosedPerimeter(pts: List<Vec2>): Float {
        if (pts.size < 2) return 0f
        var total = computePathLength(pts)
        total += hypot(pts.first().x - pts.last().x, pts.first().y - pts.last().y)
        return total
    }

    private fun computeSignedArea(pts: List<Vec2>): Float {
        var sum = 0.0
        val n = pts.size
        for (i in 0 until n) {
            val a = pts[i]
            val b = pts[(i + 1) % n]
            sum += (a.x.toDouble() * b.y.toDouble() - b.x.toDouble() * a.y.toDouble())
        }
        return (sum * 0.5).toFloat()
    }

    private fun computeClosedTotalTurningAngle(pts: List<Vec2>): Float {
        val n = pts.size
        if (n < 3) return 0f
        var total = 0f
        for (i in 0 until n) {
            val prev = pts[(i - 1 + n) % n]
            val cur = pts[i]
            val next = pts[(i + 1) % n]
            val a1 = atan2(cur.y - prev.y, cur.x - prev.x)
            val a2 = atan2(next.y - cur.y, next.x - cur.x)
            var diff = a2 - a1
            while (diff > PI_F) diff -= TWO_PI
            while (diff < -PI_F) diff += TWO_PI
            total += abs(diff)
        }
        return total
    }

    private fun resampleOpenPolyline(pts: List<Vec2>, targetCount: Int): List<Vec2> {
        if (pts.size < 2 || targetCount < 2) return pts
        val totalLen = computePathLength(pts)
        if (totalLen < 1e-4f) return List(targetCount) { pts.first() }

        val step = totalLen / (targetCount - 1)
        val out = ArrayList<Vec2>(targetCount)
        out.add(pts.first())

        var segIdx = 0
        var segStart = pts[0]
        var segEnd = pts[1]
        var segLen = hypot(segEnd.x - segStart.x, segEnd.y - segStart.y)
        var walkedInSeg = 0f

        for (k in 1 until targetCount - 1) {
            var remaining = step
            while (remaining > 0f && segIdx < pts.size - 1) {
                val avail = segLen - walkedInSeg
                if (avail >= remaining && segLen > 1e-6f) {
                    walkedInSeg += remaining
                    val frac = walkedInSeg / segLen
                    out.add(
                        Vec2(
                            segStart.x + (segEnd.x - segStart.x) * frac,
                            segStart.y + (segEnd.y - segStart.y) * frac,
                        )
                    )
                    remaining = 0f
                } else {
                    remaining -= avail
                    segIdx++
                    if (segIdx < pts.size - 1) {
                        segStart = pts[segIdx]
                        segEnd = pts[segIdx + 1]
                        segLen = hypot(segEnd.x - segStart.x, segEnd.y - segStart.y)
                        walkedInSeg = 0f
                    }
                }
            }
            if (out.size <= k) out.add(pts.last())
        }
        out.add(pts.last())
        return out
    }

    private fun resampleClosedLoop(pts: List<Vec2>, targetCount: Int): List<Vec2> {
        val closed = ArrayList<Vec2>(pts.size + 1)
        closed.addAll(pts)
        closed.add(pts.first())
        val openSampled = resampleOpenPolyline(closed, targetCount + 1)
        return openSampled.subList(0, targetCount)
    }

    private fun pointToSegmentDistance(p: Vec2, a: Vec2, b: Vec2): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-6f) return hypot(p.x - a.x, p.y - a.y)
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    private fun pointToAxisAlignedSegmentDist(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
    ): Float {
        return if (ax == bx) {
            val cy = py.coerceIn(min(ay, by), max(ay, by))
            hypot(px - ax, py - cy)
        } else {
            val cx = px.coerceIn(min(ax, bx), max(ax, bx))
            hypot(px - cx, py - ay)
        }
    }

    private fun triangleArea2(a: Vec2, b: Vec2, c: Vec2): Float {
        return abs((b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x))
    }

    private fun interiorAngleRad(prev: Vec2, vertex: Vec2, next: Vec2): Float {
        val ax = prev.x - vertex.x
        val ay = prev.y - vertex.y
        val bx = next.x - vertex.x
        val by = next.y - vertex.y
        val denom = hypot(ax, ay) * hypot(bx, by)
        if (denom < 1e-5f) return 0f
        val cosA = ((ax * bx + ay * by) / denom).coerceIn(-1f, 1f)
        return acos(cosA)
    }

    private fun rotatePolygonToClosestVertex(vertices: List<Vec2>, ref: Vec2): List<Vec2> {
        var bestIdx = 0
        var bestDist = Float.POSITIVE_INFINITY
        for (i in vertices.indices) {
            val d = hypot(vertices[i].x - ref.x, vertices[i].y - ref.y)
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return List(vertices.size) { k -> vertices[(bestIdx + k) % vertices.size] }
    }
}
