import Foundation

enum BrushCategory: String, Codable, CaseIterable {
    case sketching = "SKETCHING"
    case inking = "INKING"
    case painting = "PAINTING"
    case airbrush = "AIRBRUSH"
    case calligraphy = "CALLIGRAPHY"
    case eraser = "ERASER"
    case smudge = "SMUDGE"
}

enum BrushTipType: Int32, Codable, CaseIterable {
    case round = 0
    case pencilGrain = 1
    case flatChisel = 2
    case softAirbrush = 3
    case bristle = 4

    var shaderTipId: Int32 { rawValue }
}

struct BrushConfig: Codable, Equatable, Identifiable, Hashable {
    var id: String
    var name: String
    var category: BrushCategory
    var tipType: BrushTipType = .round
    var isEraser: Bool = false
    var sizePx: Float = 24
    var minSizePx: Float = 1
    var maxSizePx: Float = 400
    var opacity: Float = 1
    var flow: Float = 0.85
    var hardness: Float = 0.85
    var spacing: Float = 0.12
    var scatter: Float = 0
    var angleDegrees: Float = 0
    var aspectRatio: Float = 1
    var followStrokeAngle: Bool = false
    var streamLine: Float = 0.25
    var pressureSizeSensitivity: Float = 0.75
    var pressureOpacitySensitivity: Float = 0.25
    var tiltSizeSensitivity: Float = 0
    var grainStrength: Float = 0
    var taperStart: Float = 0
    var taperEnd: Float = 0
    var pressureSizeCurve: PressureCurve = .linear
    var pressureOpacityCurve: PressureCurve = .linear
    var isSmudge: Bool = false
    var smudgeStrength: Float = 0.7
    var smudgePull: Float = 0.6
    var grainScale: Float = 1.0
    var isCustom: Bool = false

    func clamped() -> BrushConfig {
        var copy = self
        copy.sizePx = min(max(sizePx, minSizePx), maxSizePx)
        copy.opacity = min(max(opacity, 0.01), 1)
        copy.flow = min(max(flow, 0.02), 1)
        copy.hardness = min(max(hardness, 0), 1)
        copy.spacing = min(max(spacing, 0.03), 1.5)
        copy.scatter = min(max(scatter, 0), 1)
        let modAngle = angleDegrees.truncatingRemainder(dividingBy: 360)
        copy.angleDegrees = modAngle < 0 ? modAngle + 360 : modAngle
        copy.aspectRatio = min(max(aspectRatio, 0.1), 1)
        copy.streamLine = min(max(streamLine, 0), 0.92)
        copy.pressureSizeSensitivity = min(max(pressureSizeSensitivity, 0), 1)
        copy.pressureOpacitySensitivity = min(max(pressureOpacitySensitivity, 0), 1)
        copy.tiltSizeSensitivity = min(max(tiltSizeSensitivity, 0), 1)
        copy.grainStrength = min(max(grainStrength, 0), 1)
        copy.taperStart = min(max(taperStart, 0), 1)
        copy.taperEnd = min(max(taperEnd, 0), 1)
        copy.pressureSizeCurve = pressureSizeCurve.normalized()
        copy.pressureOpacityCurve = pressureOpacityCurve.normalized()
        copy.smudgeStrength = min(max(smudgeStrength, 0.05), 1)
        copy.smudgePull = min(max(smudgePull, 0.05), 1)
        copy.grainScale = min(max(grainScale, 0.25), 4.0)
        return copy
    }
}

enum DefaultBrushes {
    static let hbPencil = BrushConfig(
        id: "sketch_hb_pencil",
        name: "HB Pencil",
        category: .sketching,
        tipType: .pencilGrain,
        sizePx: 10,
        minSizePx: 1,
        maxSizePx: 80,
        opacity: 0.88,
        flow: 0.45,
        hardness: 0.65,
        spacing: 0.08,
        streamLine: 0.15,
        pressureSizeSensitivity: 0.45,
        pressureOpacitySensitivity: 0.7,
        tiltSizeSensitivity: 0.85,
        grainStrength: 0.55
    )

