package com.jottix.app.domain.model

enum class BrushCategory {
    SKETCHING,
    INKING,
    PAINTING,
    AIRBRUSH,
    CALLIGRAPHY,
    ERASER,
    SMUDGE,
}

enum class BrushTipType(val shaderTipId: Int) {
    ROUND(0),
    PENCIL_GRAIN(1),
    FLAT_CHISEL(2),
    SOFT_AIRBRUSH(3),
    BRISTLE(4),
}

/**
 * Complete brush configuration designed for Phase 1 core brushes and Phase 2 Brush Studio.
 */
data class BrushConfig(
    val id: String,
    val name: String,
    val category: BrushCategory,
    val tipType: BrushTipType = BrushTipType.ROUND,
    val isEraser: Boolean = false,
    val sizePx: Float = 24f,
    val minSizePx: Float = 1f,
    val maxSizePx: Float = 400f,
    val opacity: Float = 1f,
    val flow: Float = 0.85f,
    val hardness: Float = 0.85f,
    val spacing: Float = 0.12f,
    val scatter: Float = 0f,
    val angleDegrees: Float = 0f,
    val aspectRatio: Float = 1f,
    val followStrokeAngle: Boolean = false,
    val streamLine: Float = 0.25f,
    val pressureSizeSensitivity: Float = 0.75f,
    val pressureOpacitySensitivity: Float = 0.25f,
    val tiltSizeSensitivity: Float = 0.0f,
    val grainStrength: Float = 0.0f,
    val taperStart: Float = 0f,
    val taperEnd: Float = 0f,
    val pressureSizeCurve: PressureCurve = PressureCurve.LINEAR,
    val pressureOpacityCurve: PressureCurve = PressureCurve.LINEAR,
    val isSmudge: Boolean = false,
    val smudgeStrength: Float = 0.7f,
    val smudgePull: Float = 0.6f,
    val grainScale: Float = 1.0f,
    val isCustom: Boolean = false,
) {
    @Suppress("USELESS_ELVIS")
    fun clamped(): BrushConfig = copy(
        sizePx = sizePx.coerceIn(minSizePx, maxSizePx),
        opacity = opacity.coerceIn(0.01f, 1f),
        flow = flow.coerceIn(0.02f, 1f),
        hardness = hardness.coerceIn(0f, 1f),
        spacing = spacing.coerceIn(0.03f, 1.5f),
        scatter = scatter.coerceIn(0f, 1f),
        angleDegrees = when {
            angleDegrees < 0f -> ((angleDegrees % 360f) + 360f) % 360f
            angleDegrees > 360f -> angleDegrees % 360f
            else -> angleDegrees
        },
        aspectRatio = aspectRatio.coerceIn(0.1f, 1f),
        streamLine = streamLine.coerceIn(0f, 0.92f),
        pressureSizeSensitivity = pressureSizeSensitivity.coerceIn(0f, 1f),
        pressureOpacitySensitivity = pressureOpacitySensitivity.coerceIn(0f, 1f),
        tiltSizeSensitivity = tiltSizeSensitivity.coerceIn(0f, 1f),
        grainStrength = grainStrength.coerceIn(0f, 1f),
        taperStart = taperStart.coerceIn(0f, 1f),
        taperEnd = taperEnd.coerceIn(0f, 1f),
        pressureSizeCurve = (pressureSizeCurve ?: PressureCurve.LINEAR).normalized(),
        pressureOpacityCurve = (pressureOpacityCurve ?: PressureCurve.LINEAR).normalized(),
        smudgeStrength = smudgeStrength.coerceIn(0.05f, 1f),
        smudgePull = smudgePull.coerceIn(0.05f, 1f),
        grainScale = grainScale.coerceIn(0.25f, 4.0f),
    )
}

object DefaultBrushes {
    val hbPencil = BrushConfig(
        id = "sketch_hb_pencil",
        name = "HB Pencil",
        category = BrushCategory.SKETCHING,
        tipType = BrushTipType.PENCIL_GRAIN,
        sizePx = 10f,
        minSizePx = 1f,
        maxSizePx = 80f,
        opacity = 0.88f,
        flow = 0.45f,
        hardness = 0.65f,
        spacing = 0.08f,
        streamLine = 0.15f,
        pressureSizeSensitivity = 0.45f,
        pressureOpacitySensitivity = 0.7f,
        tiltSizeSensitivity = 0.85f,
        grainStrength = 0.55f,
    )

