package com.jottix.app.engine.fill

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Output of a successful [FloodFillEngine.floodFill] operation.
 *
 * Orientation contract (matches `GlLayerTexture.writeSubRegionGlOrder` and `UndoHistoryManager`):
 * - [x], [y] are canvas-space top-down coordinates (`0 <= x < canvasWidth`, `0 <= y < canvasHeight`).
 * - [width], [height] are the dirty bounding box dimensions (`>= 1`).
 * - [patchedRegionRgba] and [beforeRegionRgba] are premultiplied RGBA8 byte arrays of length
 *   `width * height * 4` stored in **OpenGL bottom-up row order**, ready directly for
 *   `glTexSubImage2D` / `GlLayerTexture.writeSubRegionGlOrder` and Undo patch recording.
 */
data class FloodFillResult(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val patchedRegionRgba: ByteArray,
    val beforeRegionRgba: ByteArray,
    val filledPixelCount: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FloodFillResult) return false
        return x == other.x &&
            y == other.y &&
            width == other.width &&
            height == other.height &&
            filledPixelCount == other.filledPixelCount &&
            patchedRegionRgba.contentEquals(other.patchedRegionRgba) &&
            beforeRegionRgba.contentEquals(other.beforeRegionRgba)
    }

    override fun hashCode(): Int {
        var result = x
        result = 31 * result + y
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + filledPixelCount
        result = 31 * result + patchedRegionRgba.contentHashCode()
        result = 31 * result + beforeRegionRgba.contentHashCode()
        return result
    }
}

/**
 * Fast non-recursive scanline flood fill operating on premultiplied RGBA8 pixel buffers.
 *
 * Features:
 * - Zero recursion (primitive growable [IntArray] stack — safe for 4K+ canvases)
 * - Supports both GL bottom-up (`glBottomUp = true`) and Android top-down (`glBottomUp = false`)
 *   input buffers, always emitting GL bottom-up dirty region patches ready for `glTexSubImage2D`
 * - Supports separate Reference Layer (`referenceRgba`) line-art containment
 * - Supports 1px anti-aliased edge expansion using premultiplied DST_OVER compositing so line art
 *   fills cleanly without white/transparent halos while preserving crisp opaque walls
 * - Pure function: never mutates [targetRgba] or [referenceRgba]
 */
object FloodFillEngine {

    private const val MASK_EMPTY: Byte = 0
    private const val MASK_CORE: Byte = 1
    private const val MASK_AA_EDGE: Byte = 2

    private class IntPairStack(initialPairs: Int = 2048) {
        private var data = IntArray(initialPairs * 2)
        private var top = 0

        val isNotEmpty: Boolean get() = top > 0

        fun push(x: Int, y: Int) {
            if (top + 2 > data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[top++] = x
            data[top++] = y
        }

        fun popY(): Int = data[--top]
        fun popX(): Int = data[--top]
    }

