package com.jottix.app.domain.selection

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Tight half-open canvas bounding box `[left, right) x [top, bottom)` of selected pixels.
 */
data class SelectionBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val isEmpty: Boolean get() = width <= 0 || height <= 0
}

/**
 * Pure-Kotlin selection mask rasterizer and geometry helper.
 *
 * Every mask returned by this engine is a 1-byte-per-pixel alpha buffer of size `width * height`
 * in **top-down canvas row order** (`index = y * width + x`), where:
 * - `0` ([MASK_UNSELECTED]) means unselected
 * - `-1` (`0xFF`, [MASK_SELECTED]) means selected
 */
object SelectionEngine {

    const val MASK_UNSELECTED: Byte = 0
    const val MASK_SELECTED: Byte = -1 // 0xFF unsigned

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
     * Rasterizes an axis-aligned rectangle into a `width * height` 1-byte alpha mask.
     * Supports reversed drag coordinates (`right < left` or `bottom < top`).
     */
    fun rasterizeRectangle(
        width: Int,
        height: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ): ByteArray {
        if (width <= 0 || height <= 0) return ByteArray(0)
        val mask = ByteArray(width * height)
        val minX = floor(min(left, right)).toInt().coerceIn(0, width)
        val maxX = ceil(max(left, right)).toInt().coerceIn(0, width)
        val minY = floor(min(top, bottom)).toInt().coerceIn(0, height)
        val maxY = ceil(max(top, bottom)).toInt().coerceIn(0, height)
        if (minX >= maxX || minY >= maxY) return mask

        for (y in minY until maxY) {
            val rowOffset = y * width
            mask.fill(MASK_SELECTED, rowOffset + minX, rowOffset + maxX)
        }
        return mask
    }

    /**
     * Rasterizes an axis-aligned ellipse inscribed in `[left, right] x [top, bottom]`.
     * Supports reversed drag coordinates.
     */
    fun rasterizeEllipse(
        width: Int,
        height: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ): ByteArray {
        if (width <= 0 || height <= 0) return ByteArray(0)
        val mask = ByteArray(width * height)
        val x0 = min(left, right)
        val x1 = max(left, right)
        val y0 = min(top, bottom)
        val y1 = max(top, bottom)
        val rx = (x1 - x0) * 0.5f
        val ry = (y1 - y0) * 0.5f
        if (rx <= 0.001f || ry <= 0.001f) return mask

        val cx = (x0 + x1) * 0.5f
        val cy = (y0 + y1) * 0.5f
        val invRx = 1.0 / rx.toDouble()
        val invRy = 1.0 / ry.toDouble()

        val minY = floor(y0).toInt().coerceIn(0, height - 1)
        val maxY = ceil(y1).toInt().coerceIn(0, height)
        val minX = floor(x0).toInt().coerceIn(0, width - 1)
        val maxX = ceil(x1).toInt().coerceIn(0, width)

        for (y in minY until maxY) {
            val dy = (y + 0.5 - cy) * invRy
            val dy2 = dy * dy
            if (dy2 > 1.0) continue
            val rowOffset = y * width
            for (x in minX until maxX) {
                val dx = (x + 0.5 - cx) * invRx
                if (dx * dx + dy2 <= 1.0) {
                    mask[rowOffset + x] = MASK_SELECTED
                }
            }
        }
        return mask
    }