    val soft6BPencil = BrushConfig(
        id = "sketch_6b_pencil",
        name = "6B Shading Pencil",
        category = BrushCategory.SKETCHING,
        tipType = BrushTipType.PENCIL_GRAIN,
        sizePx = 22f,
        minSizePx = 2f,
        maxSizePx = 140f,
        opacity = 0.92f,
        flow = 0.38f,
        hardness = 0.4f,
        spacing = 0.07f,
        streamLine = 0.18f,
        pressureSizeSensitivity = 0.55f,
        pressureOpacitySensitivity = 0.75f,
        tiltSizeSensitivity = 0.95f,
        grainStrength = 0.72f,
    )

    val technicalPen = BrushConfig(
        id = "ink_technical_pen",
        name = "Technical Pen",
        category = BrushCategory.INKING,
        tipType = BrushTipType.ROUND,
        sizePx = 12f,
        minSizePx = 1f,
        maxSizePx = 180f,
        opacity = 1f,
        flow = 1f,
        hardness = 0.96f,
        spacing = 0.06f,
        streamLine = 0.48f,
        pressureSizeSensitivity = 0.7f,
        pressureOpacitySensitivity = 0.05f,
    )

    val studioInk = BrushConfig(
        id = "ink_studio_pen",
        name = "Studio Ink",
        category = BrushCategory.INKING,
        tipType = BrushTipType.ROUND,
        sizePx = 18f,
        minSizePx = 1f,
        maxSizePx = 220f,
        opacity = 1f,
        flow = 1f,
        hardness = 0.92f,
        spacing = 0.05f,
        streamLine = 0.62f,
        pressureSizeSensitivity = 0.88f,
        pressureOpacitySensitivity = 0.1f,
    )

    val calligraphyMonoline = BrushConfig(
        id = "calligraphy_chisel",
        name = "Calligraphy Nib",
        category = BrushCategory.CALLIGRAPHY,
        tipType = BrushTipType.FLAT_CHISEL,
        sizePx = 28f,
        minSizePx = 2f,
        maxSizePx = 240f,
        opacity = 1f,
        flow = 1f,
        hardness = 0.94f,
        spacing = 0.04f,
        angleDegrees = 35f,
        aspectRatio = 0.24f,
        streamLine = 0.68f,
        pressureSizeSensitivity = 0.65f,
        pressureOpacitySensitivity = 0.05f,
    )

    val hardRoundPaint = BrushConfig(
        id = "paint_hard_round",
        name = "Hard Round",
        category = BrushCategory.PAINTING,
        tipType = BrushTipType.ROUND,
        sizePx = 42f,
        minSizePx = 2f,
        maxSizePx = 400f,
        opacity = 1f,
        flow = 0.72f,
        hardness = 0.85f,
        spacing = 0.09f,
        streamLine = 0.2f,
        pressureSizeSensitivity = 0.65f,
        pressureOpacitySensitivity = 0.55f,
    )

    val bristlePaint = BrushConfig(
        id = "paint_bristle_flat",
        name = "Bristle Oil",
        category = BrushCategory.PAINTING,
        tipType = BrushTipType.BRISTLE,
        sizePx = 56f,
        minSizePx = 4f,
        maxSizePx = 400f,
        opacity = 0.95f,
        flow = 0.55f,
        hardness = 0.72f,
        spacing = 0.08f,
        aspectRatio = 0.45f,
        followStrokeAngle = true,
        streamLine = 0.25f,
        pressureSizeSensitivity = 0.5f,
        pressureOpacitySensitivity = 0.6f,
        grainStrength = 0.65f,
    )

    val softAirbrush = BrushConfig(
        id = "airbrush_soft",
        name = "Soft Airbrush",
        category = BrushCategory.AIRBRUSH,
        tipType = BrushTipType.SOFT_AIRBRUSH,
        sizePx = 110f,
        minSizePx = 6f,
        maxSizePx = 500f,
        opacity = 0.85f,
        flow = 0.16f,
        hardness = 0.05f,
        spacing = 0.12f,
        streamLine = 0.2f,
        pressureSizeSensitivity = 0.35f,
        pressureOpacitySensitivity = 0.85f,
    )

