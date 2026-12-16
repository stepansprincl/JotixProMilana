package com.jottix.app.data.psd

import android.graphics.Bitmap
import com.jottix.app.domain.model.BlendMode
import com.jottix.app.domain.model.ProjectMetadata
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin binary Adobe Photoshop `.psd` (v1, 8-bit RGB/RGBA, big-endian) reader and writer.
 *
 * Supports:
 * - File Header (`8BPS`, v1, 8-bit RGB/RGBA)
 * - Image Resources (`0x03ED` ResolutionInfo DPI)
 * - Layer & Mask Information (bounds, A/R/G/B channels, all 16 [BlendMode] keys, opacity,
 *   visibility flag bit 1, Pascal name + `luni` Unicode name, Raw=0 and PackBits RLE=1)
 * - Merged Image Data (PackBits RLE & Raw, plus fallback to single layer for 0-layer PSDs)
 * - Clean premultiplied <-> straight-alpha conversion for Android ARGB_8888 Bitmaps
 */
object PsdCodec {

    private const val PSD_SIGNATURE = "8BPS"
    private const val RESOURCE_SIGNATURE = "8BIM"
    private const val RESOURCE_SIGNATURE_64 = "8B64"
    private const val RESOURCE_ID_RESOLUTION = 0x03ED
    private const val PSD_VERSION_1 = 1
    private const val PSD_DEPTH_8 = 8
    private const val PSD_COLOR_MODE_RGB = 3
    private const val COMPRESSION_RAW = 0
    private const val COMPRESSION_RLE = 1
    private const val CHANNEL_ALPHA = -1
    private const val CHANNEL_RED = 0
    private const val CHANNEL_GREEN = 1
    private const val CHANNEL_BLUE = 2

