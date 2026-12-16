package com.jottix.app.domain.guides

import com.jottix.app.domain.stroke.BrushStamp
import com.jottix.app.domain.stroke.StrokePoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Pure-Kotlin geometry engine for live symmetry mirroring (points and GPU brush stamps)
 * and Assisted Drawing guide snapping (2D Grid, 1-point & 2-point Perspective).
 *
 * All coordinates are in canvas pixel space (x: 0..canvasW left-to-right, y: 0..canvasH top-down).
 */
object SymmetryTransform {

    private const val TWO_PI = (2.0 * PI).toFloat()
    private const val PI_F = PI.toFloat()

    /**
     * Expands a single stroke path [points] into 1..N mirrored/rotated stroke paths according to
     * [config]. The first returned path is always the original [points].
     *
     * Radial symmetry produces:
     * - `radialSegments` paths when `radialRotationalOnly == true` (pure rotational C_N)
     * - `2 * radialSegments` paths when `radialRotationalOnly == false` (dihedral kaleidoscope D_N,
     *   with primary mirror axis along the vertical spoke `x = centerX`).
     */
    fun mirrorPoints(
        points: List<StrokePoint>,
        config: DrawingGuideConfig,
        canvasW: Int,
        canvasH: Int,
    ): List<List<StrokePoint>> {
        if (points.isEmpty()) return emptyList()
        if (!config.isSymmetryMode || canvasW <= 0 || canvasH <= 0) return listOf(points)

        val cx = config.centerXNorm.coerceIn(0f, 1f) * canvasW
        val cy = config.centerYNorm.coerceIn(0f, 1f) * canvasH

        return when (config.mode) {
            GuideMode.SYMMETRY_VERTICAL -> listOf(
                points,
                points.map { p ->
                    p.copy(
                        x = 2f * cx - p.x,
                        orientation = wrapAngle(PI_F - p.orientation),
                    )
                },
            )

            GuideMode.SYMMETRY_HORIZONTAL -> listOf(
                points,
                points.map { p ->
                    p.copy(
                        y = 2f * cy - p.y,
                        orientation = wrapAngle(-p.orientation),
                    )
                },
            )

            GuideMode.SYMMETRY_QUADRANT -> listOf(
                points,
                points.map { p ->
                    p.copy(
                        x = 2f * cx - p.x,
                        orientation = wrapAngle(PI_F - p.orientation),
                    )
                },
                points.map { p ->
                    p.copy(
                        y = 2f * cy - p.y,
                        orientation = wrapAngle(-p.orientation),
                    )
                },
                points.map { p ->
                    p.copy(
                        x = 2f * cx - p.x,
                        y = 2f * cy - p.y,
                        orientation = wrapAngle(p.orientation + PI_F),
                    )
                },
            )

            GuideMode.SYMMETRY_RADIAL -> {
                val n = config.radialSegments.coerceIn(
                    DrawingGuideConfig.MIN_RADIAL_SEGMENTS,
                    DrawingGuideConfig.MAX_RADIAL_SEGMENTS,
                )
                val step = TWO_PI / n
                val totalPaths = if (config.radialRotationalOnly) n else n * 2
                val out = ArrayList<List<StrokePoint>>(totalPaths)

                // Pure rotational copies (k = 0 is exact original)
                out.add(points)
                for (k in 1 until n) {
                    val theta = k * step
                    val c = cos(theta)
                    val s = sin(theta)
                    out.add(
                        points.map { p ->
                            val dx = p.x - cx
                            val dy = p.y - cy
                            p.copy(
                                x = cx + dx * c - dy * s,
                                y = cy + dx * s + dy * c,
                                orientation = wrapAngle(p.orientation + theta),
                            )
                        }
                    )
                }

                // Dihedral reflected + rotated copies across vertical spoke x = cx
                if (!config.radialRotationalOnly) {
                    for (k in 0 until n) {
                        val theta = k * step
                        val c = cos(theta)
                        val s = sin(theta)
                        out.add(
                            points.map { p ->
                                val rx = -(p.x - cx)
                                val ry = p.y - cy
                                p.copy(
                                    x = cx + rx * c - ry * s,
                                    y = cy + rx * s + ry * c,
                                    orientation = wrapAngle(PI_F - p.orientation + theta),
                                )
                            }
                        )
                    }
                }
                out
            }

            else -> listOf(points)
        }
    }