    static let soft6BPencil = BrushConfig(
        id: "sketch_6b_pencil",
        name: "6B Shading Pencil",
        category: .sketching,
        tipType: .pencilGrain,
        sizePx: 22,
        minSizePx: 2,
        maxSizePx: 140,
        opacity: 0.92,
        flow: 0.38,
        hardness: 0.4,
        spacing: 0.07,
        streamLine: 0.18,
        pressureSizeSensitivity: 0.55,
        pressureOpacitySensitivity: 0.75,
        tiltSizeSensitivity: 0.95,
        grainStrength: 0.72
    )

    static let technicalPen = BrushConfig(
        id: "ink_technical_pen",
        name: "Technical Pen",
        category: .inking,
        tipType: .round,
        sizePx: 12,
        minSizePx: 1,
        maxSizePx: 180,
        opacity: 1,
        flow: 1,
        hardness: 0.96,
        spacing: 0.06,
        streamLine: 0.48,
        pressureSizeSensitivity: 0.7,
        pressureOpacitySensitivity: 0.05
    )

    static let studioInk = BrushConfig(
        id: "ink_studio_pen",
        name: "Studio Ink",
        category: .inking,
        tipType: .round,
        sizePx: 18,
        minSizePx: 1,
        maxSizePx: 220,
        opacity: 1,
        flow: 1,
        hardness: 0.92,
        spacing: 0.05,
        streamLine: 0.62,
        pressureSizeSensitivity: 0.88,
        pressureOpacitySensitivity: 0.1
    )

    static let calligraphyMonoline = BrushConfig(
        id: "calligraphy_chisel",
        name: "Calligraphy Nib",
        category: .calligraphy,
        tipType: .flatChisel,
        sizePx: 28,
        minSizePx: 2,
        maxSizePx: 240,
        opacity: 1,
        flow: 1,
        hardness: 0.94,
        spacing: 0.04,
        angleDegrees: 35,
        aspectRatio: 0.24,
        streamLine: 0.68,
        pressureSizeSensitivity: 0.65,
        pressureOpacitySensitivity: 0.05
    )

    static let hardRoundPaint = BrushConfig(
        id: "paint_hard_round",
        name: "Hard Round",
        category: .painting,
        tipType: .round,
        sizePx: 42,
        minSizePx: 2,
        maxSizePx: 400,
        opacity: 1,
        flow: 0.72,
        hardness: 0.85,
        spacing: 0.09,
        streamLine: 0.2,
        pressureSizeSensitivity: 0.65,
        pressureOpacitySensitivity: 0.55
    )

    static let bristlePaint = BrushConfig(
        id: "paint_bristle_flat",
        name: "Bristle Oil",
        category: .painting,
        tipType: .bristle,
        sizePx: 56,
        minSizePx: 4,
        maxSizePx: 400,
        opacity: 0.95,
        flow: 0.55,
        hardness: 0.72,
        spacing: 0.08,
        aspectRatio: 0.45,
        followStrokeAngle: true,
        streamLine: 0.25,
        pressureSizeSensitivity: 0.5,
        pressureOpacitySensitivity: 0.6,
        grainStrength: 0.65
    )

    static let softAirbrush = BrushConfig(
        id: "airbrush_soft",
        name: "Soft Airbrush",
        category: .airbrush,
        tipType: .softAirbrush,
        sizePx: 110,
        minSizePx: 6,
        maxSizePx: 500,
        opacity: 0.85,
        flow: 0.16,
        hardness: 0.05,
        spacing: 0.12,
        streamLine: 0.2,
        pressureSizeSensitivity: 0.35,
        pressureOpacitySensitivity: 0.85
    )