    val hardEraser = BrushConfig(
        id = "eraser_hard",
        name = "Hard Eraser",
        category = BrushCategory.ERASER,
        tipType = BrushTipType.ROUND,
        isEraser = true,
        sizePx = 48f,
        minSizePx = 2f,
        maxSizePx = 500f,
        opacity = 1f,
        flow = 1f,
        hardness = 0.92f,
        spacing = 0.08f,
        streamLine = 0.2f,
        pressureSizeSensitivity = 0.3f,
        pressureOpacitySensitivity = 0f,
    )

    val softEraser = BrushConfig(
        id = "eraser_soft",
        name = "Soft Eraser",
        category = BrushCategory.ERASER,
        tipType = BrushTipType.SOFT_AIRBRUSH,
        isEraser = true,
        sizePx = 90f,
        minSizePx = 4f,
        maxSizePx = 500f,
        opacity = 0.9f,
        flow = 0.28f,
        hardness = 0.12f,
        spacing = 0.1f,
        streamLine = 0.18f,
        pressureSizeSensitivity = 0.3f,
        pressureOpacitySensitivity = 0.7f,
    )

    val softBlender = BrushConfig(
        id = "smudge_soft_blender",
        name = "Soft Blender",
        category = BrushCategory.SMUDGE,
        tipType = BrushTipType.SOFT_AIRBRUSH,
        isSmudge = true,
        sizePx = 72f,
        minSizePx = 6f,
        maxSizePx = 400f,
        opacity = 0.9f,
        flow = 0.65f,
        hardness = 0.12f,
        spacing = 0.08f,
        streamLine = 0.2f,
        pressureSizeSensitivity = 0.35f,
        pressureOpacitySensitivity = 0.65f,
        smudgeStrength = 0.65f,
        smudgePull = 0.55f,
        grainScale = 1.0f,
    )

    val fingerSmudge = BrushConfig(
        id = "smudge_finger",
        name = "Finger Smudge",
        category = BrushCategory.SMUDGE,
        tipType = BrushTipType.ROUND,
        isSmudge = true,
        sizePx = 48f,
        minSizePx = 4f,
        maxSizePx = 350f,
        opacity = 1f,
        flow = 0.85f,
        hardness = 0.55f,
        spacing = 0.06f,
        streamLine = 0.22f,
        pressureSizeSensitivity = 0.45f,
        pressureOpacitySensitivity = 0.4f,
        smudgeStrength = 0.82f,
        smudgePull = 0.78f,
        grainScale = 1.0f,
    )

    val oilSmudge = BrushConfig(
        id = "smudge_oil",
        name = "Oil Smudge",
        category = BrushCategory.SMUDGE,
        tipType = BrushTipType.BRISTLE,
        isSmudge = true,
        sizePx = 64f,
        minSizePx = 6f,
        maxSizePx = 400f,
        opacity = 0.95f,
        flow = 0.75f,
        hardness = 0.65f,
        spacing = 0.07f,
        aspectRatio = 0.55f,
        followStrokeAngle = true,
        streamLine = 0.25f,
        pressureSizeSensitivity = 0.5f,
        pressureOpacitySensitivity = 0.55f,
        grainStrength = 0.55f,
        grainScale = 1.2f,
        smudgeStrength = 0.75f,
        smudgePull = 0.68f,
    )

    val wetRake = BrushConfig(
        id = "smudge_wet_rake",
        name = "Wet Rake",
        category = BrushCategory.SMUDGE,
        tipType = BrushTipType.BRISTLE,
        isSmudge = true,
        sizePx = 54f,
        minSizePx = 6f,
        maxSizePx = 360f,
        opacity = 0.92f,
        flow = 0.8f,
        hardness = 0.8f,
        spacing = 0.06f,
        aspectRatio = 0.38f,
        followStrokeAngle = true,
        streamLine = 0.3f,
        pressureSizeSensitivity = 0.4f,
        pressureOpacitySensitivity = 0.5f,
        grainStrength = 0.75f,
        grainScale = 1.6f,
        smudgeStrength = 0.88f,
        smudgePull = 0.85f,
    )

    val drawingBrushes: List<BrushConfig> = listOf(
        hbPencil,
        soft6BPencil,
        technicalPen,
        studioInk,
        calligraphyMonoline,
        hardRoundPaint,
        bristlePaint,
        softAirbrush,
    )

    val erasers: List<BrushConfig> = listOf(
        hardEraser,
        softEraser,
    )

    val smudgeBrushes: List<BrushConfig> = listOf(
        softBlender,
        fingerSmudge,
        oilSmudge,
        wetRake,
    )

    val all: List<BrushConfig> = drawingBrushes + erasers + smudgeBrushes
}