    /**
     * Rasterizes an arbitrary closed freehand lasso polygon using even-odd scanline fill.
     */
    fun rasterizeLasso(
        width: Int,
        height: Int,
        points: List<Pair<Float, Float>>,
    ): ByteArray {
        if (width <= 0 || height <= 0) return ByteArray(0)
        val mask = ByteArray(width * height)
        val n = points.size
        if (n < 3) return mask

        var polyMinY = Float.POSITIVE_INFINITY
        var polyMaxY = Float.NEGATIVE_INFINITY
        for (i in 0 until n) {
            val py = points[i].second
            if (py < polyMinY) polyMinY = py
            if (py > polyMaxY) polyMaxY = py
        }

        val startY = floor(polyMinY).toInt().coerceIn(0, height - 1)
        val endY = ceil(polyMaxY).toInt().coerceIn(0, height)
        if (startY >= endY) return mask

        var intersections = FloatArray(max(16, n))

        for (y in startY until endY) {
            val scanY = y + 0.5f
            var count = 0
            var j = n - 1
            for (i in 0 until n) {
                val yi = points[i].second
                val yj = points[j].second
                if ((yi > scanY) != (yj > scanY)) {
                    val xi = points[i].first
                    val xj = points[j].first
                    val ix = xi + (scanY - yi) * (xj - xi) / (yj - yi)
                    if (count == intersections.size) {
                        intersections = intersections.copyOf(intersections.size * 2)
                    }
                    intersections[count++] = ix
                }
                j = i
            }

            if (count < 2) continue

            // Insertion sort (very fast for typical scanline intersection counts)
            for (i in 1 until count) {
                val key = intersections[i]
                var k = i - 1
                while (k >= 0 && intersections[k] > key) {
                    intersections[k + 1] = intersections[k]
                    k--
                }
                intersections[k + 1] = key
            }

            val rowOffset = y * width
            var idx = 0
            while (idx + 1 < count) {
                val xStart = ceil(intersections[idx] - 0.5f).toInt().coerceIn(0, width)
                val xEnd = floor(intersections[idx + 1] - 0.5f).toInt().coerceIn(-1, width - 1) + 1
                if (xStart < xEnd) {
                    mask.fill(MASK_SELECTED, rowOffset + xStart, rowOffset + xEnd)
                }
                idx += 2
            }
        }
        return mask
    }

    /**
     * Contiguous scanline Magic Wand selection on a premultiplied RGBA8 buffer.
     *
     * @param rgba Premultiplied RGBA8 pixel bytes (`width * height * 4`).
     * @param width Canvas width in pixels.
     * @param height Canvas height in pixels.
     * @param startX Seed X coordinate in top-down canvas space (`0 until width`).
     * @param startY Seed Y coordinate in top-down canvas space (`0 until height`).
     * @param tolerance Normalized per-channel tolerance in `[0f, 1f]`.
     * @param glBottomUp True if [rgba] rows are stored in OpenGL bottom-up order (e.g. from `glReadPixels`);
     *   false if [rgba] is top-down. The returned selection mask is ALWAYS top-down.
     */
    fun rasterizeMagicWand(
        rgba: ByteArray,
        width: Int,
        height: Int,
        startX: Int,
        startY: Int,
        tolerance: Float = 0.15f,
        glBottomUp: Boolean = true,
    ): ByteArray {
        if (width <= 0 || height <= 0) return ByteArray(0)
        val mask = ByteArray(width * height)
        if (startX !in 0 until width || startY !in 0 until height) return mask
        val requiredBytes = width.toLong() * height.toLong() * 4L
        if (rgba.size.toLong() < requiredBytes) return mask

        val tol = (tolerance.coerceIn(0f, 1f) * 255f).roundToInt()

        fun rgbaIndex(x: Int, y: Int): Int {
            val srcRow = if (glBottomUp) (height - 1 - y) else y
            return (srcRow * width + x) * 4
        }

        val seedIdx = rgbaIndex(startX, startY)
        val seedR = rgba[seedIdx].toInt() and 0xFF
        val seedG = rgba[seedIdx + 1].toInt() and 0xFF
        val seedB = rgba[seedIdx + 2].toInt() and 0xFF
        val seedA = rgba[seedIdx + 3].toInt() and 0xFF

        fun matches(x: Int, y: Int): Boolean {
            val idx = rgbaIndex(x, y)
            val r = rgba[idx].toInt() and 0xFF
            val g = rgba[idx + 1].toInt() and 0xFF
            val b = rgba[idx + 2].toInt() and 0xFF
            val a = rgba[idx + 3].toInt() and 0xFF
            return abs(r - seedR) <= tol &&
                abs(g - seedG) <= tol &&
                abs(b - seedB) <= tol &&
                abs(a - seedA) <= tol
        }

        val visited = BooleanArray(width * height)
        val stack = IntPairStack()
        stack.push(startX, startY)

        while (stack.isNotEmpty) {
            val y = stack.popY()
            val x = stack.popX()
            val rowOffset = y * width
            if (visited[rowOffset + x] || !matches(x, y)) continue

            // Expand span left
            var lx = x
            while (lx > 0 && !visited[rowOffset + lx - 1] && matches(lx - 1, y)) {
                lx--
            }
            // Expand span right
            var rx = x
            while (rx + 1 < width && !visited[rowOffset + rx + 1] && matches(rx + 1, y)) {
                rx++
            }

            // Mark span and enqueue adjacent rows
            var aboveSpan = false
            var belowSpan = false
            for (cx in lx..rx) {
                visited[rowOffset + cx] = true
                mask[rowOffset + cx] = MASK_SELECTED

                if (y > 0) {
                    val aboveIdx = (y - 1) * width + cx
                    val aboveMatch = !visited[aboveIdx] && matches(cx, y - 1)
                    if (aboveMatch && !aboveSpan) {
                        stack.push(cx, y - 1)
                        aboveSpan = true
                    } else if (!aboveMatch) {
                        aboveSpan = false
                    }
                }
                if (y + 1 < height) {
                    val belowIdx = (y + 1) * width + cx
                    val belowMatch = !visited[belowIdx] && matches(cx, y + 1)
                    if (belowMatch && !belowSpan) {
                        stack.push(cx, y + 1)
                        belowSpan = true
                    } else if (!belowMatch) {
                        belowSpan = false
                    }
                }
            }
        }
        return mask
    }

