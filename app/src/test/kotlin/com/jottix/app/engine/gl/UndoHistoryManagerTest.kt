package com.jottix.app.engine.gl

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoHistoryManagerTest {

    @Test
    fun undoAndRedoRoundTripLosslesslyRestoresPixelPatch() {
        val history = UndoHistoryManager(maxSteps = 20)
        val before = ByteArray(1024) { (it % 17).toByte() }
        val after = ByteArray(1024) { ((it * 3 + 9) % 251).toByte() }

        assertFalse(history.canUndo)
        assertFalse(history.canRedo)

        history.pushPixelPatch("layer-1", 10, 20, 16, 16, before, after)
        assertTrue(history.canUndo)
        assertFalse(history.canRedo)

        val undone = history.popUndo()
        assertNotNull(undone)
        assertArrayEquals(before, UndoHistoryManager.decompress(undone!!.beforeCompressed, undone.rawByteCount))
        assertFalse(history.canUndo)
        assertTrue(history.canRedo)

        val redone = history.popRedo()
        assertNotNull(redone)
        assertArrayEquals(after, UndoHistoryManager.decompress(redone!!.afterCompressed, redone.rawByteCount))
        assertTrue(history.canUndo)
        assertFalse(history.canRedo)
    }

    @Test
    fun pushingNewEditClearsRedoStackAndRespectsMaxSteps() {
        val history = UndoHistoryManager(maxSteps = 3)
        val a = ByteArray(64) { 1 }
        val b = ByteArray(64) { 2 }

        repeat(5) { idx ->
            history.pushPixelPatch("layer-1", idx, 0, 4, 4, a, b)
        }
        assertEquals(3, history.undoCount)

        history.popUndo()
        assertEquals(1, history.redoCount)

        history.pushPixelPatch("layer-1", 99, 0, 4, 4, a, b)
        assertEquals(0, history.redoCount)
        assertEquals(3, history.undoCount)
    }

    @Test
    fun removeEntriesForLayerOnlyRemovesMatchingLayer() {
        val history = UndoHistoryManager()
        val a = ByteArray(32) { 0 }
        val b = ByteArray(32) { 5 }

        history.pushPixelPatch("layer-a", 0, 0, 2, 4, a, b)
        history.pushPixelPatch("layer-b", 0, 0, 2, 4, a, b)
        history.pushPixelPatch("layer-a", 4, 4, 2, 4, a, b)

        history.removeEntriesForLayer("layer-a")
        assertEquals(1, history.undoCount)
        assertEquals("layer-b", history.popUndo()?.layerId)
    }
}