    static let hardEraser = BrushConfig(
        id: "eraser_hard",
        name: "Hard Eraser",
        category: .eraser,
        tipType: .round,
        isEraser: true,
        sizePx: 48,
        minSizePx: 2,
        maxSizePx: 500,
        opacity: 1,
        flow: 1,
        hardness: 0.92,
        spacing: 0.08,
        streamLine: 0.2,
        pressureSizeSensitivity: 0.3,
        pressureOpacitySensitivity: 0
    )

    static let softEraser = BrushConfig(
        id: "eraser_soft",
        name: "Soft Eraser",
        category: .eraser,
        tipType: .softAirbrush,
        isEraser: true,
        sizePx: 90,
        minSizePx: 4,
        maxSizePx: 500,
        opacity: 0.9,
        flow: 0.28,
        hardness: 0.12,
        spacing: 0.1,
        streamLine: 0.18,
        pressureSizeSensitivity: 0.3,
        pressureOpacitySensitivity: 0.7
    )

    static let softBlender = BrushConfig(
        id: "smudge_soft_blender",
        name: "Soft Blender",
        category: .smudge,
        tipType: .softAirbrush,
        sizePx: 72,
        minSizePx: 6,
        maxSizePx: 400,
        opacity: 0.9,
        flow: 0.65,
        hardness: 0.12,
        spacing: 0.08,
        streamLine: 0.2,
        pressureSizeSensitivity: 0.35,
        pressureOpacitySensitivity: 0.65,
        isSmudge: true,
        smudgeStrength: 0.65,
        smudgePull: 0.55,
        grainScale: 1.0
    )

    static let fingerSmudge = BrushConfig(
        id: "smudge_finger",
        name: "Finger Smudge",
        category: .smudge,
        tipType: .round,
        sizePx: 48,
        minSizePx: 4,
        maxSizePx: 350,
        opacity: 1,
        flow: 0.85,
        hardness: 0.55,
        spacing: 0.06,
        streamLine: 0.22,
        pressureSizeSensitivity: 0.45,
        pressureOpacitySensitivity: 0.4,
        isSmudge: true,
        smudgeStrength: 0.82,
        smudgePull: 0.78,
        grainScale: 1.0
    )

    static let oilSmudge = BrushConfig(
        id: "smudge_oil",
        name: "Oil Smudge",
        category: .smudge,
        tipType: .bristle,
        sizePx: 64,
        minSizePx: 6,
        maxSizePx: 400,
        opacity: 0.95,
        flow: 0.75,
        hardness: 0.65,
        spacing: 0.07,
        aspectRatio: 0.55,
        followStrokeAngle: true,
        streamLine: 0.25,
        pressureSizeSensitivity: 0.5,
        pressureOpacitySensitivity: 0.55,
        grainStrength: 0.55,
        isSmudge: true,
        smudgeStrength: 0.75,
        smudgePull: 0.68,
        grainScale: 1.2
    )

    static let wetRake = BrushConfig(
        id: "smudge_wet_rake",
        name: "Wet Rake",
        category: .smudge,
        tipType: .bristle,
        sizePx: 54,
        minSizePx: 6,
        maxSizePx: 360,
        opacity: 0.92,
        flow: 0.8,
        hardness: 0.8,
        spacing: 0.06,
        aspectRatio: 0.38,
        followStrokeAngle: true,
        streamLine: 0.3,
        pressureSizeSensitivity: 0.4,
        pressureOpacitySensitivity: 0.5,
        grainStrength: 0.75,
        isSmudge: true,
        smudgeStrength: 0.88,
        smudgePull: 0.85,
        grainScale: 1.6
    )

    static let drawingBrushes: [BrushConfig] = [
        hbPencil, soft6BPencil, technicalPen, studioInk,
        calligraphyMonoline, hardRoundPaint, bristlePaint, softAirbrush,
    ]

    static let erasers: [BrushConfig] = [
        hardEraser, softEraser,
    ]

    static let smudgeBrushes: [BrushConfig] = [
        softBlender, fingerSmudge, oilSmudge, wetRake,
    ]

    static let all: [BrushConfig] = drawingBrushes + erasers + smudgeBrushes
}
