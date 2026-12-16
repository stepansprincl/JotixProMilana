package com.jottix.app.engine.gl

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Pure-Kotlin memory-bounded Undo/Redo stack storing zlib-compressed pixel region patches.
 * Because patches only store the stroke's bounding box, 50+ undo steps fit in a few MB even at 4K.
 */
class UndoHistoryManager(
    private val maxSteps: Int = 50,
    private val maxMemoryBytes: Long = 96L * 1024L * 1024L,
) {
    data class PixelPatchEntry(
        val layerId: String,
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val beforeCompressed: ByteArray,
        val afterCompressed: ByteArray,
        val rawByteCount: Int,
    ) {
        val compressedMemoryBytes: Long
            get() = (beforeCompressed.size + afterCompressed.size).toLong()
    }

    private val undoStack = ArrayDeque<PixelPatchEntry>()
    private val redoStack = ArrayDeque<PixelPatchEntry>()
    private var totalMemoryBytes: Long = 0L

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoCount: Int get() = undoStack.size
    val redoCount: Int get() = redoStack.size

    fun pushPixelPatch(
        layerId: String,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        beforeRaw: ByteArray,
        afterRaw: ByteArray,
    ) {
        val entry = PixelPatchEntry(
            layerId = layerId,
            x = x,
            y = y,
            width = width,
            height = height,
            beforeCompressed = compress(beforeRaw),
            afterCompressed = compress(afterRaw),
            rawByteCount = beforeRaw.size,
        )

        // New edit invalidates redo branch
        while (redoStack.isNotEmpty()) {
            totalMemoryBytes -= redoStack.removeLast().compressedMemoryBytes
        }

        undoStack.addLast(entry)
        totalMemoryBytes += entry.compressedMemoryBytes
        trimToBudget()
    }

    fun popUndo(): PixelPatchEntry? {
        val entry = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(entry)
        return entry
    }

    fun popRedo(): PixelPatchEntry? {
        val entry = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(entry)
        return entry
    }

    fun removeEntriesForLayer(layerId: String) {
        val keepUndo = undoStack.filter { it.layerId != layerId }
        val keepRedo = redoStack.filter { it.layerId != layerId }
        undoStack.clear()
        redoStack.clear()
        undoStack.addAll(keepUndo)
        redoStack.addAll(keepRedo)
        totalMemoryBytes = undoStack.sumOf { it.compressedMemoryBytes } + redoStack.sumOf { it.compressedMemoryBytes }
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
        totalMemoryBytes = 0L
    }

    private fun trimToBudget() {
        while (undoStack.size > maxSteps || (totalMemoryBytes > maxMemoryBytes && undoStack.size > 1)) {
            val removed = undoStack.removeFirst()
            totalMemoryBytes -= removed.compressedMemoryBytes
        }
    }

    companion object {
        fun compress(raw: ByteArray): ByteArray {
            val deflater = Deflater(Deflater.BEST_SPEED)
            deflater.setInput(raw)
            deflater.finish()
            val out = ByteArrayOutputStream(raw.size / 4 + 64)
            val buffer = ByteArray(8192)
            while (!deflater.finished()) {
                val count = deflater.deflate(buffer)
                if (count > 0) out.write(buffer, 0, count)
            }
            deflater.end()
            return out.toByteArray()
        }

        fun decompress(compressed: ByteArray, expectedSize: Int): ByteArray {
            val inflater = Inflater()
            inflater.setInput(compressed)
            val result = ByteArray(expectedSize)
            var offset = 0
            while (!inflater.finished() && offset < expectedSize) {
                val count = inflater.inflate(result, offset, expectedSize - offset)
                if (count == 0 && inflater.needsInput()) break
                offset += count
            }
            inflater.end()
            return result
        }
    }
}