    /**
     * Converts a premultiplied ARGB_8888 pixel to straight (unpremultiplied) ARGB_8888.
     */
    fun unpremultiplyPixel(premulArgb: Int): Int {
        val a = (premulArgb ushr 24) and 0xFF
        if (a == 0) return 0
        if (a == 255) return premulArgb
        val halfA = a ushr 1
        val r = ((((premulArgb ushr 16) and 0xFF) * 255 + halfA) / a).coerceIn(0, 255)
        val g = ((((premulArgb ushr 8) and 0xFF) * 255 + halfA) / a).coerceIn(0, 255)
        val b = (((premulArgb and 0xFF) * 255 + halfA) / a).coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Converts straight (unpremultiplied) A, R, G, B channels (0..255) to a premultiplied ARGB_8888 pixel.
     */
    fun premultiplyPixel(a: Int, r: Int, g: Int, b: Int): Int {
        val aa = a and 0xFF
        if (aa == 0) return 0
        val rr = r and 0xFF
        val gg = g and 0xFF
        val bb = b and 0xFF
        if (aa == 255) return (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
        val pr = (rr * aa + 127) / 255
        val pg = (gg * aa + 127) / 255
        val pb = (bb * aa + 127) / 255
        return (aa shl 24) or (pr shl 16) or (pg shl 8) or pb
    }

    /**
     * Converts a straight (unpremultiplied) ARGB_8888 pixel to premultiplied ARGB_8888.
     */
    fun premultiplyPixel(straightArgb: Int): Int = premultiplyPixel(
        a = (straightArgb ushr 24) and 0xFF,
        r = (straightArgb ushr 16) and 0xFF,
        g = (straightArgb ushr 8) and 0xFF,
        b = straightArgb and 0xFF,
    )

    /**
     * Encodes a single scanline using Apple/Adobe PackBits RLE compression.
     */
    fun encodePackBits(input: ByteArray, offset: Int = 0, length: Int = input.size - offset): ByteArray {
        if (length <= 0) return ByteArray(0)
        val end = offset + length
        val out = ByteArrayOutputStream(length + (length / 128) + 2)
        var i = offset
        while (i < end) {
            // Check for a repeat run of >= 3 identical bytes (or 2 at the very start of a chunk)
            var runLen = 1
            val current = input[i]
            while (i + runLen < end && runLen < 128 && input[i + runLen] == current) {
                runLen++
            }
            if (runLen >= 3) {
                out.write((1 - runLen) and 0xFF)
                out.write(current.toInt() and 0xFF)
                i += runLen
            } else {
                val litStart = i
                var litLen = 0
                while (i < end && litLen < 128) {
                    // Look ahead for a repeat run of >= 3 bytes; if found, break literal run
                    if (i + 2 < end && input[i] == input[i + 1] && input[i] == input[i + 2]) {
                        break
                    }
                    i++
                    litLen++
                }
                if (litLen > 0) {
                    out.write((litLen - 1) and 0xFF)
                    out.write(input, litStart, litLen)
                }
            }
        }
        return out.toByteArray()
    }

    /**
     * Decodes a PackBits RLE compressed buffer into a byte array of [expectedSize].
     */
    fun decodePackBits(
        input: ByteArray,
        offset: Int = 0,
        length: Int = input.size - offset,
        expectedSize: Int,
    ): ByteArray {
        val out = ByteArray(expectedSize.coerceAtLeast(0))
        if (expectedSize <= 0 || length <= 0) return out
        val end = min(input.size, offset + length)
        var src = offset
        var dst = 0
        while (src < end && dst < expectedSize) {
            val header = input[src++].toInt() // signed byte -128..127
            when {
                header in 0..127 -> {
                    val count = header + 1
                    val avail = min(count, min(end - src, expectedSize - dst))
                    System.arraycopy(input, src, out, dst, avail)
                    src += count
                    dst += avail
                }
                header in -127..-1 -> {
                    val count = 1 - header
                    if (src >= end) break
                    val value = input[src++]
                    val toWrite = min(count, expectedSize - dst)
                    for (k in 0 until toWrite) {
                        out[dst++] = value
                    }
                }
                else -> {
                    // -128 is a no-op in PackBits
                }
            }
        }
        return out
    }

    /**
     * Writes an Android multi-layer Jottix project to a valid Adobe Photoshop `.psd` stream.
     */
    fun writePsd(
        output: OutputStream,
        metadata: ProjectMetadata,
        layerBitmaps: Map<String, Bitmap>,
        compositeBitmap: Bitmap,
    ) {
        val docW = metadata.width.coerceAtLeast(1)
        val docH = metadata.height.coerceAtLeast(1)

        val rawLayers = metadata.layers.map { layer ->
            val bmp = layerBitmaps[layer.id]
            val pixels = if (bmp != null) {
                extractPremulArgbFromBitmap(bmp, docW, docH)
            } else {
                IntArray(docW * docH)
            }
            PsdRawLayer(
                name = layer.name,
                opacity = layer.opacity.coerceIn(0f, 1f),
                blendMode = layer.blendMode,
                isVisible = layer.isVisible,
                left = 0,
                top = 0,
                width = docW,
                height = docH,
                premulArgbPixels = pixels,
            )
        }

        val compositePixels = extractPremulArgbFromBitmap(compositeBitmap, docW, docH)
        val rawDoc = PsdRawDocument(
            width = docW,
            height = docH,
            dpi = metadata.dpi.coerceIn(1, 2400),
            layers = rawLayers,
            compositePremulArgb = compositePixels,
        )
        writePsdRaw(output, rawDoc)
    }

    /**
     * Reads an Adobe Photoshop `.psd` stream into a [PsdDocument] with full-canvas premultiplied ARGB_8888 Bitmaps.
     */
    fun readPsd(input: InputStream): PsdDocument {
        val rawDoc = readPsdRaw(input)
        val layers = rawDoc.layers.map { rawLayer ->
            PsdLayerData(
                name = rawLayer.name,
                opacity = rawLayer.opacity,
                blendMode = rawLayer.blendMode,
                isVisible = rawLayer.isVisible,
                left = rawLayer.left,
                top = rawLayer.top,
                bitmap = createPremulBitmap(rawDoc.width, rawDoc.height, rawLayer.premulArgbPixels),
            )
        }
        val compositeBmp = rawDoc.compositePremulArgb?.let {
            createPremulBitmap(rawDoc.width, rawDoc.height, it)
        }
        return PsdDocument(
            width = rawDoc.width,
            height = rawDoc.height,
            dpi = rawDoc.dpi,
            layers = layers,
            compositeBitmap = compositeBmp,
        )
    }

    /**
     * Pure-JVM PSD writer operating on premultiplied ARGB_8888 pixel arrays.
     */
    fun writePsdRaw(output: OutputStream, document: PsdRawDocument) {
        val width = document.width.coerceAtLeast(1)
        val height = document.height.coerceAtLeast(1)
        val dpi = document.dpi.coerceIn(1, 2400)
        val dos = DataOutputStream(BufferedOutputStream(output))

        // 1. File Header (26 bytes)
        dos.writeBytes(PSD_SIGNATURE)
        dos.writeShort(PSD_VERSION_1)
        dos.write(ByteArray(6)) // reserved
        dos.writeShort(4) // 4 channels: R, G, B, A
        dos.writeInt(height)
        dos.writeInt(width)
        dos.writeShort(PSD_DEPTH_8)
        dos.writeShort(PSD_COLOR_MODE_RGB)

        // 2. Color Mode Data Section (empty for RGB)
        dos.writeInt(0)

        // 3. Image Resources Section (0x03ED ResolutionInfo)
        val imageResources = buildResolutionResourceBlock(dpi)
        dos.writeInt(imageResources.size)
        dos.write(imageResources)

        // 4. Layer and Mask Information Section
        if (document.layers.isEmpty()) {
            dos.writeInt(0)
        } else {
            val layerAndMaskBytes = buildLayerAndMaskSection(document.layers)
            dos.writeInt(layerAndMaskBytes.size)
            dos.write(layerAndMaskBytes)
        }

        // 5. Merged Image Data Section (RLE PackBits, planar R, G, B, A)
        val composite = document.compositePremulArgb ?: IntArray(width * height)
        writeMergedImageDataRle(dos, width, height, composite)

        dos.flush()
    }

    /**
     * Pure-JVM PSD reader producing premultiplied ARGB_8888 full-canvas pixel arrays.
     */
    fun readPsdRaw(input: InputStream): PsdRawDocument {
        val dis = DataInputStream(BufferedInputStream(input))

        // 1. File Header (26 bytes)
        val sig = readAscii(dis, 4)
        require(sig == PSD_SIGNATURE) { "Invalid PSD signature: '$sig' (expected '$PSD_SIGNATURE')" }
        val version = dis.readUnsignedShort()
        require(version == PSD_VERSION_1) { "Unsupported PSD version: $version (only v1 is supported)" }
        skipFully(dis, 6) // reserved
        val numChannels = dis.readUnsignedShort()
        require(numChannels >= 3) { "Unsupported PSD channel count: $numChannels" }
        val height = dis.readInt()
        val width = dis.readInt()
        require(width in 1..30000 && height in 1..30000) { "Invalid PSD dimensions: ${width}x$height" }
        val depth = dis.readUnsignedShort()
        require(depth == PSD_DEPTH_8) { "Unsupported PSD bit depth: $depth (only 8-bit is supported)" }
        val colorMode = dis.readUnsignedShort()
        require(colorMode == PSD_COLOR_MODE_RGB) { "Unsupported PSD color mode: $colorMode (only RGB=3 is supported)" }

        // 2. Color Mode Data Section
        val colorModeLen = dis.readInt().toLong() and 0xFFFFFFFFL
        skipFully(dis, colorModeLen)

        // 3. Image Resources Section
        val imageResourcesLen = dis.readInt().toLong() and 0xFFFFFFFFL
        val dpi = parseImageResourcesForDpi(dis, imageResourcesLen)

        // 4. Layer and Mask Information Section
        val layerAndMaskLen = dis.readInt().toLong() and 0xFFFFFFFFL
        val parsedLayers = if (layerAndMaskLen > 0L) {
            parseLayerAndMaskSection(dis, layerAndMaskLen, width, height)
        } else {
            emptyList()
        }

        // 5. Merged Image Data Section
        val compositePixels = readMergedImageData(dis, width, height, numChannels)

        // Fallback: if PSD had 0 layers, expose merged composite as a single layer
        val finalLayers = if (parsedLayers.isEmpty() && compositePixels != null) {
            listOf(
                PsdRawLayer(
                    name = "Background",
                    opacity = 1f,
                    blendMode = BlendMode.NORMAL,
                    isVisible = true,
                    left = 0,
                    top = 0,
                    width = width,
                    height = height,
                    premulArgbPixels = compositePixels.copyOf(),
                )
            )
        } else {
            parsedLayers
        }

        return PsdRawDocument(
            width = width,
            height = height,
            dpi = dpi,
            layers = finalLayers,
            compositePremulArgb = compositePixels,
        )
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Writer helpers
    // ──────────────────────────────────────────────────────────────────────────

    private fun buildResolutionResourceBlock(dpi: Int): ByteArray {
        val baos = ByteArrayOutputStream(32)
        val out = DataOutputStream(baos)
        out.writeBytes(RESOURCE_SIGNATURE)
        out.writeShort(RESOURCE_ID_RESOLUTION)
        // Empty Pascal string padded to even length = 2 bytes
        out.writeByte(0)
        out.writeByte(0)
        // ResolutionInfo data size = 16 bytes
        out.writeInt(16)
        val fixedDpi = dpi shl 16 // 16.16 fixed point
        out.writeInt(fixedDpi) // hRes
        out.writeShort(1) // hResUnit: pixels per inch
        out.writeShort(1) // widthUnit: inches
        out.writeInt(fixedDpi) // vRes
        out.writeShort(1) // vResUnit: pixels per inch
        out.writeShort(1) // heightUnit: inches
        out.flush()
        return baos.toByteArray()
    }

    private data class EncodedChannel(
        val id: Int,
        val dataWithCompressionHeader: ByteArray,
    )

    private fun buildLayerAndMaskSection(layers: List<PsdRawLayer>): ByteArray {
        // Pre-encode all channels for all layers so we know exact lengths for Layer Records
        val encodedChannelsPerLayer = layers.map { layer ->
            encodeLayerChannelsRle(layer)
        }

        val layerInfoBaos = ByteArrayOutputStream()
        val layerInfoOut = DataOutputStream(layerInfoBaos)

        // Layer count (signed 16-bit)
        layerInfoOut.writeShort(layers.size)

        // Layer Records
        for (i in layers.indices) {
            val layer = layers[i]
            val channels = encodedChannelsPerLayer[i]
            val top = layer.top
            val left = layer.left
            val bottom = top + layer.height
            val right = left + layer.width

            layerInfoOut.writeInt(top)
            layerInfoOut.writeInt(left)
            layerInfoOut.writeInt(bottom)
            layerInfoOut.writeInt(right)

            // Channel count and info
            layerInfoOut.writeShort(channels.size)
            for (ch in channels) {
                layerInfoOut.writeShort(ch.id)
                layerInfoOut.writeInt(ch.dataWithCompressionHeader.size)
            }

            // Blend mode signature & 4-char key
            layerInfoOut.writeBytes(RESOURCE_SIGNATURE)
            val keyBytes = layer.blendMode.psdKey.padEnd(4, ' ').substring(0, 4).toByteArray(Charsets.US_ASCII)
            layerInfoOut.write(keyBytes)

            // Opacity (0..255)
            val opacityByte = (layer.opacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            layerInfoOut.writeByte(opacityByte)

            // Clipping (0 = base)
            layerInfoOut.writeByte(0)

            // Flags: bit 1 (0x02) = 1 means hidden, 0 means visible
            val flags = if (layer.isVisible) 0x00 else 0x02
            layerInfoOut.writeByte(flags)

            // Filler
            layerInfoOut.writeByte(0)

            // Extra Data Field
            val extraBytes = buildLayerExtraData(layer.name)
            layerInfoOut.writeInt(extraBytes.size)
            layerInfoOut.write(extraBytes)
        }

        // Channel Image Data
        for (channels in encodedChannelsPerLayer) {
            for (ch in channels) {
                layerInfoOut.write(ch.dataWithCompressionHeader)
            }
        }

        // Pad Layer Info to even byte length
        if (layerInfoBaos.size() % 2 != 0) {
            layerInfoOut.writeByte(0)
        }
        layerInfoOut.flush()
        val layerInfoBytes = layerInfoBaos.toByteArray()

        // Wrap in Layer & Mask Info section: [layerInfoLen][layerInfoBytes][globalLayerMaskLen=0]
        val sectionBaos = ByteArrayOutputStream(layerInfoBytes.size + 8)
        val sectionOut = DataOutputStream(sectionBaos)
        sectionOut.writeInt(layerInfoBytes.size)
        sectionOut.write(layerInfoBytes)
        sectionOut.writeInt(0) // Global layer mask info length = 0
        sectionOut.flush()
        return sectionBaos.toByteArray()
    }

    private fun buildLayerExtraData(name: String): ByteArray {
        val baos = ByteArrayOutputStream()
        val out = DataOutputStream(baos)

        // Layer mask data length = 0
        out.writeInt(0)
        // Layer blending ranges length = 0
        out.writeInt(0)

        // Pascal string layer name padded to a multiple of 4 bytes (including the length byte)
        val asciiName = name.map { ch -> if (ch.code in 0x20..0x7E) ch else '?' }
            .joinToString("")
            .take(255)
            .toByteArray(Charsets.US_ASCII)
        out.writeByte(asciiName.size)
        out.write(asciiName)
        val pascalTotal = 1 + asciiName.size
        val pad = (4 - (pascalTotal % 4)) % 4
        for (p in 0 until pad) out.writeByte(0)

        // Additional Layer Information: 'luni' Unicode layer name
        val utf16Chars = name.toCharArray()
        val luniDataLen = 4 + utf16Chars.size * 2
        out.writeBytes(RESOURCE_SIGNATURE)
        out.writeBytes("luni")
        out.writeInt(luniDataLen)
        out.writeInt(utf16Chars.size)
        for (c in utf16Chars) {
            out.writeShort(c.code)
        }
        // luniDataLen is always even (4 + 2*N)

        out.flush()
        return baos.toByteArray()
    }

    private fun encodeLayerChannelsRle(layer: PsdRawLayer): List<EncodedChannel> {
        val w = layer.width.coerceAtLeast(0)
        val h = layer.height.coerceAtLeast(0)
        val pixelCount = w * h

        val alphaPlane = ByteArray(pixelCount)
        val redPlane = ByteArray(pixelCount)
        val greenPlane = ByteArray(pixelCount)
        val bluePlane = ByteArray(pixelCount)

        val pixels = layer.premulArgbPixels
        val limit = min(pixelCount, pixels.size)
        for (i in 0 until limit) {
            val straight = unpremultiplyPixel(pixels[i])
            alphaPlane[i] = ((straight ushr 24) and 0xFF).toByte()
            redPlane[i] = ((straight ushr 16) and 0xFF).toByte()
            greenPlane[i] = ((straight ushr 8) and 0xFF).toByte()
            bluePlane[i] = (straight and 0xFF).toByte()
        }

        return listOf(
            EncodedChannel(CHANNEL_ALPHA, encodeSingleChannelRle(alphaPlane, w, h)),
            EncodedChannel(CHANNEL_RED, encodeSingleChannelRle(redPlane, w, h)),
            EncodedChannel(CHANNEL_GREEN, encodeSingleChannelRle(greenPlane, w, h)),
            EncodedChannel(CHANNEL_BLUE, encodeSingleChannelRle(bluePlane, w, h)),
        )
    }

    private fun encodeSingleChannelRle(plane: ByteArray, width: Int, height: Int): ByteArray {
        val baos = ByteArrayOutputStream()
        val out = DataOutputStream(baos)
        out.writeShort(COMPRESSION_RLE)
        if (width > 0 && height > 0) {
            val encodedRows = Array(height) { row ->
                encodePackBits(plane, row * width, width)
            }
            for (rowBytes in encodedRows) {
                out.writeShort(rowBytes.size)
            }
            for (rowBytes in encodedRows) {
                out.write(rowBytes)
            }
        }
        out.flush()
        return baos.toByteArray()
    }

    private fun writeMergedImageDataRle(
        dos: DataOutputStream,
        width: Int,
        height: Int,
        compositePremulArgb: IntArray,
    ) {
        val pixelCount = width * height
        val rPlane = ByteArray(pixelCount)
        val gPlane = ByteArray(pixelCount)
        val bPlane = ByteArray(pixelCount)
        val aPlane = ByteArray(pixelCount)

        val limit = min(pixelCount, compositePremulArgb.size)
        for (i in 0 until limit) {
            val straight = unpremultiplyPixel(compositePremulArgb[i])
            aPlane[i] = ((straight ushr 24) and 0xFF).toByte()
            rPlane[i] = ((straight ushr 16) and 0xFF).toByte()
            gPlane[i] = ((straight ushr 8) and 0xFF).toByte()
            bPlane[i] = (straight and 0xFF).toByte()
        }

        val planes = arrayOf(rPlane, gPlane, bPlane, aPlane)
        val encodedChannels = Array(4) { ch ->
            Array(height) { row ->
                encodePackBits(planes[ch], row * width, width)
            }
        }

        // Single compression header for merged image data
        dos.writeShort(COMPRESSION_RLE)
        // All scanline byte counts for all channels first
        for (ch in 0 until 4) {
            for (row in 0 until height) {
                dos.writeShort(encodedChannels[ch][row].size)
            }
        }
        // Followed by all compressed scanline data
        for (ch in 0 until 4) {
            for (row in 0 until height) {
                dos.write(encodedChannels[ch][row])
            }
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Reader helpers
    // ──────────────────────────────────────────────────────────────────────────

    private fun parseImageResourcesForDpi(dis: DataInputStream, sectionLength: Long): Int {
        var dpi = 300
        var remaining = sectionLength
        while (remaining >= 12L) {
            val sig = readAscii(dis, 4)
            remaining -= 4
            if (sig != RESOURCE_SIGNATURE) {
                skipFully(dis, remaining)
                return dpi
            }
            val resourceId = dis.readUnsignedShort()
            remaining -= 2

            // Pascal string name padded to even total length
            val nameLen = dis.readUnsignedByte()
            remaining -= 1
            val nameBytesToSkip = nameLen + if ((1 + nameLen) % 2 != 0) 1 else 0
            if (nameBytesToSkip > remaining) {
                skipFully(dis, remaining)
                return dpi
            }
            skipFully(dis, nameBytesToSkip.toLong())
            remaining -= nameBytesToSkip

            if (remaining < 4L) {
                skipFully(dis, remaining)
                return dpi
            }
            val dataLen = dis.readInt().toLong() and 0xFFFFFFFFL
            remaining -= 4
            val paddedDataLen = if (dataLen % 2L != 0L) dataLen + 1L else dataLen
            if (paddedDataLen > remaining) {
                skipFully(dis, remaining)
                return dpi
            }

            if (resourceId == RESOURCE_ID_RESOLUTION && dataLen >= 16L) {
                val hResFixed = dis.readInt()
                val hResUnit = dis.readUnsignedShort()
                val rawDpi = hResFixed.toDouble() / 65536.0
                val ppi = if (hResUnit == 2) rawDpi * 2.54 else rawDpi
                val rounded = ppi.roundToInt()
                if (rounded in 1..2400) dpi = rounded
                skipFully(dis, paddedDataLen - 6L)
            } else {
                skipFully(dis, paddedDataLen)
            }
            remaining -= paddedDataLen
        }
        if (remaining > 0L) skipFully(dis, remaining)
        return dpi
    }

    private data class ParsedChannelInfo(val id: Int, val length: Int)

    private data class ParsedLayerRecord(
        val top: Int,
        val left: Int,
        val bottom: Int,
        val right: Int,
        val channels: List<ParsedChannelInfo>,
        val blendMode: BlendMode,
        val opacity: Float,
        val isVisible: Boolean,
        val name: String,
    )

    private fun parseLayerAndMaskSection(
        dis: DataInputStream,
        sectionLength: Long,
        docWidth: Int,
        docHeight: Int,
    ): List<PsdRawLayer> {
        // Read entire section into memory-bounded byte array or track exact consumed bytes
        val sectionBytes = ByteArray(sectionLength.toInt())
        dis.readFully(sectionBytes)
        val buf = ByteBuffer.wrap(sectionBytes)

        if (buf.remaining() < 4) return emptyList()
        val layerInfoLen = buf.int.toLong() and 0xFFFFFFFFL
        if (layerInfoLen == 0L || buf.remaining() < 2) return emptyList()

        val layerInfoEnd = min(sectionBytes.size, buf.position() + layerInfoLen.toInt())
        val rawLayerCount = buf.short.toInt()
        val layerCount = abs(rawLayerCount)
        if (layerCount == 0) return emptyList()

        val records = ArrayList<ParsedLayerRecord>(layerCount)
        for (i in 0 until layerCount) {
            if (buf.position() + 18 > layerInfoEnd) break
            val top = buf.int
            val left = buf.int
            val bottom = buf.int
            val right = buf.int
            val numChannels = buf.short.toInt() and 0xFFFF
            val channels = ArrayList<ParsedChannelInfo>(numChannels)
            for (c in 0 until numChannels) {
                val chId = buf.short.toInt()
                val chLen = buf.int
                channels.add(ParsedChannelInfo(chId, chLen))
            }

            val blendSig = readAsciiFromBuffer(buf, 4)
            require(blendSig == RESOURCE_SIGNATURE) { "Invalid layer blend signature: '$blendSig'" }
            val blendKey = readAsciiFromBuffer(buf, 4)
            val blendMode = BlendMode.fromPsdKey(blendKey)
            val opacity = (buf.get().toInt() and 0xFF) / 255f
            buf.get() // clipping
            val flags = buf.get().toInt() and 0xFF
            val isVisible = (flags and 0x02) == 0
            buf.get() // filler

            val extraLen = buf.int
            val extraEnd = min(layerInfoEnd, buf.position() + extraLen)

            // Skip layer mask data
            if (buf.position() + 4 <= extraEnd) {
                val maskLen = buf.int
                buf.position(min(extraEnd, buf.position() + maskLen))
            }
            // Skip blending ranges data
            if (buf.position() + 4 <= extraEnd) {
                val rangesLen = buf.int
                buf.position(min(extraEnd, buf.position() + rangesLen))
            }
            // Pascal string name padded to multiple of 4 bytes
            var layerName = "Layer ${i + 1}"
            if (buf.position() < extraEnd) {
                val nameLen = buf.get().toInt() and 0xFF
                val safeNameLen = min(nameLen, extraEnd - buf.position())
                val nameBytes = ByteArray(safeNameLen)
                buf.get(nameBytes)
                val decoded = String(nameBytes, Charsets.ISO_8859_1)
                layerName = decoded
                val pascalTotal = 1 + nameLen
                val pad = (4 - (pascalTotal % 4)) % 4
                buf.position(min(extraEnd, buf.position() + pad))
            }

            // Parse Additional Layer Information blocks (look for 'luni' Unicode name)
            while (buf.position() + 12 <= extraEnd) {
                val addSig = readAsciiFromBuffer(buf, 4)
                if (addSig != RESOURCE_SIGNATURE && addSig != RESOURCE_SIGNATURE_64) break
                val addKey = readAsciiFromBuffer(buf, 4)
                val addLen = buf.int
                if (addLen < 0) break
                val blockEnd = min(extraEnd, buf.position() + addLen)
                if (addKey == "luni" && addLen >= 4) {
                    val charCount = buf.int
                    val availableChars = min(charCount, (blockEnd - buf.position()) / 2)
                    if (availableChars >= 0) {
                        val chars = CharArray(availableChars) { buf.short.toInt().toChar() }
                        val unicodeName = String(chars).trimEnd('\u0000')
                        layerName = unicodeName
                    }
                }
                val paddedEnd = if (addLen % 2 != 0 && blockEnd < extraEnd) blockEnd + 1 else blockEnd
                buf.position(min(extraEnd, paddedEnd))
            }

            buf.position(extraEnd)
            records.add(
                ParsedLayerRecord(
                    top = top,
                    left = left,
                    bottom = bottom,
                    right = right,
                    channels = channels,
                    blendMode = blendMode,
                    opacity = opacity,
                    isVisible = isVisible,
                    name = layerName,
                )
            )
        }

        // Decode Channel Image Data for each layer and place onto full canvas
        val layers = ArrayList<PsdRawLayer>(records.size)
        for (rec in records) {
            val layerW = (rec.right - rec.left).coerceAtLeast(0)
            val layerH = (rec.bottom - rec.top).coerceAtLeast(0)

            var alphaPlane: ByteArray? = null
            var redPlane: ByteArray? = null
            var greenPlane: ByteArray? = null
            var bluePlane: ByteArray? = null

            for (ch in rec.channels) {
                val chStart = buf.position()
                val chEnd = min(sectionBytes.size, chStart + ch.length)
                if (layerW > 0 && layerH > 0 && ch.length >= 2 &&
                    (ch.id == CHANNEL_ALPHA || ch.id == CHANNEL_RED || ch.id == CHANNEL_GREEN || ch.id == CHANNEL_BLUE)
                ) {
                    val decoded = decodeChannelPlane(sectionBytes, chStart, chEnd - chStart, layerW, layerH)
                    when (ch.id) {
                        CHANNEL_ALPHA -> alphaPlane = decoded
                        CHANNEL_RED -> redPlane = decoded
                        CHANNEL_GREEN -> greenPlane = decoded
                        CHANNEL_BLUE -> bluePlane = decoded
                    }
                }
                buf.position(chEnd)
            }

            // Composite layer rectangle onto full-canvas premultiplied ARGB array
            val canvasPixels = IntArray(docWidth * docHeight)
            if (layerW > 0 && layerH > 0) {
                for (y in 0 until layerH) {
                    val dstY = rec.top + y
                    if (dstY !in 0 until docHeight) continue
                    val srcRow = y * layerW
                    val dstRow = dstY * docWidth
                    for (x in 0 until layerW) {
                        val dstX = rec.left + x
                        if (dstX !in 0 until docWidth) continue
                        val srcIdx = srcRow + x
                        val a = alphaPlane?.get(srcIdx)?.toInt()?.and(0xFF) ?: 255
                        val r = redPlane?.get(srcIdx)?.toInt()?.and(0xFF) ?: 0
                        val g = greenPlane?.get(srcIdx)?.toInt()?.and(0xFF) ?: 0
                        val b = bluePlane?.get(srcIdx)?.toInt()?.and(0xFF) ?: 0
                        canvasPixels[dstRow + dstX] = premultiplyPixel(a, r, g, b)
                    }
                }
            }

            layers.add(
                PsdRawLayer(
                    name = rec.name,
                    opacity = rec.opacity,
                    blendMode = rec.blendMode,
                    isVisible = rec.isVisible,
                    left = rec.left,
                    top = rec.top,
                    width = docWidth,
                    height = docHeight,
                    premulArgbPixels = canvasPixels,
                )
            )
        }

        return layers
    }

    private fun decodeChannelPlane(
        data: ByteArray,
        offset: Int,
        length: Int,
        width: Int,
        height: Int,
    ): ByteArray {
        val totalPixels = width * height
        if (length < 2 || totalPixels <= 0) return ByteArray(totalPixels)
        val compression = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
        return when (compression) {
            COMPRESSION_RAW -> {
                val out = ByteArray(totalPixels)
                val avail = min(totalPixels, length - 2)
                if (avail > 0) System.arraycopy(data, offset + 2, out, 0, avail)
                out
            }
            COMPRESSION_RLE -> {
                val out = ByteArray(totalPixels)
                val headerSize = 2 + height * 2
                if (length < headerSize) return out
                val rowLengths = IntArray(height) { row ->
                    val idx = offset + 2 + row * 2
                    ((data[idx].toInt() and 0xFF) shl 8) or (data[idx + 1].toInt() and 0xFF)
                }
                var cursor = offset + headerSize
                val end = offset + length
                for (row in 0 until height) {
                    val rowLen = rowLengths[row]
                    if (cursor >= end) break
                    val safeLen = min(rowLen, end - cursor)
                    val decodedRow = decodePackBits(data, cursor, safeLen, width)
                    System.arraycopy(decodedRow, 0, out, row * width, width)
                    cursor += safeLen
                }
                out
            }
            else -> ByteArray(totalPixels)
        }
    }

    private fun readMergedImageData(
        dis: DataInputStream,
        width: Int,
        height: Int,
        numChannels: Int,
    ): IntArray? {
        val compression = try {
            dis.readUnsignedShort()
        } catch (_: EOFException) {
            return null
        }

        val pixelCount = width * height
        val planes = Array(numChannels) { ByteArray(pixelCount) }

        when (compression) {
            COMPRESSION_RAW -> {
                for (ch in 0 until numChannels) {
                    dis.readFully(planes[ch])
                }
            }
            COMPRESSION_RLE -> {
                val totalScanlines = numChannels * height
                val rowLengths = IntArray(totalScanlines) { dis.readUnsignedShort() }
                var lineIdx = 0
                for (ch in 0 until numChannels) {
                    val plane = planes[ch]
                    for (row in 0 until height) {
                        val rowLen = rowLengths[lineIdx++]
                        val compressed = ByteArray(rowLen)
                        dis.readFully(compressed)
                        val decodedRow = decodePackBits(compressed, 0, rowLen, width)
                        System.arraycopy(decodedRow, 0, plane, row * width, width)
                    }
                }
            }
            else -> return null
        }

        val rPlane = planes[0]
        val gPlane = planes[1]
        val bPlane = planes[2]
        val aPlane = if (numChannels >= 4) planes[3] else null

        val out = IntArray(pixelCount)
        for (i in 0 until pixelCount) {
            val a = aPlane?.get(i)?.toInt()?.and(0xFF) ?: 255
            val r = rPlane[i].toInt() and 0xFF
            val g = gPlane[i].toInt() and 0xFF
            val b = bPlane[i].toInt() and 0xFF
            out[i] = premultiplyPixel(a, r, g, b)
        }
        return out
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Android Bitmap <-> Premultiplied ARGB_8888 IntArray bridges
    // ──────────────────────────────────────────────────────────────────────────

    private fun extractPremulArgbFromBitmap(bitmap: Bitmap, targetWidth: Int, targetHeight: Int): IntArray {
        val source = if (bitmap.width != targetWidth || bitmap.height != targetHeight) {
            Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        } else {
            bitmap
        }
        val rgbaBmp = if (source.config != Bitmap.Config.ARGB_8888) {
            source.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            source
        }
        try {
            val pixelCount = targetWidth * targetHeight
            val byteBuf = ByteBuffer.allocate(pixelCount * 4)
            rgbaBmp.copyPixelsToBuffer(byteBuf)
            val bytes = byteBuf.array()
            val isPremul = rgbaBmp.isPremultiplied
            val out = IntArray(pixelCount)
            var bi = 0
            for (i in 0 until pixelCount) {
                val r = bytes[bi++].toInt() and 0xFF
                val g = bytes[bi++].toInt() and 0xFF
                val b = bytes[bi++].toInt() and 0xFF
                val a = bytes[bi++].toInt() and 0xFF
                out[i] = if (isPremul) {
                    (a shl 24) or (r shl 16) or (g shl 8) or b
                } else {
                    premultiplyPixel(a, r, g, b)
                }
            }
            return out
        } finally {
            if (rgbaBmp !== source) rgbaBmp.recycle()
            if (source !== bitmap) source.recycle()
        }
    }

    private fun createPremulBitmap(width: Int, height: Int, premulArgbPixels: IntArray): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixelCount = width * height
        val bytes = ByteArray(pixelCount * 4)
        var bi = 0
        val limit = min(pixelCount, premulArgbPixels.size)
        for (i in 0 until limit) {
            val p = premulArgbPixels[i]
            bytes[bi++] = ((p ushr 16) and 0xFF).toByte() // R
            bytes[bi++] = ((p ushr 8) and 0xFF).toByte()  // G
            bytes[bi++] = (p and 0xFF).toByte()           // B
            bytes[bi++] = ((p ushr 24) and 0xFF).toByte() // A
        }
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
        return bmp
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Stream & ByteBuffer utilities
    // ──────────────────────────────────────────────────────────────────────────

    private fun readAscii(dis: DataInputStream, length: Int): String {
        val bytes = ByteArray(length)
        dis.readFully(bytes)
        return String(bytes, Charsets.US_ASCII)
    }

    private fun readAsciiFromBuffer(buf: ByteBuffer, length: Int): String {
        val bytes = ByteArray(length)
        buf.get(bytes)
        return String(bytes, Charsets.US_ASCII)
    }

    private fun skipFully(dis: DataInputStream, count: Long) {
        var remaining = count
        while (remaining > 0L) {
            val skipped = dis.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                // Fallback read 1 byte to detect EOF vs skip returning 0
                val b = dis.read()
                if (b < 0) throw EOFException("Unexpected EOF while skipping $remaining bytes")
                remaining -= 1L
            }
        }
    }
}