    /**
     * Expands a batch of GPU [BrushStamp]s into mirrored/rotated copies according to [config].
     * Precomputes trigonometric tables once per batch for low-allocation GL-thread execution.
     */
    fun mirrorStamps(
        stamps: List<BrushStamp>,
        config: DrawingGuideConfig,
        canvasW: Int,
        canvasH: Int,
    ): List<BrushStamp> {
        if (stamps.isEmpty() || !config.isSymmetryMode || canvasW <= 0 || canvasH <= 0) {
            return stamps
        }

        val cx = config.centerXNorm.coerceIn(0f, 1f) * canvasW
        val cy = config.centerYNorm.coerceIn(0f, 1f) * canvasH

        return when (config.mode) {
            GuideMode.SYMMETRY_VERTICAL -> {
                val out = ArrayList<BrushStamp>(stamps.size * 2)
                for (st in stamps) {
                    out.add(st)
                    out.add(
                        st.copy(
                            x = 2f * cx - st.x,
                            angleRad = wrapAngle(PI_F - st.angleRad),
                        )
                    )
                }
                out
            }

            GuideMode.SYMMETRY_HORIZONTAL -> {
                val out = ArrayList<BrushStamp>(stamps.size * 2)
                for (st in stamps) {
                    out.add(st)
                    out.add(
                        st.copy(
                            y = 2f * cy - st.y,
                            angleRad = wrapAngle(-st.angleRad),
                        )
                    )
                }
                out
            }

            GuideMode.SYMMETRY_QUADRANT -> {
                val out = ArrayList<BrushStamp>(stamps.size * 4)
                for (st in stamps) {
                    val mx = 2f * cx - st.x
                    val my = 2f * cy - st.y
                    out.add(st)
                    out.add(st.copy(x = mx, angleRad = wrapAngle(PI_F - st.angleRad)))
                    out.add(st.copy(y = my, angleRad = wrapAngle(-st.angleRad)))
                    out.add(st.copy(x = mx, y = my, angleRad = wrapAngle(st.angleRad + PI_F)))
                }
                out
            }

            GuideMode.SYMMETRY_RADIAL -> {
                val n = config.radialSegments.coerceIn(
                    DrawingGuideConfig.MIN_RADIAL_SEGMENTS,
                    DrawingGuideConfig.MAX_RADIAL_SEGMENTS,
                )
                val step = TWO_PI / n
                val cosTable = FloatArray(n) { k -> cos(k * step) }
                val sinTable = FloatArray(n) { k -> sin(k * step) }
                val angleTable = FloatArray(n) { k -> k * step }

                val copiesPerStamp = if (config.radialRotationalOnly) n else n * 2
                val out = ArrayList<BrushStamp>(stamps.size * copiesPerStamp)

                for (st in stamps) {
                    val dx = st.x - cx
                    val dy = st.y - cy

                    // Original (k = 0)
                    out.add(st)
                    // Pure rotations (k = 1..n-1)
                    for (k in 1 until n) {
                        val c = cosTable[k]
                        val s = sinTable[k]
                        out.add(
                            st.copy(
                                x = cx + dx * c - dy * s,
                                y = cy + dx * s + dy * c,
                                angleRad = wrapAngle(st.angleRad + angleTable[k]),
                            )
                        )
                    }
                    // Reflected + rotated copies (k = 0..n-1) when kaleidoscope mirroring is enabled
                    if (!config.radialRotationalOnly) {
                        val rx = -dx
                        val ry = dy
                        val reflectedBaseAngle = PI_F - st.angleRad
                        for (k in 0 until n) {
                            val c = cosTable[k]
                            val s = sinTable[k]
                            out.add(
                                st.copy(
                                    x = cx + rx * c - ry * s,
                                    y = cy + rx * s + ry * c,
                                    angleRad = wrapAngle(reflectedBaseAngle + angleTable[k]),
                                )
                            )
                        }
                    }
                }
                out
            }

            else -> stamps
        }
    }

