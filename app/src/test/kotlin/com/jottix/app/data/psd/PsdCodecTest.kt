package com.jottix.app.data.psd

import com.jottix.app.domain.model.BlendMode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.abs

class PsdCodecTest {

    // ──────────────────────────────────────────────────────────────────────────
    // PackBits RLE tests
    // ──────────────────────────────────────────────────────────────────────────

    @Test
    fun packBits_roundTrip_emptyAndSingleByte() {
        val empty = ByteArray(0)
        assertArrayEquals(empty, PsdCodec.decodePackBits(PsdCodec.encodePackBits(empty), expectedSize = 0))

        val single = byteArrayOf(0x42)
        val encSingle = PsdCodec.encodePackBits(single)
        assertArrayEquals(single, PsdCodec.decodePackBits(encSingle, expectedSize = 1))
    }

    @Test
    fun packBits_roundTrip_longRepeatAndLongLiteral() {
        val repeat300 = ByteArray(300) { 0x7F }
        val encRepeat = PsdCodec.encodePackBits(repeat300)
        assertTrue("Repeat run should compress dramatically", encRepeat.size < 20)
        assertArrayEquals(repeat300, PsdCodec.decodePackBits(encRepeat, expectedSize = 300))

        val literal300 = ByteArray(300) { (it * 7 + 13).toByte() }
        val encLit = PsdCodec.encodePackBits(literal300)
        assertArrayEquals(literal300, PsdCodec.decodePackBits(encLit, expectedSize = 300))
    }

    @Test
    fun packBits_roundTrip_mixedRunsAndLiterals() {
        val mixed = byteArrayOf(
            1, 2, 3, 4,
            9, 9, 9, 9, 9, 9, 9,
            10, 11,
            0, 0, 0,
            42, 43, 44, 45, 46,
            -1, -1, -1, -1,
        )
        val encoded = PsdCodec.encodePackBits(mixed)
        val decoded = PsdCodec.decodePackBits(encoded, expectedSize = mixed.size)
        assertArrayEquals(mixed, decoded)
    }

