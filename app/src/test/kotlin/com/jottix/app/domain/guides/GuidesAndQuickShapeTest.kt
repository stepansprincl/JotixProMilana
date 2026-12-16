package com.jottix.app.domain.guides

import com.jottix.app.domain.stroke.BrushStamp
import com.jottix.app.domain.stroke.StrokePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class GuidesAndQuickShapeTest {

    // -------------------------------------------------------------------------
    // DrawingGuideConfig tests
    // -------------------------------------------------------------------------

    @Test
    fun guideConfigClampsNumericFieldsToSafeRanges() {
        val raw = DrawingGuideConfig(
            mode = GuideMode.SYMMETRY_RADIAL,
            gridSpacingPx = 1f,
            centerXNorm = 1.5f,
            centerYNorm = -0.2f,
            radialSegments = 42,
            vanishingPoint1Norm = NormalizedPoint(-5f, 10f),
            opacity = 0f,
        )
        val c = raw.clamped()
        assertEquals(DrawingGuideConfig.MIN_GRID_SPACING_PX, c.gridSpacingPx, 0.001f)
        assertEquals(1f, c.centerXNorm, 0.001f)
        assertEquals(0f, c.centerYNorm, 0.001f)
        assertEquals(DrawingGuideConfig.MAX_RADIAL_SEGMENTS, c.radialSegments)
        assertEquals(DrawingGuideConfig.MIN_VP_NORM, c.vanishingPoint1Norm.x, 0.001f)
        assertEquals(DrawingGuideConfig.MAX_VP_NORM, c.vanishingPoint1Norm.y, 0.001f)
        assertEquals(DrawingGuideConfig.MIN_OPACITY, c.opacity, 0.001f)
        assertTrue(c.isSymmetryMode)
        assertFalse(c.isPerspectiveMode)
    }

    @Test
    fun guideConfigWithModeSetsSensiblePerspectiveVanishingPoints() {
        val base = DrawingGuideConfig()
        val twoPt = base.withMode(GuideMode.PERSPECTIVE_2PT)
        assertEquals(GuideMode.PERSPECTIVE_2PT, twoPt.mode)
        assertTrue(twoPt.isPerspectiveMode)
        assertTrue(twoPt.isAssistableMode)
        assertTrue(twoPt.vanishingPoint1Norm.x < 0.3f)
        assertTrue(twoPt.vanishingPoint2Norm.x > 0.7f)

        val onePt = twoPt.withMode(GuideMode.PERSPECTIVE_1PT)
        assertEquals(GuideMode.PERSPECTIVE_1PT, onePt.mode)
        assertEquals(0.5f, onePt.vanishingPoint1Norm.x, 0.001f)
    }

    // -------------------------------------------------------------------------
    // SymmetryTransform tests
    // -------------------------------------------------------------------------

    @Test
    fun symmetryNoneReturnsOriginalPathAndStampsUnchanged() {
        val pts = listOf(StrokePoint(100f, 200f, pressure = 0.7f))
        val stamps = listOf(BrushStamp(100f, 200f, 12f, 0.8f, 0.4f, 0.5f, 0.1f))
        val cfg = DrawingGuideConfig(mode = GuideMode.NONE)

        val outPts = SymmetryTransform.mirrorPoints(pts, cfg, 1000, 1000)
        val outStamps = SymmetryTransform.mirrorStamps(stamps, cfg, 1000, 1000)

        assertEquals(1, outPts.size)
        assertEquals(pts, outPts[0])
        assertEquals(stamps, outStamps)
    }

    @Test
    fun symmetryVerticalAndHorizontalMirrorCoordinatesAndStampAngles() {
        val pt = StrokePoint(200f, 300f, pressure = 0.6f, orientation = 0.5f)
        val stamp = BrushStamp(200f, 300f, 10f, 0.9f, angleRad = 0.5f, aspectRatio = 0.3f, seed = 0.2f)

        // Vertical axis at x = 0.4 * 1000 = 400 -> mirrored x = 2*400 - 200 = 600
        val vCfg = DrawingGuideConfig(mode = GuideMode.SYMMETRY_VERTICAL, centerXNorm = 0.4f)
        val vPaths = SymmetryTransform.mirrorPoints(listOf(pt), vCfg, 1000, 800)
        assertEquals(2, vPaths.size)
        assertEquals(600f, vPaths[1][0].x, 0.01f)
        assertEquals(300f, vPaths[1][0].y, 0.01f)

        val vStamps = SymmetryTransform.mirrorStamps(listOf(stamp), vCfg, 1000, 800)
        assertEquals(2, vStamps.size)
        assertEquals(600f, vStamps[1].x, 0.01f)
        assertEquals(300f, vStamps[1].y, 0.01f)
        assertEquals((PI - 0.5).toFloat(), vStamps[1].angleRad, 0.001f)

        // Horizontal axis at y = 0.5 * 800 = 400 -> mirrored y = 2*400 - 300 = 500
        val hCfg = DrawingGuideConfig(mode = GuideMode.SYMMETRY_HORIZONTAL, centerYNorm = 0.5f)
        val hStamps = SymmetryTransform.mirrorStamps(listOf(stamp), hCfg, 1000, 800)
        assertEquals(2, hStamps.size)
        assertEquals(200f, hStamps[1].x, 0.01f)
        assertEquals(500f, hStamps[1].y, 0.01f)
        assertEquals(-0.5f, hStamps[1].angleRad, 0.001f)
    }

    @Test
    fun symmetryQuadrantProducesAllFourQuadrants() {
        val pt = StrokePoint(250f, 150f)
        val cfg = DrawingGuideConfig(mode = GuideMode.SYMMETRY_QUADRANT, centerXNorm = 0.5f, centerYNorm = 0.5f)
        val paths = SymmetryTransform.mirrorPoints(listOf(pt), cfg, 1000, 800)
        assertEquals(4, paths.size)

        val coords = paths.map { it[0].x to it[0].y }.toSet()
        assertTrue(coords.any { abs(it.first - 250f) < 0.01f && abs(it.second - 150f) < 0.01f })
        assertTrue(coords.any { abs(it.first - 750f) < 0.01f && abs(it.second - 150f) < 0.01f })
        assertTrue(coords.any { abs(it.first - 250f) < 0.01f && abs(it.second - 650f) < 0.01f })
        assertTrue(coords.any { abs(it.first - 750f) < 0.01f && abs(it.second - 650f) < 0.01f })

        val stamps = SymmetryTransform.mirrorStamps(
            listOf(BrushStamp(250f, 150f, 8f, 1f, 0.25f, 1f, 0f)),
            cfg,
            1000,
            800,
        )
        assertEquals(4, stamps.size)
    }

    @Test
    fun symmetryRadialSupportsRotationalAndDihedralModes() {
        val cx = 500f
        val cy = 500f
        val pt = StrokePoint(600f, 520f) // offset (100, 20) from center
        val dist = hypot(100f, 20f)

        // Pure rotational with 6 segments -> 6 paths
        val rotCfg = DrawingGuideConfig(
            mode = GuideMode.SYMMETRY_RADIAL,
            radialSegments = 6,
            radialRotationalOnly = true,
        )
        val rotPaths = SymmetryTransform.mirrorPoints(listOf(pt), rotCfg, 1000, 1000)
        assertEquals(6, rotPaths.size)
        for (path in rotPaths) {
            val d = hypot(path[0].x - cx, path[0].y - cy)
            assertEquals(dist, d, 0.05f)
        }

        // Dihedral kaleidoscope with 5 segments -> 10 paths & 10 stamps
        val kalCfg = DrawingGuideConfig(
            mode = GuideMode.SYMMETRY_RADIAL,
            radialSegments = 5,
            radialRotationalOnly = false,
        )
        val kalPaths = SymmetryTransform.mirrorPoints(listOf(pt), kalCfg, 1000, 1000)
        assertEquals(10, kalPaths.size)
        for (path in kalPaths) {
            val d = hypot(path[0].x - cx, path[0].y - cy)
            assertEquals(dist, d, 0.05f)
        }

        val kalStamps = SymmetryTransform.mirrorStamps(
            listOf(BrushStamp(600f, 520f, 10f, 0.8f, 0.3f, 0.5f, 0.4f)),
            kalCfg,
            1000,
            1000,
        )
        assertEquals(10, kalStamps.size)
    }

    @Test
    fun snapPointToGuideGridLocksHorizontalAndVerticalAxes() {
        val anchor = StrokePoint(200f, 300f, pressure = 0.5f)
        val cfg = DrawingGuideConfig(mode = GuideMode.GRID_2D, assistedDrawing = true)

        // Horizontal drag
        val hSnapped = SymmetryTransform.snapPointToGuide(
            point = StrokePoint(360f, 315f, pressure = 0.8f),
            anchorPoint = anchor,
            config = cfg,
            canvasW = 1000,
            canvasH = 1000,
        )
        assertEquals(360f, hSnapped.x, 0.01f)
        assertEquals(300f, hSnapped.y, 0.01f)
        assertEquals(0.8f, hSnapped.pressure, 0.001f)

        // Vertical drag
        val vSnapped = SymmetryTransform.snapPointToGuide(
            point = StrokePoint(212f, 480f, pressure = 0.7f),
            anchorPoint = anchor,
            config = cfg,
            canvasW = 1000,
            canvasH = 1000,
        )
        assertEquals(200f, vSnapped.x, 0.01f)
        assertEquals(480f, vSnapped.y, 0.01f)

        // Disabled assisted drawing leaves point untouched
        val raw = StrokePoint(360f, 315f)
        val unchanged = SymmetryTransform.snapPointToGuide(
            raw, anchor, cfg.copy(assistedDrawing = false), 1000, 1000,
        )
        assertEquals(raw, unchanged)
    }

    @Test
    fun snapPointToGuidePerspective1PtAnd2PtSnapAlongVanishingRays() {
        // 1-point perspective with VP1 at (500, 500), anchor at (200, 200) -> 45° diagonal ray!
        val cfg1 = DrawingGuideConfig(
            mode = GuideMode.PERSPECTIVE_1PT,
            vanishingPoint1Norm = NormalizedPoint(0.5f, 0.5f),
            assistedDrawing = true,
        )
        val anchor1 = StrokePoint(200f, 200f)
        val nearRay = StrokePoint(306f, 294f) // nearly along diagonal toward (500, 500)
        val snapped1 = SymmetryTransform.snapPointToGuide(nearRay, anchor1, cfg1, 1000, 1000)
        // On diagonal y == x, midpoint projection of (306, 294) is (300, 300)
        assertEquals(300f, snapped1.x, 0.1f)
        assertEquals(300f, snapped1.y, 0.1f)

        // 2-point perspective with VP1=(0, 500), VP2=(1000, 500), anchor=(500, 0)
        // Ray toward VP2 goes along vector (500, 500) -> unit (1/sqrt2, 1/sqrt2)
        val cfg2 = DrawingGuideConfig(
            mode = GuideMode.PERSPECTIVE_2PT,
            vanishingPoint1Norm = NormalizedPoint(0.0f, 0.5f),
            vanishingPoint2Norm = NormalizedPoint(1.0f, 0.5f),
            assistedDrawing = true,
        )
        val anchor2 = StrokePoint(500f, 0f)
        val towardVp2 = StrokePoint(610f, 90f) // close to ray (500,0)->(1000,500)
        val snappedVp2 = SymmetryTransform.snapPointToGuide(towardVp2, anchor2, cfg2, 1000, 1000)
        // On line y = x - 500, projection of (610, 90) is (600, 100)
        assertEquals(600f, snappedVp2.x, 0.1f)
        assertEquals(100f, snappedVp2.y, 0.1f)

        // Vertical drag in 2-point perspective locks perpendicular to horizontal horizon
        val verticalDrag = StrokePoint(508f, 220f)
        val snappedVert = SymmetryTransform.snapPointToGuide(verticalDrag, anchor2, cfg2, 1000, 1000)
        assertEquals(500f, snappedVert.x, 0.1f)
        assertEquals(220f, snappedVert.y, 0.1f)
    }

    // -------------------------------------------------------------------------
    // QuickShapeRecognizer tests
    // -------------------------------------------------------------------------

    @Test
    fun quickShapeRecognizesHandDrawnLineAndPreservesPressure() {
        val pts = (0..40).map { i ->
            val t = i / 40f
            val x = 100f + t * 300f
            val y = 150f + t * 120f + sin(i * 0.4f) * 3.5f // mild hand wobble
            StrokePoint(x, y, pressure = 0.4f + 0.4f * t, timestampMs = i.toLong() * 8L)
        }
        val result = QuickShapeRecognizer.recognize(pts, sampleSpacingPx = 4f)
        assertNotNull("Expected LINE to be recognized", result)
        assertEquals(QuickShapeType.LINE, result!!.shapeType)
        assertTrue(result.snappedPoints.size >= 50)
        assertEquals(pts.first().x, result.snappedPoints.first().x, 0.01f)
        assertEquals(pts.first().y, result.snappedPoints.first().y, 0.01f)
        assertEquals(pts.last().x, result.snappedPoints.last().x, 0.01f)
        assertEquals(pts.last().y, result.snappedPoints.last().y, 0.01f)
        // Average pressure of 0.4..0.8 linear ramp is 0.6
        assertEquals(0.6f, result.snappedPoints[result.snappedPoints.size / 2].pressure, 0.03f)
    }

    @Test
    fun quickShapeRecognizesCircleWithWobbleAndSlightOvershoot() {
        val cx = 400f
        val cy = 350f
        val r = 120f
        // Draw 385 degrees (25° overshoot) with realistic ±4px wobble
        val count = 80
        val pts = (0..count).map { i ->
            val theta = (i.toFloat() / count) * (2.0 * PI * (385.0 / 360.0)).toFloat()
            val wobble = sin(theta * 5f) * 4f
            StrokePoint(
                x = cx + (r + wobble) * cos(theta),
                y = cy + (r + wobble) * sin(theta),
                pressure = 0.75f,
            )
        }
        val result = QuickShapeRecognizer.recognize(pts)
        assertNotNull("Expected CIRCLE to be recognized", result)
        assertEquals(QuickShapeType.CIRCLE, result!!.shapeType)
        assertTrue(result.snappedPoints.size > 100)
        // Snapped points should be closed and maintain radius ~120 around (400, 350)
        val first = result.snappedPoints.first()
        val last = result.snappedPoints.last()
        assertEquals(0f, hypot(first.x - last.x, first.y - last.y), 1f)
        for (p in result.snappedPoints) {
            assertEquals(r, hypot(p.x - cx, p.y - cy), 8f)
        }
    }

    @Test
    fun quickShapeRecognizesRotatedEllipse() {
        val cx = 500f
        val cy = 400f
        val rx = 180f
        val ry = 75f
        val rot = Math.toRadians(35.0).toFloat()
        val c = cos(rot)
        val s = sin(rot)

        val count = 72
        val pts = (0..count).map { i ->
            val phi = (i.toFloat() / count) * (2.0 * PI).toFloat()
            val u = rx * cos(phi)
            val v = ry * sin(phi)
            StrokePoint(
                x = cx + u * c - v * s + sin(phi * 3f) * 2.5f,
                y = cy + u * s + v * c + cos(phi * 4f) * 2.5f,
                pressure = 0.65f,
            )
        }
        val result = QuickShapeRecognizer.recognize(pts)
        assertNotNull("Expected ELLIPSE to be recognized", result)
        assertEquals(QuickShapeType.ELLIPSE, result!!.shapeType)
        assertTrue(result.snappedPoints.size > 100)
    }

    @Test
    fun quickShapeRecognizesRectangleStartingMidEdgeAndRotatedRectangle() {
        // 1. Axis-aligned rectangle drawn starting in the middle of the top edge
        val axisCorners = listOf(
            300f to 100f, // mid-top start!
            500f to 100f,
            500f to 340f,
            100f to 340f,
            100f to 100f,
            296f to 102f, // slightly imperfect closure
        )
        val axisPts = samplePolylineWithWobble(axisCorners, samplesPerEdge = 18, wobblePx = 2.5f)
        val axisRes = QuickShapeRecognizer.recognize(axisPts)
        assertNotNull("Expected axis-aligned RECTANGLE", axisRes)
        assertEquals(QuickShapeType.RECTANGLE, axisRes!!.shapeType)

        // 2. 30-degree rotated rectangle
        val rot = Math.toRadians(30.0).toFloat()
        val c = cos(rot)
        val s = sin(rot)
        fun rotPt(u: Float, v: Float) = (400f + u * c - v * s) to (400f + u * s + v * c)
        val rotCorners = listOf(
            rotPt(-140f, -80f),
            rotPt(140f, -80f),
            rotPt(140f, 80f),
            rotPt(-140f, 80f),
            rotPt(-140f, -80f),
        )
        val rotPts = samplePolylineWithWobble(rotCorners, samplesPerEdge = 16, wobblePx = 2f)
        val rotRes = QuickShapeRecognizer.recognize(rotPts)
        assertNotNull("Expected rotated RECTANGLE", rotRes)
        assertEquals(QuickShapeType.RECTANGLE, rotRes!!.shapeType)
    }

    @Test
    fun quickShapeRecognizesTriangleStartingMidEdge() {
        val triCorners = listOf(
            300f to 250f, // mid-edge start between (200,400) and (400,100)
            400f to 100f,
            600f to 420f,
            200f to 400f,
            298f to 253f,
        )
        val pts = samplePolylineWithWobble(triCorners, samplesPerEdge = 20, wobblePx = 2.5f)
        val result = QuickShapeRecognizer.recognize(pts)
        assertNotNull("Expected TRIANGLE to be recognized", result)
        assertEquals(QuickShapeType.TRIANGLE, result!!.shapeType)
        assertTrue(result.snappedPoints.size > 100)
    }

    @Test
    fun quickShapeRejectsScribblesOpenArcsFigureEightsAndStars() {
        // 1. Open semicircle (C-shape)
        val semiCircle = (0..40).map { i ->
            val theta = (i / 40f) * PI.toFloat()
            StrokePoint(300f + 120f * cos(theta), 300f + 120f * sin(theta))
        }
        assertNull("Open semicircle should return null", QuickShapeRecognizer.recognize(semiCircle))

        // 2. Zigzag / sine scribble
        val zigzag = (0..60).map { i ->
            StrokePoint(50f + i * 8f, 200f + sin(i * 0.6f) * 65f)
        }
        assertNull("Sine scribble should return null", QuickShapeRecognizer.recognize(zigzag))

        // 3. Figure-8 self-intersecting loop
        val figure8 = (0..80).map { i ->
            val t = (i / 80f) * (2.0 * PI).toFloat()
            StrokePoint(400f + 130f * sin(t), 400f + 100f * sin(t) * cos(t) * 2f)
        }
        assertNull("Figure-8 should return null", QuickShapeRecognizer.recognize(figure8))

        // 4. 5-point star
        val starVerts = (0..10).map { k ->
            val ang = k * (PI / 5.0).toFloat() - (PI / 2.0).toFloat()
            val rad = if (k % 2 == 0) 140f else 55f
            (400f + rad * cos(ang)) to (400f + rad * sin(ang))
        }
        val star = samplePolylineWithWobble(starVerts, samplesPerEdge = 8, wobblePx = 0.5f)
        assertNull("5-point star should return null", QuickShapeRecognizer.recognize(star))

        // 5. Tiny dot/noise
        val tiny = listOf(StrokePoint(10f, 10f), StrokePoint(14f, 12f), StrokePoint(12f, 15f))
        assertNull("Tiny stroke should return null", QuickShapeRecognizer.recognize(tiny))

        // 6. Open 90-degree L-bend
        val lBend = samplePolylineWithWobble(
            listOf(100f to 100f, 100f to 300f, 300f to 300f),
            samplesPerEdge = 15,
            wobblePx = 1f,
        )
        assertNull("Open L-bend should return null", QuickShapeRecognizer.recognize(lBend))
    }

    @Test
    fun quickShapeHandlesUnderClosedCircleRightTriangleAndDiamondSquare() {
        // Under-closed circle (330 degrees with 30-degree closure gap)
        val underClosed = (0..66).map { i ->
            val theta = (i / 66f) * Math.toRadians(330.0).toFloat()
            StrokePoint(300f + 100f * cos(theta), 300f + 100f * sin(theta), pressure = 0.5f)
        }
        val circleRes = QuickShapeRecognizer.recognize(underClosed)
        assertNotNull("Under-closed circle should still be recognized", circleRes)
        assertEquals(QuickShapeType.CIRCLE, circleRes!!.shapeType)

        // Right triangle
        val rightTri = samplePolylineWithWobble(
            listOf(100f to 100f, 100f to 340f, 420f to 340f, 100f to 100f),
            samplesPerEdge = 20,
            wobblePx = 2f,
        )
        val triRes = QuickShapeRecognizer.recognize(rightTri)
        assertNotNull("Right triangle should be recognized", triRes)
        assertEquals(QuickShapeType.TRIANGLE, triRes!!.shapeType)

        // 45-degree rotated square (diamond) -> RECTANGLE
        val diamond = samplePolylineWithWobble(
            listOf(300f to 150f, 450f to 300f, 300f to 450f, 150f to 300f, 300f to 150f),
            samplesPerEdge = 18,
            wobblePx = 2f,
        )
        val rectRes = QuickShapeRecognizer.recognize(diamond)
        assertNotNull("45-degree rotated square should be recognized as RECTANGLE", rectRes)
        assertEquals(QuickShapeType.RECTANGLE, rectRes!!.shapeType)
    }

    private fun samplePolylineWithWobble(
        vertices: List<Pair<Float, Float>>,
        samplesPerEdge: Int,
        wobblePx: Float,
    ): List<StrokePoint> {
        val out = ArrayList<StrokePoint>()
        var idx = 0
        for (e in 0 until vertices.size - 1) {
            val (x0, y0) = vertices[e]
            val (x1, y1) = vertices[e + 1]
            val dx = x1 - x0
            val dy = y1 - y0
            val len = hypot(dx, dy).coerceAtLeast(1f)
            val nx = -dy / len
            val ny = dx / len
            val endStep = if (e == vertices.size - 2) samplesPerEdge else samplesPerEdge - 1
            for (s in 0..endStep) {
                val t = s.toFloat() / samplesPerEdge
                val wob = sin(idx * 0.7f) * wobblePx * sin(t * PI.toFloat())
                out.add(
                    StrokePoint(
                        x = x0 + dx * t + nx * wob,
                        y = y0 + dy * t + ny * wob,
                        pressure = 0.8f,
                        timestampMs = idx.toLong() * 5L,
                    )
                )
                idx++
            }
        }
        return out
    }
}