    /**
     * Returns an inverted copy of [mask] (0 -> 255, non-zero -> 0).
     */
    fun invertMask(mask: ByteArray): ByteArray {
        val out = ByteArray(mask.size)
        for (i in mask.indices) {
            out[i] = if (mask[i] == MASK_UNSELECTED) MASK_SELECTED else MASK_UNSELECTED
        }
        return out
    }

    /**
     * Flips a `width * height` 1-byte mask vertically (top-down <-> OpenGL bottom-up row order).
     */
    fun flipMaskVertically(mask: ByteArray, width: Int, height: Int): ByteArray {
        if (width <= 0 || height <= 0 || mask.size < width * height) return ByteArray(0)
        val out = ByteArray(width * height)
        for (y in 0 until height) {
            val srcOffset = y * width
            val dstOffset = (height - 1 - y) * width
            System.arraycopy(mask, srcOffset, out, dstOffset, width)
        }
        return out
    }

    /**
     * Computes the tight half-open bounding box `[left, right) x [top, bottom)` of selected pixels,
     * or `null` if the mask has zero selected pixels.
     */
    fun computeBounds(mask: ByteArray, width: Int, height: Int): SelectionBounds? {
        if (width <= 0 || height <= 0 || mask.size < width * height) return null
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1

        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                if (mask[rowOffset + x] != MASK_UNSELECTED) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        return SelectionBounds(
            left = minX,
            top = minY,
            right = maxX + 1,
            bottom = maxY + 1,
        )
    }