    @Test
    fun packBits_decodeHandlesNoOpByte() {
        // -128 (0x80) is no-op, followed by repeat 3x 0x55 (-2, 0x55), followed by 2 literals (1, 0x11, 0x22)
        val compressed = byteArrayOf((-128).toByte(), (-2).toByte(), 0x55, 1, 0x11, 0x22)
        val decoded = PsdCodec.decodePackBits(compressed, expectedSize = 5)
        assertArrayEquals(byteArrayOf(0x55, 0x55, 0x55, 0x11, 0x22), decoded)
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Premultiply / Unpremultiply tests
    // ──────────────────────────────────────────────────────────────────────────

    @Test
    fun premultiplyAndUnpremultiply_extremesAndSemiTransparent() {
        // Fully transparent
        assertEquals(0, PsdCodec.premultiplyPixel(0, 200, 100, 50))
        assertEquals(0, PsdCodec.unpremultiplyPixel(0x00123456))

        // Fully opaque
        val opaque = 0xFF336699.toInt()
        assertEquals(opaque, PsdCodec.premultiplyPixel(opaque))
        assertEquals(opaque, PsdCodec.unpremultiplyPixel(opaque))

        // Semi-transparent (a = 128, r = 200, g = 100, b = 50)
        val premul = PsdCodec.premultiplyPixel(128, 200, 100, 50)
        assertEquals(128, (premul ushr 24) and 0xFF)
        assertEquals(100, (premul ushr 16) and 0xFF) // (200 * 128 + 127) / 255 = 100
        assertEquals(50, (premul ushr 8) and 0xFF)   // (100 * 128 + 127) / 255 = 50
        assertEquals(25, premul and 0xFF)            // (50 * 128 + 127) / 255 = 25

        val straight = PsdCodec.unpremultiplyPixel(premul)
        assertEquals(128, (straight ushr 24) and 0xFF)
        assertTrue(abs(((straight ushr 16) and 0xFF) - 200) <= 2)
        assertTrue(abs(((straight ushr 8) and 0xFF) - 100) <= 2)
        assertTrue(abs((straight and 0xFF) - 50) <= 2)
    }

    // ──────────────────────────────────────────────────────────────────────────
    // PSD Binary Header, Layer Record, BlendMode, Unicode & Pixel Round-Trip
    // ──────────────────────────────────────────────────────────────────────────

    @Test
    fun psdRoundTrip_headerDpiNamesOpacityVisibilityAndPixels() {
        val w = 8
        val h = 6
        val layer1Pixels = IntArray(w * h) { idx ->
            if (idx % 2 == 0) PsdCodec.premultiplyPixel(255, 220, 40, 80)
            else PsdCodec.premultiplyPixel(128, 100, 200, 50)
        }
        val layer2Pixels = IntArray(w * h) { idx ->
            if (idx < w * 2) PsdCodec.premultiplyPixel(255, 10, 20, 30) else 0
        }
        val composite = IntArray(w * h) { PsdCodec.premultiplyPixel(255, 255, 255, 255) }

        val inputDoc = PsdRawDocument(
            width = w,
            height = h,
            dpi = 600,
            layers = listOf(
                PsdRawLayer(
                    name = "Background Sketch",
                    opacity = 1.0f,
                    blendMode = BlendMode.NORMAL,
                    isVisible = true,
                    left = 0,
                    top = 0,
                    width = w,
                    height = h,
                    premulArgbPixels = layer1Pixels,
                ),
                PsdRawLayer(
                    name = "Vrstva čřžýáíé 🎨",
                    opacity = 0.5f,
                    blendMode = BlendMode.MULTIPLY,
                    isVisible = false,
                    left = 0,
                    top = 0,
                    width = w,
                    height = h,
                    premulArgbPixels = layer2Pixels,
                ),
            ),
            compositePremulArgb = composite,
        )

        val baos = ByteArrayOutputStream()
        PsdCodec.writePsdRaw(baos, inputDoc)
        val bytes = baos.toByteArray()

        // Verify 8BPS binary header directly
        assertEquals('8'.code.toByte(), bytes[0])
        assertEquals('B'.code.toByte(), bytes[1])
        assertEquals('P'.code.toByte(), bytes[2])
        assertEquals('S'.code.toByte(), bytes[3])
        assertEquals(0.toByte(), bytes[4])
        assertEquals(1.toByte(), bytes[5]) // version 1

        val decoded = PsdCodec.readPsdRaw(ByteArrayInputStream(bytes))
        assertEquals(w, decoded.width)
        assertEquals(h, decoded.height)
        assertEquals(600, decoded.dpi)
        assertEquals(2, decoded.layers.size)

        val d0 = decoded.layers[0]
        assertEquals("Background Sketch", d0.name)
        assertEquals(1.0f, d0.opacity, 0.01f)
        assertEquals(BlendMode.NORMAL, d0.blendMode)
        assertTrue(d0.isVisible)
        // Check exact opaque pixels and ±1 tolerance for semi-transparent premul round-trip
        for (i in layer1Pixels.indices) {
            assertPixelsClose(layer1Pixels[i], d0.premulArgbPixels[i], tolerance = 2)
        }

        val d1 = decoded.layers[1]
        assertEquals("Vrstva čřžýáíé 🎨", d1.name)
        assertEquals(0.5f, d1.opacity, 0.01f)
        assertEquals(BlendMode.MULTIPLY, d1.blendMode)
        assertFalse(d1.isVisible)
        assertArrayEquals(layer2Pixels, d1.premulArgbPixels)

        assertNotNull(decoded.compositePremulArgb)
        assertArrayEquals(composite, decoded.compositePremulArgb)
    }

    @Test
    fun psdRoundTrip_all16BlendModes() {
        val w = 4
        val h = 4
        val layers = BlendMode.entries.mapIndexed { idx, mode ->
            PsdRawLayer(
                name = "Mode_${mode.name}",
                opacity = (idx + 1) / BlendMode.entries.size.toFloat(),
                blendMode = mode,
                isVisible = idx % 2 == 0,
                left = 0,
                top = 0,
                width = w,
                height = h,
                premulArgbPixels = IntArray(w * h) { PsdCodec.premultiplyPixel(255, idx * 15, 100, 200) },
            )
        }
        val doc = PsdRawDocument(
            width = w,
            height = h,
            dpi = 300,
            layers = layers,
            compositePremulArgb = IntArray(w * h) { 0xFFFFFFFF.toInt() },
        )

        val baos = ByteArrayOutputStream()
        PsdCodec.writePsdRaw(baos, doc)
        val decoded = PsdCodec.readPsdRaw(ByteArrayInputStream(baos.toByteArray()))

        assertEquals(BlendMode.entries.size, decoded.layers.size)
        BlendMode.entries.forEachIndexed { idx, expectedMode ->
            val actual = decoded.layers[idx]
            assertEquals("BlendMode mismatch at index $idx", expectedMode, actual.blendMode)
            assertEquals("Mode_${expectedMode.name}", actual.name)
            assertEquals(idx % 2 == 0, actual.isVisible)
            assertEquals(layers[idx].opacity, actual.opacity, 1f / 255f + 0.001f)
        }
    }

    @Test
    fun psdRoundTrip_subRectLayerBoundsPlacedOntoFullCanvas() {
        val docW = 6
        val docH = 6
        // 2x2 red square at (left=2, top=3)
        val red = PsdCodec.premultiplyPixel(255, 255, 0, 0)
        val subLayer = PsdRawLayer(
            name = "OffsetPatch",
            opacity = 1f,
            blendMode = BlendMode.NORMAL,
            isVisible = true,
            left = 2,
            top = 3,
            width = 2,
            height = 2,
            premulArgbPixels = IntArray(4) { red },
        )
        val doc = PsdRawDocument(
            width = docW,
            height = docH,
            dpi = 150,
            layers = listOf(subLayer),
            compositePremulArgb = IntArray(docW * docH),
        )

        val baos = ByteArrayOutputStream()
        PsdCodec.writePsdRaw(baos, doc)
        val decoded = PsdCodec.readPsdRaw(ByteArrayInputStream(baos.toByteArray()))

        assertEquals(1, decoded.layers.size)
        val layer = decoded.layers[0]
        assertEquals(2, layer.left)
        assertEquals(3, layer.top)
        assertEquals(docW, layer.width)
        assertEquals(docH, layer.height)

        for (y in 0 until docH) {
            for (x in 0 until docW) {
                val pixel = layer.premulArgbPixels[y * docW + x]
                if (x in 2..3 && y in 3..4) {
                    assertEquals("Expected red at ($x,$y)", red, pixel)
                } else {
                    assertEquals("Expected transparent at ($x,$y)", 0, pixel)
                }
            }
        }
    }

    @Test
    fun psdRead_zeroLayersFallsBackToMergedImageData() {
        // Build a minimal 3-channel RGB PSD with Raw=0 merged image data and 0-length Layer & Mask section
        val w = 3
        val h = 2
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        dos.writeBytes("8BPS")
        dos.writeShort(1) // v1
        dos.write(ByteArray(6))
        dos.writeShort(3) // 3 channels (RGB, no alpha)
        dos.writeInt(h)
        dos.writeInt(w)
        dos.writeShort(8) // 8-bit
        dos.writeShort(3) // RGB mode
        dos.writeInt(0)   // Color Mode empty
        dos.writeInt(0)   // Image Resources empty
        dos.writeInt(0)   // Layer & Mask empty (0 layers)
        dos.writeShort(0) // Merged image compression = Raw (0)
        // R plane (6 bytes), G plane (6 bytes), B plane (6 bytes)
        dos.write(ByteArray(w * h) { 100.toByte() })
        dos.write(ByteArray(w * h) { 150.toByte() })
        dos.write(ByteArray(w * h) { 200.toByte() })
        dos.flush()

        val decoded = PsdCodec.readPsdRaw(ByteArrayInputStream(baos.toByteArray()))
        assertEquals(w, decoded.width)
        assertEquals(h, decoded.height)
        assertEquals(1, decoded.layers.size)
        assertEquals("Background", decoded.layers[0].name)
        val expectedPixel = PsdCodec.premultiplyPixel(255, 100, 150, 200)
        for (p in decoded.layers[0].premulArgbPixels) {
            assertEquals(expectedPixel, p)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun psdRead_invalidSignatureThrows() {
        val bad = "NOPE123456789012345678901234567890".toByteArray(Charsets.US_ASCII)
        PsdCodec.readPsdRaw(ByteArrayInputStream(bad))
    }

    private fun assertPixelsClose(expected: Int, actual: Int, tolerance: Int) {
        val ea = (expected ushr 24) and 0xFF
        val er = (expected ushr 16) and 0xFF
        val eg = (expected ushr 8) and 0xFF
        val eb = expected and 0xFF
        val aa = (actual ushr 24) and 0xFF
        val ar = (actual ushr 16) and 0xFF
        val ag = (actual ushr 8) and 0xFF
        val ab = actual and 0xFF
        assertTrue("Alpha diff: $ea vs $aa", abs(ea - aa) <= tolerance)
        assertTrue("Red diff: $er vs $ar", abs(er - ar) <= tolerance)
        assertTrue("Green diff: $eg vs $ag", abs(eg - ag) <= tolerance)
        assertTrue("Blue diff: $eb vs $ab", abs(eb - ab) <= tolerance)
    }
}
