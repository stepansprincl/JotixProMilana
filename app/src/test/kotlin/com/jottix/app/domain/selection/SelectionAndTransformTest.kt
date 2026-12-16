package com.jottix.app.domain.selection

import com.jottix.app.domain.model.PressureCurve
import com.jottix.app.domain.transform.LayerTransformState
import com.jottix.app.domain.transform.TransformMode
import com.jottix.app.ui.studio.FilterPreviewParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class SelectionAndTransformTest {

    @Test
    fun rasterizeRectangle_handlesNormalAndReversedCoords() {
        val w = 20
        val h = 16
        val maskNormal = SelectionEngine.rasterizeRectangle(w, h, 4f, 3f, 12f, 10f)
        val maskReversed = SelectionEngine.rasterizeRectangle(w, h, 12f, 10f, 4f, 3f)

        assertTrue(maskNormal.contentEquals(maskReversed))
        val bounds = SelectionEngine.computeBounds(maskNormal, w, h)
        assertNotNull(bounds)
        assertEquals(SelectionBounds(4, 3, 12, 10), bounds)

        // Inside pixel selected, outside pixel unselected
        assertEquals(SelectionEngine.MASK_SELECTED, maskNormal[3 * w + 4])
        assertEquals(SelectionEngine.MASK_SELECTED, maskNormal[9 * w + 11])
        assertEquals(SelectionEngine.MASK_UNSELECTED, maskNormal[2 * w + 4])
        assertEquals(SelectionEngine.MASK_UNSELECTED, maskNormal[10 * w + 12])
    }

    @Test
    fun rasterizeEllipse_selectsCenterAndExcludesCorners() {
        val w = 40
        val h = 40
        val mask = SelectionEngine.rasterizeEllipse(w, h, 10f, 10f, 30f, 30f)

        // Center (20, 20) is inside
        assertEquals(SelectionEngine.MASK_SELECTED, mask[20 * w + 20])
        // Bounding box corners (10, 10) and (29, 29) are outside the inscribed circle
        assertEquals(SelectionEngine.MASK_UNSELECTED, mask[10 * w + 10])
        assertEquals(SelectionEngine.MASK_UNSELECTED, mask[29 * w + 29])

        val bounds = SelectionEngine.computeBounds(mask, w, h)
        assertNotNull(bounds)
        assertEquals(10, bounds!!.left)
        assertEquals(10, bounds.top)
        assertEquals(30, bounds.right)
        assertEquals(30, bounds.bottom)
    }

    @Test
    fun rasterizeLasso_fillsPolygonCorrectly() {
        val w = 32
        val h = 32
        // Square diamond / triangle polygon
        val triangle = listOf(
            Pair(16f, 4f),
            Pair(28f, 26f),
            Pair(4f, 26f),
        )
        val mask = SelectionEngine.rasterizeLasso(w, h, triangle)

        // Centroid (16, 18) must be selected
        assertEquals(SelectionEngine.MASK_SELECTED, mask[18 * w + 16])
        // Top-left corner (2, 2) must be unselected
        assertEquals(SelectionEngine.MASK_UNSELECTED, mask[2 * w + 2])
        // Outside right of apex (26, 6) must be unselected
        assertEquals(SelectionEngine.MASK_UNSELECTED, mask[6 * w + 26])

        val bounds = SelectionEngine.computeBounds(mask, w, h)
        assertNotNull(bounds)
        assertTrue(bounds!!.width > 16)
        assertTrue(bounds.height > 16)
    }

    @Test
    fun rasterizeMagicWand_contiguousToleranceAndGlBottomUp() {
        val w = 10
        val h = 10
        val rgba = ByteArray(w * h * 4)

        // Helper to write a pixel in top-down coords into a GL bottom-up buffer
        fun setPixelGl(x: Int, y: Int, r: Int, g: Int, b: Int, a: Int) {
            val glRow = h - 1 - y
            val idx = (glRow * w + x) * 4
            rgba[idx] = r.toByte()
            rgba[idx + 1] = g.toByte()
            rgba[idx + 2] = b.toByte()
            rgba[idx + 3] = a.toByte()
        }

        // Fill everything with blue (0, 0, 200, 255), except a vertical white wall at x = 5
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (x == 5) {
                    setPixelGl(x, y, 255, 255, 255, 255)
                } else {
                    setPixelGl(x, y, 0, 0, 200, 255)
                }
            }
        }
        // Slightly vary one pixel on the left side within tolerance
        setPixelGl(2, 2, 10, 5, 210, 255)

        val mask = SelectionEngine.rasterizeMagicWand(
            rgba = rgba,
            width = w,
            height = h,
            startX = 1,
            startY = 1,
            tolerance = 0.10f,
            glBottomUp = true,
        )

        val bounds = SelectionEngine.computeBounds(mask, w, h)
        assertEquals(SelectionBounds(0, 0, 5, 10), bounds)
        assertEquals(SelectionEngine.MASK_SELECTED, mask[2 * w + 2])
        assertEquals(SelectionEngine.MASK_UNSELECTED, mask[2 * w + 5])
        assertEquals(SelectionEngine.MASK_UNSELECTED, mask[2 * w + 7])
    }

    @Test
    fun invertMask_andOutlineExtraction_workCleanly() {
        val w = 12
        val h = 10
        val rect = SelectionEngine.rasterizeRectangle(w, h, 2f, 2f, 8f, 7f)
        val inverted = SelectionEngine.invertMask(rect)
        val doubleInverted = SelectionEngine.invertMask(inverted)

        assertTrue(rect.contentEquals(doubleInverted))
        assertEquals(SelectionEngine.MASK_UNSELECTED, inverted[3 * w + 3])
        assertEquals(SelectionEngine.MASK_SELECTED, inverted[0])

        val state = SelectionEngine.buildSelectionState(rect, w, h, SelectionMode.RECTANGLE)
        assertTrue(state.isActive)
        assertEquals(2, state.boundsLeft)
        assertEquals(2, state.boundsTop)
        assertEquals(8, state.boundsRight)
        assertEquals(7, state.boundsBottom)
        assertTrue(state.outlinePoints.size >= 8)

        assertNull(SelectionEngine.computeBounds(ByteArray(w * h), w, h))
    }

    @Test
    fun layerTransformState_quadMathAndActions() {
        val base = LayerTransformState.forBounds(100f, 200f, 300f, 400f)
        val idQuad = base.computeQuadCorners()
        assertEquals(8, idQuad.size)
        // TL(100,200), TR(300,200), BR(300,400), BL(100,400)
        assertEquals(100f, idQuad[0], 1e-3f)
        assertEquals(200f, idQuad[1], 1e-3f)
        assertEquals(300f, idQuad[2], 1e-3f)
        assertEquals(200f, idQuad[3], 1e-3f)
        assertEquals(300f, idQuad[4], 1e-3f)
        assertEquals(400f, idQuad[5], 1e-3f)
        assertEquals(100f, idQuad[6], 1e-3f)
        assertEquals(400f, idQuad[7], 1e-3f)

        // Translate +50, -25
        val moved = base.copy(tx = 50f, ty = -25f).computeQuadCorners()
        assertEquals(150f, moved[0], 1e-3f)
        assertEquals(175f, moved[1], 1e-3f)

        // Flip H swaps TL.x and TR.x
        val flippedH = base.applyFlipH().computeQuadCorners()
        assertEquals(300f, flippedH[0], 1e-3f)
        assertEquals(100f, flippedH[2], 1e-3f)

        // Flip V swaps TL.y and BL.y
        val flippedV = base.applyFlipV().computeQuadCorners()
        assertEquals(400f, flippedV[1], 1e-3f)
        assertEquals(200f, flippedV[7], 1e-3f)

        // Rotate 90 deg CW around center (200, 300): TL(100,200) -> TR(300,200)
        val rot90 = base.applyRotate90()
        assertEquals((PI * 0.5).toFloat(), rot90.rotationRad, 1e-4f)
        val rotQuad = rot90.computeQuadCorners()
        assertEquals(300f, rotQuad[0], 1e-2f)
        assertEquals(200f, rotQuad[1], 1e-2f)

        // Distort mode snapshots current quad and preserves custom corners
        val distorted = base.withMode(TransformMode.DISTORT).let { st ->
            val updated = st.distortCorners.toMutableList()
            updated[0] = Pair(80f, 150f)
            st.copy(distortCorners = updated)
        }
        val dQuad = distorted.computeQuadCorners()
        assertEquals(80f, dQuad[0], 1e-3f)
        assertEquals(150f, dQuad[1], 1e-3f)

        // Reset restores identity
        val reset = rot90.applyFlipH().copy(tx = 42f, scaleX = 2f).reset()
        assertEquals(0f, reset.tx, 1e-4f)
        assertEquals(1f, reset.scaleX, 1e-4f)
        assertEquals(0f, reset.rotationRad, 1e-4f)
        assertFalse(reset.flipH)
        assertFalse(reset.flipV)
    }

    @Test
    fun filterPreviewParams_toneCurveLut256() {
        val identity = FilterPreviewParams.IDENTITY
        assertTrue(identity.isIdentity)
        val lut = identity.buildToneCurveLut256()
        assertEquals(256, lut.size)
        assertEquals(0, lut[0].toInt() and 0xFF)
        assertEquals(128, lut[128].toInt() and 0xFF)
        assertEquals(255, lut[255].toInt() and 0xFF)

        val sCurve = FilterPreviewParams(toneCurve = PressureCurve.S_CURVE)
        assertFalse(sCurve.isIdentity)
        val sLut = sCurve.buildToneCurveLut256()
        assertEquals(0, sLut[0].toInt() and 0xFF)
        assertEquals(255, sLut[255].toInt() and 0xFF)
        // Monotonic non-decreasing
        for (i in 1 until 256) {
            assertTrue((sLut[i].toInt() and 0xFF) >= (sLut[i - 1].toInt() and 0xFF))
        }
    }
}
