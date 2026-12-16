package com.jottix.app.domain.model

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainModelsTest {

    @Test
    fun blendModesHaveUniqueShaderIdsAndPsdKeys() {
        val ids = BlendMode.entries.map { it.glShaderId }.toSet()
        val psdKeys = BlendMode.entries.map { it.psdKey }.toSet()

        assertEquals(BlendMode.entries.size, ids.size)
        assertEquals(BlendMode.entries.size, psdKeys.size)
        for (mode in BlendMode.entries) {
            assertEquals(4, mode.psdKey.length)
            assertEquals(mode, BlendMode.fromPsdKey(mode.psdKey))
        }
    }

    @Test
    fun canvasMemoryCalculatorEstimatesLayerLimitsProperly() {
        assertTrue(CanvasMemoryCalculator.isValidDimensions(2048, 2048))
        assertFalse(CanvasMemoryCalculator.isValidDimensions(32, 2048))
        assertFalse(CanvasMemoryCalculator.isValidDimensions(16000, 1000))

        assertEquals(16.0f, CanvasMemoryCalculator.megabytesPerLayer(2048, 2048), 0.01f)
        val max2k = CanvasMemoryCalculator.estimateMaxLayers(2048, 2048, gpuMemoryBudgetMb = 512)
        val max4k = CanvasMemoryCalculator.estimateMaxLayers(3840, 2160, gpuMemoryBudgetMb = 512)
        assertTrue("2K should support more layers than 4K", max2k > max4k)
        assertTrue(max4k >= 4)
    }

    @Test
    fun projectMetadataSerializesAndDeserializesViaGson() {
        val layer1 = LayerModel(
            id = "l1",
            name = "Sketch",
            opacity = 0.75f,
            blendMode = BlendMode.MULTIPLY,
            alphaLock = true,
            clippingMask = false,
        )
        val layer2 = LayerModel(
            id = "l2",
            name = "Glow",
            opacity = 0.5f,
            blendMode = BlendMode.COLOR_DODGE,
            isVisible = false,
            isLocked = true,
        )
        val meta = ProjectMetadata(
            id = "proj-1",
            title = "Cyberpunk Study",
            width = 3840,
            height = 2160,
            dpi = 300,
            backgroundColorArgb = 0xFF16171A.toInt(),
            backgroundVisible = true,
            layers = listOf(layer1, layer2),
            activeLayerId = "l1",
        )

        val gson = Gson()
        val roundTrip = gson.fromJson(gson.toJson(meta), ProjectMetadata::class.java)
        assertEquals(meta, roundTrip)
    }
}
