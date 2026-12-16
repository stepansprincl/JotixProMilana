package com.jottix.app.domain.model

data class CanvasPreset(
    val id: String,
    val nameEn: String,
    val nameCs: String,
    val width: Int,
    val height: Int,
    val dpi: Int,
)

object CanvasPresets {
    fun builtIn(screenWidth: Int, screenHeight: Int): List<CanvasPreset> {
        val clampedScreenW = screenWidth.coerceIn(1024, 4096)
        val clampedScreenH = screenHeight.coerceIn(768, 4096)
        return listOf(
            CanvasPreset(
                id = "screen",
                nameEn = "Screen Size",
                nameCs = "Velikost obrazovky",
                width = clampedScreenW,
                height = clampedScreenH,
                dpi = 264,
            ),
            CanvasPreset(
                id = "fhd_landscape",
                nameEn = "Full HD (16:9)",
                nameCs = "Full HD (16:9)",
                width = 1920,
                height = 1080,
                dpi = 150,
            ),
            CanvasPreset(
                id = "square_2k",
                nameEn = "Square 2K",
                nameCs = "Čtverec 2K",
                width = 2048,
                height = 2048,
                dpi = 300,
            ),
            CanvasPreset(
                id = "a4_portrait",
                nameEn = "A4 Portrait (300 DPI)",
                nameCs = "A4 na výšku (300 DPI)",
                width = 2480,
                height = 3508,
                dpi = 300,
            ),
            CanvasPreset(
                id = "a4_landscape",
                nameEn = "A4 Landscape (300 DPI)",
                nameCs = "A4 na šířku (300 DPI)",
                width = 3508,
                height = 2480,
                dpi = 300,
            ),
            CanvasPreset(
                id = "uhd_4k",
                nameEn = "4K Ultra HD",
                nameCs = "4K Ultra HD",
                width = 3840,
                height = 2160,
                dpi = 300,
            ),
        )
    }
}

object CanvasMemoryCalculator {
    const val MIN_CANVAS_DIM = 64
    const val MAX_CANVAS_DIM = 8192

    /**
     * Estimates RGBA8 layer size in megabytes.
     */
    fun bytesPerLayer(width: Int, height: Int): Long =
        width.toLong() * height.toLong() * 4L

    fun megabytesPerLayer(width: Int, height: Int): Float =
        bytesPerLayer(width, height) / (1024f * 1024f)

    /**
     * Estimates recommended max layer count for smooth 60+ FPS editing given a GPU memory budget.
     */
    fun estimateMaxLayers(
        width: Int,
        height: Int,
        gpuMemoryBudgetMb: Int = 512,
    ): Int {
        if (width <= 0 || height <= 0) return 0
        val layerBytes = bytesPerLayer(width, height)
        if (layerBytes <= 0L) return 0
        val budgetBytes = gpuMemoryBudgetMb.toLong() * 1024L * 1024L
        // Reserve ~2 layers for composite & active stroke scratch buffers
        val estimated = (budgetBytes / layerBytes).toInt() - 2
        return estimated.coerceIn(4, 128)
    }

    fun isValidDimensions(width: Int, height: Int, maxTextureSize: Int = MAX_CANVAS_DIM): Boolean =
        width in MIN_CANVAS_DIM..maxTextureSize && height in MIN_CANVAS_DIM..maxTextureSize
}
