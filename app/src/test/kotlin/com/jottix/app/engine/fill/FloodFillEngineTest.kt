package com.jottix.app.engine.fill

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FloodFillEngineTest {

    // -------------------------------------------------------------------------
    // Helpers mirroring GlLayerTexture pixel layout
    // -------------------------------------------------------------------------

    private fun setPixel(
        buf: ByteArray,
        width: Int,
        height: Int,
        canvasX: Int,
        canvasY: Int,
        pr: Int,
        pg: Int,
        pb: Int,
        a: Int,
        glBottomUp: Boolean,
    ) {
        val row = if (glBottomUp) (height - 1 - canvasY) else canvasY
        val off = (row * width + canvasX) * 4
        buf[off] = pr.toByte()
        buf[off + 1] = pg.toByte()
        buf[off + 2] = pb.toByte()
        buf[off + 3] = a.toByte()
    }

    private fun getPixel(
        buf: ByteArray,
        width: Int,
        height: Int,
        canvasX: Int,
        canvasY: Int,
        glBottomUp: Boolean,
    ): IntArray {
        val row = if (glBottomUp) (height - 1 - canvasY) else canvasY
        val off = (row * width + canvasX) * 4
        return intArrayOf(
            buf[off].toInt() and 0xFF,
            buf[off + 1].toInt() and 0xFF,
            buf[off + 2].toInt() and 0xFF,
            buf[off + 3].toInt() and 0xFF,
        )
    }

    /**
     * Applies a GL-ordered sub-region patch onto a full GL bottom-up texture buffer
     * identically to `GlLayerTexture.writeSubRegionGlOrder`.
     */
    private fun applyGlPatchToGlBuffer(
        fullGlBuf: ByteArray,
        canvasW: Int,
        canvasH: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        glPatch: ByteArray,
    ) {
        val glY = canvasH - (y + h)
        for (localGlRow in 0 until h) {
            val dstGlRow = glY + localGlRow
            System.arraycopy(
                glPatch,
                localGlRow * w * 4,
                fullGlBuf,
                (dstGlRow * canvasW + x) * 4,
                w * 4,
            )
        }
    }

    private fun drawHollowOpaqueBlackBox(
        buf: ByteArray,
        width: Int,
        height: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        glBottomUp: Boolean,
    ) {
        for (x in left..right) {
            setPixel(buf, width, height, x, top, 0, 0, 0, 255, glBottomUp)
            setPixel(buf, width, height, x, bottom, 0, 0, 0, 255, glBottomUp)
        }
        for (y in top..bottom) {
            setPixel(buf, width, height, left, y, 0, 0, 0, 255, glBottomUp)
            setPixel(buf, width, height, right, y, 0, 0, 0, 255, glBottomUp)
        }
    }

    // -------------------------------------------------------------------------
    // Tests
    // -------------------------------------------------------------------------

    @Test
    fun floodFillGlBottomUpRespectsBoundsProducesExactGlPatchAndSupportsUndo() {
        val w = 24
        val h = 18
        val original = ByteArray(w * h * 4) // transparent canvas
        // Draw opaque black wall around interior x in 4..10, y in 2..6 (top half of canvas)
        drawHollowOpaqueBlackBox(original, w, h, left = 3, top = 1, right = 11, bottom = 7, glBottomUp = true)
        val snapshotBefore = original.copyOf()

        val result = FloodFillEngine.floodFill(
            targetRgba = original,
            referenceRgba = null,
            width = w,
            height = h,
            startX = 7,
            startY = 4,
            fillColorArgb = 0xFFFF2244.toInt(),
            tolerance = 0.0f,
            glBottomUp = true,
        )

        assertNotNull(result)
        val r = result!!
        // Input buffer must NOT be mutated
        assertArrayEquals(snapshotBefore, original)

        // Exact dirty rect of interior: x=4..10 (w=7), y=2..6 (h=5)
        assertEquals(4, r.x)
        assertEquals(2, r.y)
        assertEquals(7, r.width)
        assertEquals(5, r.height)
        assertEquals(7 * 5, r.filledPixelCount)

        // Apply patched region onto a copy simulating glTexSubImage2D
        val gpuBuffer = original.copyOf()
        applyGlPatchToGlBuffer(gpuBuffer, w, h, r.x, r.y, r.width, r.height, r.patchedRegionRgba)

        // Verify interior is red, wall is black, exterior is transparent
        for (y in 0 until h) {
            for (x in 0 until w) {
                val px = getPixel(gpuBuffer, w, h, x, y, glBottomUp = true)
                when {
                    x in 4..10 && y in 2..6 -> {
                        assertArrayEquals("Interior ($x,$y)", intArrayOf(0xFF, 0x22, 0x44, 0xFF), px)
                    }
                    x in 3..11 && y in 1..7 -> {
                        assertArrayEquals("Border ($x,$y)", intArrayOf(0, 0, 0, 255), px)
                    }
                    else -> {
                        assertArrayEquals("Exterior ($x,$y)", intArrayOf(0, 0, 0, 0), px)
                    }
                }
            }
        }

        // Apply beforeRegionRgba to verify exact Undo restoration
        applyGlPatchToGlBuffer(gpuBuffer, w, h, r.x, r.y, r.width, r.height, r.beforeRegionRgba)
        assertArrayEquals(snapshotBefore, gpuBuffer)
    }

    @Test
    fun floodFillTopDownInputStillOutputsGlBottomUpPatch() {
        val w = 16
        val h = 16
        val topDown = ByteArray(w * h * 4)
        // Put asymmetric box near top-left: border (2..7, 1..4), interior (3..6, 2..3)
        drawHollowOpaqueBlackBox(topDown, w, h, left = 2, top = 1, right = 7, bottom = 4, glBottomUp = false)
        // Put a distinct marker pixel at interior top-left (3,2) in top-down buffer so beforeRegion verifies row flip
        setPixel(topDown, w, h, 3, 2, 0, 0, 0, 10, glBottomUp = false)

        val result = FloodFillEngine.floodFill(
            targetRgba = topDown,
            referenceRgba = null,
            width = w,
            height = h,
            startX = 5,
            startY = 3,
            fillColorArgb = 0xFF00AAFF.toInt(),
            tolerance = 0.1f,
            glBottomUp = false,
        )

        assertNotNull(result)
        val r = result!!
        assertEquals(3, r.x)
        assertEquals(2, r.y)
        assertEquals(4, r.width)
        assertEquals(2, r.height)

        // In GL bottom-up patch of height=2 (canvas y=2..3):
        // localGlRow=0 -> canvasY=3 (alpha=0); localGlRow=1 -> canvasY=2 (x=3 has alpha=10)
        val bottomLeftAlphaInBefore = r.beforeRegionRgba[0 * r.width * 4 + 3].toInt() and 0xFF
        val topLeftAlphaInBefore = r.beforeRegionRgba[1 * r.width * 4 + 3].toInt() and 0xFF
        assertEquals(0, bottomLeftAlphaInBefore)
        assertEquals(10, topLeftAlphaInBefore)
    }

    @Test
    fun floodFillWithReferenceLayerContainsFillAndSkipsRedundantRefill() {
        val w = 20
        val h = 20
        val refLayer = ByteArray(w * h * 4)
        drawHollowOpaqueBlackBox(refLayer, w, h, left = 4, top = 4, right = 14, bottom = 14, glBottomUp = true)
        val targetLayer = ByteArray(w * h * 4) // completely empty fill layer

        val firstFill = FloodFillEngine.floodFill(
            targetRgba = targetLayer,
            referenceRgba = refLayer,
            width = w,
            height = h,
            startX = 9,
            startY = 9,
            fillColorArgb = 0xFF33CC66.toInt(),
            tolerance = 0.15f,
            glBottomUp = true,
        )
        assertNotNull(firstFill)
        val r = firstFill!!
        assertEquals(5, r.x)
        assertEquals(5, r.y)
        assertEquals(9, r.width)
        assertEquals(9, r.height)

        // Apply patch onto targetLayer
        applyGlPatchToGlBuffer(targetLayer, w, h, r.x, r.y, r.width, r.height, r.patchedRegionRgba)
        assertArrayEquals(intArrayOf(0x33, 0xCC, 0x66, 0xFF), getPixel(targetLayer, w, h, 9, 9, true))
        assertArrayEquals(intArrayOf(0, 0, 0, 0), getPixel(targetLayer, w, h, 1, 1, true))

        // Re-filling with exact same color returns null (no-op)
        val redundant = FloodFillEngine.floodFill(
            targetRgba = targetLayer,
            referenceRgba = refLayer,
            width = w,
            height = h,
            startX = 9,
            startY = 9,
            fillColorArgb = 0xFF33CC66.toInt(),
            tolerance = 0.15f,
            glBottomUp = true,
        )
        assertNull("Re-filling identical color should return null", redundant)
    }

    @Test
    fun antiAliased1PxEdgeExpansionEliminatesHaloWithoutDamagingOpaqueInk() {
        val w = 15
        val h = 15
        val buf = ByteArray(w * h * 4)
        // Outer solid black wall at box (2..12, 2..12)
        drawHollowOpaqueBlackBox(buf, w, h, left = 2, top = 2, right = 12, bottom = 12, glBottomUp = true)
        // Inner 1px semi-transparent anti-aliased black ink fringe (A=128) at box (3..11, 3..11)
        for (x in 3..11) {
            setPixel(buf, w, h, x, 3, 0, 0, 0, 128, glBottomUp = true)
            setPixel(buf, w, h, x, 11, 0, 0, 0, 128, glBottomUp = true)
        }
        for (y in 3..11) {
            setPixel(buf, w, h, 3, y, 0, 0, 0, 128, glBottomUp = true)
            setPixel(buf, w, h, 11, y, 0, 0, 0, 128, glBottomUp = true)
        }

        val res = FloodFillEngine.floodFill(
            targetRgba = buf,
            referenceRgba = null,
            width = w,
            height = h,
            startX = 7,
            startY = 7,
            fillColorArgb = 0xFFFF0000.toInt(), // solid red
            tolerance = 0.1f,
            glBottomUp = true,
            expandAntiAliasedEdge = true,
        )
        assertNotNull(res)
        val r = res!!

        val updated = buf.copyOf()
        applyGlPatchToGlBuffer(updated, w, h, r.x, r.y, r.width, r.height, r.patchedRegionRgba)

        // Core interior (7,7) is solid red
        assertArrayEquals(intArrayOf(255, 0, 0, 255), getPixel(updated, w, h, 7, 7, true))

        // 1px AA fringe (3,7) composited via DST_OVER: A becomes 255, R becomes ~127 (zero halo, ink preserved)
        val fringePx = getPixel(updated, w, h, 3, 7, true)
        assertEquals(255, fringePx[3])
        assertTrue("Expected premul red ~127 on 50% black ink fringe, got ${fringePx[0]}", fringePx[0] in 125..129)
        assertEquals(0, fringePx[1])
        assertEquals(0, fringePx[2])

        // Solid opaque black wall (2,7) stays untouched pure black
        assertArrayEquals(intArrayOf(0, 0, 0, 255), getPixel(updated, w, h, 2, 7, true))
    }

    @Test
    fun antiAliasedEdgeExpansionOnReferenceLayerTucksFillUnderSemiTransparentInk() {
        val w = 13
        val h = 13
        val ref = ByteArray(w * h * 4)
        drawHollowOpaqueBlackBox(ref, w, h, left = 2, top = 2, right = 10, bottom = 10, glBottomUp = true)
        for (x in 3..9) {
            setPixel(ref, w, h, x, 3, 0, 0, 0, 120, glBottomUp = true)
            setPixel(ref, w, h, x, 9, 0, 0, 0, 120, glBottomUp = true)
        }
        for (y in 3..9) {
            setPixel(ref, w, h, 3, y, 0, 0, 0, 120, glBottomUp = true)
            setPixel(ref, w, h, 9, y, 0, 0, 0, 120, glBottomUp = true)
        }
        val target = ByteArray(w * h * 4)

        val res = FloodFillEngine.floodFill(
            targetRgba = target,
            referenceRgba = ref,
            width = w,
            height = h,
            startX = 6,
            startY = 6,
            fillColorArgb = 0xFF00FF00.toInt(),
            tolerance = 0.1f,
            glBottomUp = true,
        )
        assertNotNull(res)
        val r = res!!
        applyGlPatchToGlBuffer(target, w, h, r.x, r.y, r.width, r.height, r.patchedRegionRgba)

        // Fill tucked right underneath semi-transparent reference fringe (3,6)
        assertArrayEquals(intArrayOf(0, 255, 0, 255), getPixel(target, w, h, 3, 6, true))
        // Did NOT bleed under solid opaque reference wall (2,6)
        assertArrayEquals(intArrayOf(0, 0, 0, 0), getPixel(target, w, h, 2, 6, true))
    }

    @Test
    fun toleranceControlsColorMatchingAndSemiTransparentFillIsPremultiplied() {
        val w = 10
        val h = 4
        val buf = ByteArray(w * h * 4)
        // Horizontal gradient from white (255) down by 12 per column
        for (y in 0 until h) {
            for (x in 0 until w) {
                val v = (255 - x * 12).coerceAtLeast(0)
                setPixel(buf, w, h, x, y, v, v, v, 255, glBottomUp = true)
            }
        }

        // Tight tolerance (~0.06 -> diff <= 15) fills x=0..1 (255 and 243)
        val tight = FloodFillEngine.floodFill(
            targetRgba = buf,
            referenceRgba = null,
            width = w,
            height = h,
            startX = 0,
            startY = 0,
            fillColorArgb = 0x80FF0000.toInt(), // 50% alpha red -> premul (128, 0, 0, 128)
            tolerance = 0.06f,
            glBottomUp = true,
            expandAntiAliasedEdge = false,
        )
        assertNotNull(tight)
        assertEquals(2, tight!!.width)

        val patched = buf.copyOf()
        applyGlPatchToGlBuffer(patched, w, h, tight.x, tight.y, tight.width, tight.height, tight.patchedRegionRgba)
        val px0 = getPixel(patched, w, h, 0, 0, true)
        assertEquals(128, px0[0])
        assertEquals(0, px0[1])
        assertEquals(0, px0[2])
        assertEquals(128, px0[3])

        // Wider tolerance (~0.25 -> diff <= 64) fills x=0..5 (255 down to 195)
        val wide = FloodFillEngine.floodFill(
            targetRgba = buf,
            referenceRgba = null,
            width = w,
            height = h,
            startX = 0,
            startY = 0,
            fillColorArgb = 0xFF0000FF.toInt(),
            tolerance = 0.25f,
            glBottomUp = true,
            expandAntiAliasedEdge = false,
        )
        assertNotNull(wide)
        assertEquals(6, wide!!.width)
    }

    @Test
    fun nonRecursiveScanlineHandlesLargeCanvasWithoutStackOverflow() {
        val w = 512
        val h = 512
        val buf = ByteArray(w * h * 4)
        // Build a winding comb/serpentine maze that would cause deep recursion in naive DFS
        for (y in 2 until h - 2 step 4) {
            val startX = if ((y / 4) % 2 == 0) 0 else 4
            val endX = if ((y / 4) % 2 == 0) w - 5 else w - 1
            for (x in startX..endX) {
                setPixel(buf, w, h, x, y, 0, 0, 0, 255, glBottomUp = true)
            }
        }

        val res = FloodFillEngine.floodFill(
            targetRgba = buf,
            referenceRgba = null,
            width = w,
            height = h,
            startX = 0,
            startY = 0,
            fillColorArgb = 0xFF1188EE.toInt(),
            tolerance = 0.0f,
            glBottomUp = true,
        )
        assertNotNull(res)
        assertEquals(0, res!!.x)
        assertEquals(0, res.y)
        assertEquals(w, res.width)
        assertEquals(h, res.height)
        assertTrue(res.filledPixelCount > w * h / 2)
    }

    @Test
    fun opaqueCanvasAntiAliasedGrayFringeBlendsSmoothlyWhileKeepingBlackWallIntact() {
        val w = 13
        val h = 13
        val buf = ByteArray(w * h * 4)
        // Fill entire canvas with opaque white
        for (y in 0 until h) {
            for (x in 0 until w) {
                setPixel(buf, w, h, x, y, 255, 255, 255, 255, glBottomUp = true)
            }
        }
        // Solid black wall at (2..10, 2..10)
        drawHollowOpaqueBlackBox(buf, w, h, left = 2, top = 2, right = 10, bottom = 10, glBottomUp = true)
        // Anti-aliased light-gray fringe (180,180,180,255) at (3..9, 3..9)
        for (x in 3..9) {
            setPixel(buf, w, h, x, 3, 180, 180, 180, 255, glBottomUp = true)
            setPixel(buf, w, h, x, 9, 180, 180, 180, 255, glBottomUp = true)
        }
        for (y in 3..9) {
            setPixel(buf, w, h, 3, y, 180, 180, 180, 255, glBottomUp = true)
            setPixel(buf, w, h, 9, y, 180, 180, 180, 255, glBottomUp = true)
        }

        val res = FloodFillEngine.floodFill(
            targetRgba = buf,
            referenceRgba = null,
            width = w,
            height = h,
            startX = 6,
            startY = 6,
            fillColorArgb = 0xFF0055FF.toInt(),
            tolerance = 0.15f,
            glBottomUp = true,
            expandAntiAliasedEdge = true,
        )
        assertNotNull(res)
        val r = res!!
        val updated = buf.copyOf()
        applyGlPatchToGlBuffer(updated, w, h, r.x, r.y, r.width, r.height, r.patchedRegionRgba)

        // Interior filled solid blue
        assertArrayEquals(intArrayOf(0, 0x55, 0xFF, 255), getPixel(updated, w, h, 6, 6, true))
        // Gray AA fringe (3,6) shifted clearly toward blue (blue channel > red channel)
        val fringe = getPixel(updated, w, h, 3, 6, true)
        assertTrue("Expected AA gray fringe to blend toward fill blue, got ${fringe.contentToString()}", fringe[2] > fringe[0] + 20)
        // Solid black wall (2,6) untouched
        assertArrayEquals(intArrayOf(0, 0, 0, 255), getPixel(updated, w, h, 2, 6, true))
    }

    @Test
    fun invalidInputsReturnNull() {
        val buf = ByteArray(4 * 4 * 4)
        assertNull(FloodFillEngine.floodFill(buf, null, 0, 4, 0, 0, 0xFFFF0000.toInt(), 0.1f))
        assertNull(FloodFillEngine.floodFill(buf, null, 4, 4, -1, 0, 0xFFFF0000.toInt(), 0.1f))
        assertNull(FloodFillEngine.floodFill(buf, null, 4, 4, 4, 0, 0xFFFF0000.toInt(), 0.1f))
        assertNull(FloodFillEngine.floodFill(ByteArray(8), null, 4, 4, 0, 0, 0xFFFF0000.toInt(), 0.1f))
        // Filling transparent canvas with transparent color at tol=0 is a no-op
        assertNull(FloodFillEngine.floodFill(buf, null, 4, 4, 1, 1, 0x00000000, 0.0f))
    }
}