    /**
     * Executes a non-recursive scanline flood fill starting at canvas top-down coordinate
     * ([startX], [startY]).
     *
     * @param targetRgba Target layer premultiplied RGBA8 pixels (`width * height * 4` bytes).
     * @param referenceRgba Optional Reference Layer premultiplied RGBA8 pixels used for boundary
     *   detection while writing fills into [targetRgba]. If null, [targetRgba] is sampled directly.
     * @param width Canvas width in pixels.
     * @param height Canvas height in pixels.
     * @param startX Seed X coordinate in canvas top-down space (`0 until width`).
     * @param startY Seed Y coordinate in canvas top-down space (`0 until height`).
     * @param fillColorArgb Straight ARGB Int fill color (`0xAARRGGBB`).
     * @param tolerance Normalized color matching tolerance in `[0f, 1f]`.
     * @param glBottomUp True if [targetRgba]/[referenceRgba] use OpenGL bottom-up row order;
     *   false if top-down row order.
     * @param expandAntiAliasedEdge True to expand fill 1px into anti-aliased line fringes via
     *   DST_OVER / soft edge blending to eliminate white halos.
     * @return [FloodFillResult] containing the minimal dirty rectangle and GL-ordered after/before
     *   regions, or `null` if coordinates are invalid or zero pixels changed.
     */
    fun floodFill(
        targetRgba: ByteArray,
        referenceRgba: ByteArray?,
        width: Int,
        height: Int,
        startX: Int,
        startY: Int,
        fillColorArgb: Int,
        tolerance: Float,
        glBottomUp: Boolean = true,
        expandAntiAliasedEdge: Boolean = true,
    ): FloodFillResult? {
        if (width <= 0 || height <= 0) return null
        val pixelCount = width.toLong() * height.toLong()
        if (pixelCount > Int.MAX_VALUE / 4L) return null
        val requiredBytes = (pixelCount * 4L).toInt()
        if (targetRgba.size < requiredBytes) return null
        if (referenceRgba != null && referenceRgba.size < requiredBytes) return null
        if (startX !in 0 until width || startY !in 0 until height) return null

        val source = referenceRgba ?: targetRgba
        val hasReference = referenceRgba != null

        // Convert straight ARGB fill color to premultiplied RGBA8
        val fillA = (fillColorArgb ushr 24) and 0xFF
        val fillR = (fillColorArgb ushr 16) and 0xFF
        val fillG = (fillColorArgb ushr 8) and 0xFF
        val fillB = fillColorArgb and 0xFF
        val fillPr = (fillR * fillA + 127) / 255
        val fillPg = (fillG * fillA + 127) / 255
        val fillPb = (fillB * fillA + 127) / 255
        val fillPa = fillA

        // Read seed pixel from boundary source buffer
        val seedRowOffset = rowByteOffset(startY, width, height, glBottomUp)
        val seedByteIdx = seedRowOffset + startX * 4
        val seedPr = source[seedByteIdx].toInt() and 0xFF
        val seedPg = source[seedByteIdx + 1].toInt() and 0xFF
        val seedPb = source[seedByteIdx + 2].toInt() and 0xFF
        val seedA = source[seedByteIdx + 3].toInt() and 0xFF

        val clampedTol = tolerance.coerceIn(0f, 1f)
        val maxDiff = (clampedTol * 255f + 0.5f).toInt()

        // Fast no-op exit when exact fill targets an identical pixel on the same layer
        if (!hasReference && maxDiff == 0 &&
            seedPr == fillPr && seedPg == fillPg && seedPb == fillPb && seedA == fillPa
        ) {
            return null
        }

        // 1. Non-recursive scanline flood fill pass
        val mask = ByteArray(width * height)
        val stack = IntPairStack()
        stack.push(startX, startY)

        var minX = startX
        var maxX = startX
        var minY = startY
        var maxY = startY
        var coreCount = 0

        while (stack.isNotEmpty) {
            val sy = stack.popY()
            val sx = stack.popX()
            val maskRow = sy * width
            if (mask[maskRow + sx] != MASK_EMPTY) continue

            val srcRow = rowByteOffset(sy, width, height, glBottomUp)
            if (!matchesSeed(source, srcRow + sx * 4, seedPr, seedPg, seedPb, seedA, maxDiff)) {
                continue
            }

            // Expand span left
            var lx = sx
            while (lx > 0 &&
                mask[maskRow + lx - 1] == MASK_EMPTY &&
                matchesSeed(source, srcRow + (lx - 1) * 4, seedPr, seedPg, seedPb, seedA, maxDiff)
            ) {
                lx--
            }

            // Expand span right
            var rx = sx
            while (rx + 1 < width &&
                mask[maskRow + rx + 1] == MASK_EMPTY &&
                matchesSeed(source, srcRow + (rx + 1) * 4, seedPr, seedPg, seedPb, seedA, maxDiff)
            ) {
                rx++
            }

            // Mark horizontal span
            for (x in lx..rx) {
                mask[maskRow + x] = MASK_CORE
            }
            coreCount += (rx - lx + 1)
            if (lx < minX) minX = lx
            if (rx > maxX) maxX = rx
            if (sy < minY) minY = sy
            if (sy > maxY) maxY = sy

            // Enqueue contiguous matching runs on the row above
            if (sy > 0) {
                enqueueMatchingRuns(
                    ny = sy - 1,
                    lx = lx,
                    rx = rx,
                    width = width,
                    height = height,
                    glBottomUp = glBottomUp,
                    source = source,
                    mask = mask,
                    seedPr = seedPr,
                    seedPg = seedPg,
                    seedPb = seedPb,
                    seedA = seedA,
                    maxDiff = maxDiff,
                    stack = stack,
                )
            }

            // Enqueue contiguous matching runs on the row below
            if (sy + 1 < height) {
                enqueueMatchingRuns(
                    ny = sy + 1,
                    lx = lx,
                    rx = rx,
                    width = width,
                    height = height,
                    glBottomUp = glBottomUp,
                    source = source,
                    mask = mask,
                    seedPr = seedPr,
                    seedPg = seedPg,
                    seedPb = seedPb,
                    seedA = seedA,
                    maxDiff = maxDiff,
                    stack = stack,
                )
            }
        }

        if (coreCount == 0) return null

        // 2. Anti-aliased 1px edge expansion pass (eliminates white halos along anti-aliased ink)
        val softEdgeLimit = ((clampedTol + 0.35f).coerceAtMost(0.75f) * 255f + 0.5f).toInt()
        if (expandAntiAliasedEdge) {
            val coreMinX = minX
            val coreMaxX = maxX
            val coreMinY = minY
            val coreMaxY = maxY

            for (y in coreMinY..coreMaxY) {
                val maskRow = y * width
                for (x in coreMinX..coreMaxX) {
                    if (mask[maskRow + x] != MASK_CORE) continue

                    // Check 4-connected neighbors
                    if (x > 0 && mask[maskRow + x - 1] == MASK_EMPTY) {
                        if (tryMarkAaEdge(
                                x - 1, y, width, height, glBottomUp,
                                targetRgba, referenceRgba, seedPr, seedPg, seedPb, seedA,
                                clampedTol, softEdgeLimit, mask,
                            )
                        ) {
                            if (x - 1 < minX) minX = x - 1
                        }
                    }
                    if (x + 1 < width && mask[maskRow + x + 1] == MASK_EMPTY) {
                        if (tryMarkAaEdge(
                                x + 1, y, width, height, glBottomUp,
                                targetRgba, referenceRgba, seedPr, seedPg, seedPb, seedA,
                                clampedTol, softEdgeLimit, mask,
                            )
                        ) {
                            if (x + 1 > maxX) maxX = x + 1
                        }
                    }
                    if (y > 0 && mask[(y - 1) * width + x] == MASK_EMPTY) {
                        if (tryMarkAaEdge(
                                x, y - 1, width, height, glBottomUp,
                                targetRgba, referenceRgba, seedPr, seedPg, seedPb, seedA,
                                clampedTol, softEdgeLimit, mask,
                            )
                        ) {
                            if (y - 1 < minY) minY = y - 1
                        }
                    }
                    if (y + 1 < height && mask[(y + 1) * width + x] == MASK_EMPTY) {
                        if (tryMarkAaEdge(
                                x, y + 1, width, height, glBottomUp,
                                targetRgba, referenceRgba, seedPr, seedPg, seedPb, seedA,
                                clampedTol, softEdgeLimit, mask,
                            )
                        ) {
                            if (y + 1 > maxY) maxY = y + 1
                        }
                    }
                }
            }
        }

        // 3. Extract before & patched dirty sub-regions in GL bottom-up row order
        val dirtyW = maxX - minX + 1
        val dirtyH = maxY - minY + 1
        val regionBytes = dirtyW * dirtyH * 4
        val beforeRegion = ByteArray(regionBytes)
        val patchedRegion = ByteArray(regionBytes)
        var changedPixels = 0

        val softRange = max(1, softEdgeLimit - maxDiff).toFloat()

        for (localGlRow in 0 until dirtyH) {
            // Map GL sub-region row (0 = bottom of rect) back to canvas top-down Y
            val canvasY = minY + dirtyH - 1 - localGlRow
            val srcRowOff = rowByteOffset(canvasY, width, height, glBottomUp)
            val dstRowOff = localGlRow * dirtyW * 4
            val rowCopyBytes = dirtyW * 4

            System.arraycopy(targetRgba, srcRowOff + minX * 4, beforeRegion, dstRowOff, rowCopyBytes)
            System.arraycopy(beforeRegion, dstRowOff, patchedRegion, dstRowOff, rowCopyBytes)

            val maskRow = canvasY * width
            for (lx in 0 until dirtyW) {
                val cx = minX + lx
                val m = mask[maskRow + cx]
                if (m == MASK_EMPTY) continue

                val pOff = dstRowOff + lx * 4
                val dstPr = beforeRegion[pOff].toInt() and 0xFF
                val dstPg = beforeRegion[pOff + 1].toInt() and 0xFF
                val dstPb = beforeRegion[pOff + 2].toInt() and 0xFF
                val dstA = beforeRegion[pOff + 3].toInt() and 0xFF

                val outPr: Int
                val outPg: Int
                val outPb: Int
                val outA: Int

                if (m == MASK_CORE) {
                    if (!hasReference && seedA == 0 && dstA > 0) {
                        // Faint anti-aliased fringe inside tolerance: composite fill behind ink
                        val invA = 255 - dstA
                        outA = (dstA + (fillPa * invA + 127) / 255).coerceIn(0, 255)
                        outPr = (dstPr + (fillPr * invA + 127) / 255).coerceIn(0, outA)
                        outPg = (dstPg + (fillPg * invA + 127) / 255).coerceIn(0, outA)
                        outPb = (dstPb + (fillPb * invA + 127) / 255).coerceIn(0, outA)
                    } else {
                        outPr = fillPr
                        outPg = fillPg
                        outPb = fillPb
                        outA = fillPa
                    }
                } else {
                    // MASK_AA_EDGE (1px anti-aliased edge expansion)
                    if (hasReference) {
                        // Separate target layer underneath semi-transparent reference line edge
                        outPr = fillPr
                        outPg = fillPg
                        outPb = fillPb
                        outA = fillPa
                    } else if (dstA in 1..254) {
                        // Same-layer semi-transparent ink edge: DST_OVER eliminates white halos
                        val invA = 255 - dstA
                        outA = (dstA + (fillPa * invA + 127) / 255).coerceIn(0, 255)
                        outPr = (dstPr + (fillPr * invA + 127) / 255).coerceIn(0, outA)
                        outPg = (dstPg + (fillPg * invA + 127) / 255).coerceIn(0, outA)
                        outPb = (dstPb + (fillPb * invA + 127) / 255).coerceIn(0, outA)
                    } else {
                        // Opaque anti-aliased fringe on opaque canvas: smooth blend toward fill
                        val diff = max(
                            max(abs(dstPr - seedPr), abs(dstPg - seedPg)),
                            abs(dstPb - seedPb),
                        )
                        val w = ((softEdgeLimit - diff) / softRange).coerceIn(0f, 1f) * 0.7f
                        val invW = 1f - w
                        outA = (dstA * invW + fillPa * w + 0.5f).toInt().coerceIn(0, 255)
                        outPr = (dstPr * invW + fillPr * w + 0.5f).toInt().coerceIn(0, outA)
                        outPg = (dstPg * invW + fillPg * w + 0.5f).toInt().coerceIn(0, outA)
                        outPb = (dstPb * invW + fillPb * w + 0.5f).toInt().coerceIn(0, outA)
                    }
                }

                if (outPr != dstPr || outPg != dstPg || outPb != dstPb || outA != dstA) {
                    patchedRegion[pOff] = outPr.toByte()
                    patchedRegion[pOff + 1] = outPg.toByte()
                    patchedRegion[pOff + 2] = outPb.toByte()
                    patchedRegion[pOff + 3] = outA.toByte()
                    changedPixels++
                }
            }
        }

        if (changedPixels == 0) return null

        return FloodFillResult(
            x = minX,
            y = minY,
            width = dirtyW,
            height = dirtyH,
            patchedRegionRgba = patchedRegion,
            beforeRegionRgba = beforeRegion,
            filledPixelCount = changedPixels,
        )
    }