    /**
     * Snaps [point] onto the closest guide axis passing through [anchorPoint] when
     * [DrawingGuideConfig.assistedDrawing] is enabled.
     *
     * - [GuideMode.GRID_2D]: locks stroke direction to horizontal or vertical through [anchorPoint].
     * - [GuideMode.PERSPECTIVE_1PT]: locks stroke direction to horizontal, vertical, or the ray
     *   through [anchorPoint] and `vanishingPoint1Norm`.
     * - [GuideMode.PERSPECTIVE_2PT]: locks stroke direction to vertical (perpendicular to the
     *   horizon line through VP1 and VP2), the ray toward VP1, or the ray toward VP2.
     *
     * Returns [point] unchanged if assisted drawing is disabled, the mode is not assistable,
     * or [anchorPoint] is null (initial touch-down establishes the anchor).
     */
    fun snapPointToGuide(
        point: StrokePoint,
        anchorPoint: StrokePoint?,
        config: DrawingGuideConfig,
        canvasW: Int,
        canvasH: Int,
    ): StrokePoint {
        if (!config.assistedDrawing || anchorPoint == null || canvasW <= 0 || canvasH <= 0) {
            return point
        }

        val vx = point.x - anchorPoint.x
        val vy = point.y - anchorPoint.y
        if (vx * vx + vy * vy < 1e-6f) {
            return point
        }

        return when (config.mode) {
            GuideMode.GRID_2D -> {
                if (abs(vx) >= abs(vy)) {
                    point.copy(y = anchorPoint.y)
                } else {
                    point.copy(x = anchorPoint.x)
                }
            }

            GuideMode.PERSPECTIVE_1PT -> {
                val vp1X = config.vanishingPoint1Norm.toCanvasX(canvasW)
                val vp1Y = config.vanishingPoint1Norm.toCanvasY(canvasH)

                var bestDist = Float.POSITIVE_INFINITY
                var bestX = point.x
                var bestY = point.y

                // Candidate 1: horizontal (1, 0)
                val horizDist = abs(vy)
                if (horizDist < bestDist) {
                    bestDist = horizDist
                    bestX = point.x
                    bestY = anchorPoint.y
                }

                // Candidate 2: vertical (0, 1)
                val vertDist = abs(vx)
                if (vertDist < bestDist) {
                    bestDist = vertDist
                    bestX = anchorPoint.x
                    bestY = point.y
                }

                // Candidate 3: perspective ray through anchorPoint and VP1
                val rx = anchorPoint.x - vp1X
                val ry = anchorPoint.y - vp1Y
                val rLen = hypot(rx, ry)
                if (rLen >= 1f) {
                    val ux = rx / rLen
                    val uy = ry / rLen
                    val perpDist = abs(vx * (-uy) + vy * ux)
                    if (perpDist < bestDist) {
                        val proj = vx * ux + vy * uy
                        bestX = anchorPoint.x + proj * ux
                        bestY = anchorPoint.y + proj * uy
                    }
                } else {
                    // Anchor lies right on VP1: any ray from VP1 is valid, so point is already on a ray
                    return point
                }

                point.copy(x = bestX, y = bestY)
            }

            GuideMode.PERSPECTIVE_2PT -> {
                val vp1X = config.vanishingPoint1Norm.toCanvasX(canvasW)
                val vp1Y = config.vanishingPoint1Norm.toCanvasY(canvasH)
                val vp2X = config.vanishingPoint2Norm.toCanvasX(canvasW)
                val vp2Y = config.vanishingPoint2Norm.toCanvasY(canvasH)

                // Axis 1: perpendicular to horizon line VP1->VP2 (standard vertical when VP1.y == VP2.y)
                val hx = vp2X - vp1X
                val hy = vp2Y - vp1Y
                val hLen = hypot(hx, hy)
                val vertUx: Float
                val vertUy: Float
                if (hLen >= 1f) {
                    vertUx = -hy / hLen
                    vertUy = hx / hLen
                } else {
                    vertUx = 0f
                    vertUy = 1f
                }

                var bestDist = abs(vx * (-vertUy) + vy * vertUx)
                val vertProj = vx * vertUx + vy * vertUy
                var bestX = anchorPoint.x + vertProj * vertUx
                var bestY = anchorPoint.y + vertProj * vertUy

                // Axis 2: ray through anchorPoint and VP1
                val r1x = anchorPoint.x - vp1X
                val r1y = anchorPoint.y - vp1Y
                val r1Len = hypot(r1x, r1y)
                if (r1Len >= 1f) {
                    val ux = r1x / r1Len
                    val uy = r1y / r1Len
                    val perpDist = abs(vx * (-uy) + vy * ux)
                    if (perpDist < bestDist) {
                        bestDist = perpDist
                        val proj = vx * ux + vy * uy
                        bestX = anchorPoint.x + proj * ux
                        bestY = anchorPoint.y + proj * uy
                    }
                } else {
                    return point
                }

                // Axis 3: ray through anchorPoint and VP2
                val r2x = anchorPoint.x - vp2X
                val r2y = anchorPoint.y - vp2Y
                val r2Len = hypot(r2x, r2y)
                if (r2Len >= 1f) {
                    val ux = r2x / r2Len
                    val uy = r2y / r2Len
                    val perpDist = abs(vx * (-uy) + vy * ux)
                    if (perpDist < bestDist) {
                        val proj = vx * ux + vy * uy
                        bestX = anchorPoint.x + proj * ux
                        bestY = anchorPoint.y + proj * uy
                    }
                } else {
                    return point
                }

                point.copy(x = bestX, y = bestY)
            }

            else -> point
        }
    }

    private fun wrapAngle(rad: Float): Float {
        var a = rad % TWO_PI
        if (a > PI_F) a -= TWO_PI
        if (a <= -PI_F) a += TWO_PI
        return a
    }
}