    /**
     * Extracts a closed ordered boundary contour (in canvas pixel coordinates) for marching-ants
     * rendering using Moore-neighbor boundary tracing around the outer contour of [mask].
     *
     * Automatically subsamples dense contours to at most [maxPoints] vertices so overlay rendering
     * stays fast on large canvases.
     */
    fun extractOutlinePoints(
        mask: ByteArray,
        width: Int,
        height: Int,
        maxPoints: Int = 360,
    ): List<Pair<Float, Float>> {
        if (width <= 0 || height <= 0 || mask.size < width * height) return emptyList()

        // Find topmost, then leftmost selected pixel
        var startX = -1
        var startY = -1
        outer@ for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                if (mask[rowOffset + x] != MASK_UNSELECTED) {
                    startX = x
                    startY = y
                    break@outer
                }
            }
        }
        if (startX < 0) return emptyList()

        fun isSelected(x: Int, y: Int): Boolean {
            if (x !in 0 until width || y !in 0 until height) return false
            return mask[y * width + x] != MASK_UNSELECTED
        }

        // 8-connected clockwise neighbors starting from West (index 0):
        // 0:W, 1:NW, 2:N, 3:NE, 4:E, 5:SE, 6:S, 7:SW
        val dx = intArrayOf(-1, -1, 0, 1, 1, 1, 0, -1)
        val dy = intArrayOf(0, -1, -1, -1, 0, 1, 1, 1)

        val rawPoints = ArrayList<Pair<Float, Float>>(256)
        rawPoints.add(Pair(startX + 0.5f, startY + 0.5f))

        // Check if isolated single pixel
        var hasNeighbor = false
        for (dir in 0 until 8) {
            if (isSelected(startX + dx[dir], startY + dy[dir])) {
                hasNeighbor = true
                break
            }
        }
        if (!hasNeighbor) {
            return listOf(
                Pair(startX.toFloat(), startY.toFloat()),
                Pair((startX + 1).toFloat(), startY.toFloat()),
                Pair((startX + 1).toFloat(), (startY + 1).toFloat()),
                Pair(startX.toFloat(), (startY + 1).toFloat()),
            )
        }

        var cx = startX
        var cy = startY
        // We entered (startX, startY) from West (unselected), so start searching clockwise from NW (dir = 1)
        var backDir = 0
        val maxSteps = min(width * height * 2 + 8, 250_000)

        for (step in 0 until maxSteps) {
            var foundDir = -1
            for (offset in 1..8) {
                val dir = (backDir + offset) and 7
                val nx = cx + dx[dir]
                val ny = cy + dy[dir]
                if (isSelected(nx, ny)) {
                    foundDir = dir
                    break
                }
            }
            if (foundDir < 0) break

            val nx = cx + dx[foundDir]
            val ny = cy + dy[foundDir]
            // Backtrack direction points back to the previous unselected neighbor
            backDir = (foundDir + 4) and 7
            cx = nx
            cy = ny

            if (cx == startX && cy == startY) {
                break
            }
            rawPoints.add(Pair(cx + 0.5f, cy + 0.5f))
        }

        if (rawPoints.size <= maxPoints || maxPoints < 4) {
            return rawPoints
        }

        val stride = rawPoints.size.toFloat() / maxPoints.toFloat()
        val sampled = ArrayList<Pair<Float, Float>>(maxPoints)
        for (i in 0 until maxPoints) {
            val idx = (i * stride).toInt().coerceIn(0, rawPoints.lastIndex)
            sampled.add(rawPoints[idx])
        }
        return sampled
    }

    /**
     * Convenience helper that computes bounds and marching-ants outline from a raw [mask]
     * and builds a ready-to-render [SelectionState].
     */
    fun buildSelectionState(
        mask: ByteArray,
        width: Int,
        height: Int,
        mode: SelectionMode,
        isInverted: Boolean = false,
        magicWandTolerance: Float = 0.15f,
    ): SelectionState {
        val bounds = computeBounds(mask, width, height) ?: return SelectionState(
            isActive = false,
            mode = mode,
            isInverted = false,
            magicWandTolerance = magicWandTolerance,
        )
        val outline = extractOutlinePoints(mask, width, height)
        return SelectionState(
            isActive = true,
            mode = mode,
            isInverted = isInverted,
            boundsLeft = bounds.left,
            boundsTop = bounds.top,
            boundsRight = bounds.right,
            boundsBottom = bounds.bottom,
            outlinePoints = outline,
            magicWandTolerance = magicWandTolerance,
        )
    }
}