    private fun enqueueMatchingRuns(
        ny: Int,
        lx: Int,
        rx: Int,
        width: Int,
        height: Int,
        glBottomUp: Boolean,
        source: ByteArray,
        mask: ByteArray,
        seedPr: Int,
        seedPg: Int,
        seedPb: Int,
        seedA: Int,
        maxDiff: Int,
        stack: IntPairStack,
    ) {
        val nMaskRow = ny * width
        val nSrcRow = rowByteOffset(ny, width, height, glBottomUp)
        var inSpan = false
        for (x in lx..rx) {
            val canFill = mask[nMaskRow + x] == MASK_EMPTY &&
                matchesSeed(source, nSrcRow + x * 4, seedPr, seedPg, seedPb, seedA, maxDiff)
            if (canFill && !inSpan) {
                stack.push(x, ny)
                inSpan = true
            } else if (!canFill) {
                inSpan = false
            }
        }
    }

    private fun tryMarkAaEdge(
        nx: Int,
        ny: Int,
        width: Int,
        height: Int,
        glBottomUp: Boolean,
        targetRgba: ByteArray,
        referenceRgba: ByteArray?,
        seedPr: Int,
        seedPg: Int,
        seedPb: Int,
        seedA: Int,
        clampedTol: Float,
        softEdgeLimit: Int,
        mask: ByteArray,
    ): Boolean {
        val off = rowByteOffset(ny, width, height, glBottomUp) + nx * 4
        val qualify = if (referenceRgba != null) {
            val refA = referenceRgba[off + 3].toInt() and 0xFF
            if (refA in 1..249) {
                true
            } else if (refA == 255 && seedA == 255 && clampedTol > 0f) {
                val rPr = referenceRgba[off].toInt() and 0xFF
                val rPg = referenceRgba[off + 1].toInt() and 0xFF
                val rPb = referenceRgba[off + 2].toInt() and 0xFF
                val diff = max(max(abs(rPr - seedPr), abs(rPg - seedPg)), abs(rPb - seedPb))
                diff <= softEdgeLimit
            } else {
                false
            }
        } else {
            val dstA = targetRgba[off + 3].toInt() and 0xFF
            if (dstA in 1..254) {
                true
            } else if (dstA == 255 && seedA == 255 && clampedTol > 0f) {
                val dPr = targetRgba[off].toInt() and 0xFF
                val dPg = targetRgba[off + 1].toInt() and 0xFF
                val dPb = targetRgba[off + 2].toInt() and 0xFF
                val diff = max(max(abs(dPr - seedPr), abs(dPg - seedPg)), abs(dPb - seedPb))
                diff <= softEdgeLimit
            } else {
                false
            }
        }

        if (qualify) {
            mask[ny * width + nx] = MASK_AA_EDGE
            return true
        }
        return false
    }

    private fun rowByteOffset(canvasY: Int, width: Int, height: Int, glBottomUp: Boolean): Int {
        val row = if (glBottomUp) (height - 1 - canvasY) else canvasY
        return row * width * 4
    }

    private fun matchesSeed(
        rgba: ByteArray,
        offset: Int,
        seedPr: Int,
        seedPg: Int,
        seedPb: Int,
        seedA: Int,
        maxDiff: Int,
    ): Boolean {
        val pr = rgba[offset].toInt() and 0xFF
        val pg = rgba[offset + 1].toInt() and 0xFF
        val pb = rgba[offset + 2].toInt() and 0xFF
        val a = rgba[offset + 3].toInt() and 0xFF
        return abs(pr - seedPr) <= maxDiff &&
            abs(pg - seedPg) <= maxDiff &&
            abs(pb - seedPb) <= maxDiff &&
            abs(a - seedA) <= maxDiff
    }
}
