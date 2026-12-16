package com.jottix.app.engine.gl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class CanvasTransformTest {

    @Test
    fun fitToViewportCentersCanvasAndResetsRotation() {
        val t = CanvasTransform(
            canvasWidth = 2000,
            canvasHeight = 1000,
            viewportWidth = 1200,
            viewportHeight = 800,
            rotationRad = 0.75f,
        ).fitToViewport(paddingPx = 100f)

        assertEquals(600f, t.offsetX, 0.01f)
        assertEquals(400f, t.offsetY, 0.01f)
        assertEquals(0f, t.rotationRad, 0.0001f)
        // Available width = 1000 -> scale = 1000 / 2000 = 0.5
        assertEquals(0.5f, t.scale, 0.001f)
    }

    @Test
    fun screenToCanvasAndBackAreExactInversesUnderZoomPanAndRotation() {
        val t = CanvasTransform(
            canvasWidth = 2048,
            canvasHeight = 2048,
            viewportWidth = 1600,
            viewportHeight = 1000,
            offsetX = 720f,
            offsetY = 560f,
            scale = 1.75f,
            rotationRad = (PI / 3.0).toFloat(),
        )

        val testPoints = listOf(
            0f to 0f,
            1024f to 1024f,
            2048f to 2048f,
            345.6f to 1789.2f,
        )

        for ((cx, cy) in testPoints) {
            val (sx, sy) = t.canvasToScreen(cx, cy)
            val (rx, ry) = t.screenToCanvas(sx, sy)
            assertEquals(cx, rx, 0.01f)
            assertEquals(cy, ry, 0.01f)
        }
    }

    @Test
    fun applyGestureKeepsPivotPointStationaryDuringZoomAndRotate() {
        val initial = CanvasTransform(
            canvasWidth = 1920,
            canvasHeight = 1080,
            viewportWidth = 1400,
            viewportHeight = 900,
        ).fitToViewport()

        val pivotX = 950f
        val pivotY = 320f
        val (canvasBeforeX, canvasBeforeY) = initial.screenToCanvas(pivotX, pivotY)

        val transformed = initial.applyGesture(
            panDx = 0f,
            panDy = 0f,
            zoomFactor = 2.0f,
            rotationDeltaRad = (PI / 4.0).toFloat(),
            pivotX = pivotX,
            pivotY = pivotY,
        )

        val (canvasAfterX, canvasAfterY) = transformed.screenToCanvas(pivotX, pivotY)
        assertEquals(canvasBeforeX, canvasAfterX, 0.05f)
        assertEquals(canvasBeforeY, canvasAfterY, 0.05f)
    }

    @Test
    fun mvpMatrixMapsCanvasCenterToViewportCenterNdc() {
        val t = CanvasTransform(
            canvasWidth = 1000,
            canvasHeight = 1000,
            viewportWidth = 1000,
            viewportHeight = 1000,
        ).fitToViewport(paddingPx = 0f)

        val m = t.buildCanvasToNdcMatrix()
        val cx = 500f
        val cy = 500f
        // Column-major multiply: out = M * [cx, cy, 0, 1]
        val ndcX = m[0] * cx + m[4] * cy + m[12]
        val ndcY = m[1] * cx + m[5] * cy + m[13]
        assertEquals(0f, ndcX, 0.001f)
        assertEquals(0f, ndcY, 0.001f)

        // Top-left (0, 0) should map to (-1, +1)
        val tlX = m[12]
        val tlY = m[13]
        assertEquals(-1f, tlX, 0.001f)
        assertEquals(1f, tlY, 0.001f)
        assertTrue(t.zoomPercent == 100)
    }

    @Test
    fun horizontalAndVerticalFlipRoundTripWithRotationZoomAndPan() {
        val configs = listOf(
            true to false,
            false to true,
            true to true,
        )
        val testPoints = listOf(
            0f to 0f,
            1024f to 512f,
            2048f to 1024f,
            275.4f to 891.6f,
        )
        for ((flipH, flipV) in configs) {
            val t = CanvasTransform(
                canvasWidth = 2048,
                canvasHeight = 1024,
                viewportWidth = 1600,
                viewportHeight = 1000,
                offsetX = 760f,
                offsetY = 520f,
                scale = 1.35f,
                rotationRad = (PI / 5.0).toFloat(),
                flipHorizontal = flipH,
                flipVertical = flipV,
            )
            val m = t.buildCanvasToNdcMatrix()
            for ((cx, cy) in testPoints) {
                val (sx, sy) = t.canvasToScreen(cx, cy)
                val (rx, ry) = t.screenToCanvas(sx, sy)
                assertEquals(cx, rx, 0.01f)
                assertEquals(cy, ry, 0.01f)

                // Verify MVP matrix maps (cx, cy) to exact NDC of (sx, sy)
                val ndcX = m[0] * cx + m[4] * cy + m[12]
                val ndcY = m[1] * cx + m[5] * cy + m[13]
                val expectedNdcX = (sx / t.viewportWidth) * 2f - 1f
                val expectedNdcY = 1f - (sy / t.viewportHeight) * 2f
                assertEquals(expectedNdcX, ndcX, 0.001f)
                assertEquals(expectedNdcY, ndcY, 0.001f)
            }
        }
    }

    @Test
    fun flipHorizontalMirrorsLeftAndRightEdges() {
        val t = CanvasTransform(
            canvasWidth = 1000,
            canvasHeight = 800,
            viewportWidth = 1000,
            viewportHeight = 800,
            offsetX = 500f,
            offsetY = 400f,
            scale = 1f,
            rotationRad = 0f,
            flipHorizontal = true,
        )
        // Canvas top-left (0, 0) appears at screen top-right (1000, 0)
        val (sx, sy) = t.canvasToScreen(0f, 0f)
        assertEquals(1000f, sx, 0.01f)
        assertEquals(0f, sy, 0.01f)

        val m = t.buildCanvasToNdcMatrix()
        val ndcX = m[12]
        val ndcY = m[13]
        assertEquals(1f, ndcX, 0.001f)
        assertEquals(1f, ndcY, 0.001f)
    }

    @Test
    fun applyGestureWhenFlippedKeepsPivotPinnedAndDirectionsNatural() {
        val initial = CanvasTransform(
            canvasWidth = 1000,
            canvasHeight = 1000,
            viewportWidth = 1000,
            viewportHeight = 1000,
            offsetX = 500f,
            offsetY = 500f,
            scale = 1f,
            rotationRad = 0f,
            flipHorizontal = true,
        )

        // 1. Panning right moves visual screen position right even when flipped
        val (beforePanSx, beforePanSy) = initial.canvasToScreen(200f, 300f)
        val panned = initial.applyGesture(
            panDx = 80f,
            panDy = -40f,
            zoomFactor = 1f,
            rotationDeltaRad = 0f,
            pivotX = 500f,
            pivotY = 500f,
        )
        val (afterPanSx, afterPanSy) = panned.canvasToScreen(200f, 300f)
        assertEquals(beforePanSx + 80f, afterPanSx, 0.05f)
        assertEquals(beforePanSy - 40f, afterPanSy, 0.05f)

        // 2. Clockwise gesture rotation rotates visual screen position clockwise (+90 deg: (800, 500) -> (500, 800))
        val rotated = initial.applyGesture(
            panDx = 0f,
            panDy = 0f,
            zoomFactor = 1f,
            rotationDeltaRad = (PI / 2.0).toFloat(),
            pivotX = 500f,
            pivotY = 500f,
        )
        // Canvas (200, 500) is visually at screen (800, 500) before rotation; after +90 deg CW it should be at (500, 800)
        val (rotSx, rotSy) = rotated.canvasToScreen(200f, 500f)
        assertEquals(500f, rotSx, 0.05f)
        assertEquals(800f, rotSy, 0.05f)

        // 3. Combined zoom + rotate around off-center pivot keeps canvas pixel pinned
        val pivotX = 780f
        val pivotY = 260f
        val (beforeCx, beforeCy) = initial.screenToCanvas(pivotX, pivotY)
        val zoomedRotated = initial.applyGesture(
            panDx = 0f,
            panDy = 0f,
            zoomFactor = 2.2f,
            rotationDeltaRad = (PI / 6.0).toFloat(),
            pivotX = pivotX,
            pivotY = pivotY,
        )
        val (afterCx, afterCy) = zoomedRotated.screenToCanvas(pivotX, pivotY)
        assertEquals(beforeCx, afterCx, 0.05f)
        assertEquals(beforeCy, afterCy, 0.05f)
    }

    @Test
    fun fitToViewportPreservesFlipByDefaultAndOptionallyResets() {
        val flipped = CanvasTransform(
            canvasWidth = 2000,
            canvasHeight = 1000,
            viewportWidth = 1200,
            viewportHeight = 800,
            flipHorizontal = true,
            flipVertical = true,
        )

        val preserved = flipped.fitToViewport()
        assertTrue(preserved.flipHorizontal)
        assertTrue(preserved.flipVertical)

        val reset = flipped.fitToViewport(resetFlip = true)
        assertFalse(reset.flipHorizontal)
        assertFalse(reset.flipVertical)
    }
}
