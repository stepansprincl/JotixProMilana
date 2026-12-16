import Foundation

enum GuideMode: String, Codable, CaseIterable {
    case none = "NONE"
    case grid2D = "GRID_2D"
    case symmetryVertical = "SYMMETRY_VERTICAL"
    case symmetryHorizontal = "SYMMETRY_HORIZONTAL"
    case symmetryQuadrant = "SYMMETRY_QUADRANT"
    case symmetryRadial = "SYMMETRY_RADIAL"
    case perspective1Pt = "PERSPECTIVE_1PT"
    case perspective2Pt = "PERSPECTIVE_2PT"
}

struct NormalizedPoint: Codable, Equatable, Hashable {
    var x: Float = 0.5
    var y: Float = 0.5

    func toCanvasX(_ canvasWidth: Int) -> Float { x * Float(canvasWidth) }
    func toCanvasY(_ canvasHeight: Int) -> Float { y * Float(canvasHeight) }
}

struct DrawingGuideConfig: Codable, Equatable {
    var mode: GuideMode = .none
    var gridSpacingPx: Float = 64
    var centerXNorm: Float = 0.5
    var centerYNorm: Float = 0.5
    var radialSegments: Int = 8
    var radialRotationalOnly: Bool = false
    var vanishingPoint1Norm: NormalizedPoint = NormalizedPoint(x: 0.5, y: 0.5)
    var vanishingPoint2Norm: NormalizedPoint = NormalizedPoint(x: 0.85, y: 0.5)
    var assistedDrawing: Bool = false
    var quickShapeEnabled: Bool = true
    var opacity: Float = 0.55

    static let minGridSpacingPx: Float = 8
    static let maxGridSpacingPx: Float = 512
    static let minRadialSegments = 3
    static let maxRadialSegments = 16
    static let minVpNorm: Float = -2
    static let maxVpNorm: Float = 3
    static let minOpacity: Float = 0.05
    static let maxOpacity: Float = 1

    var isSymmetryMode: Bool {
        switch mode {
        case .symmetryVertical, .symmetryHorizontal, .symmetryQuadrant, .symmetryRadial:
            return true
        default:
            return false
        }
    }

    var isPerspectiveMode: Bool {
        mode == .perspective1Pt || mode == .perspective2Pt
    }

    var isAssistableMode: Bool {
        mode == .grid2D || isPerspectiveMode
    }

    func clamped() -> DrawingGuideConfig {
        var copy = self
        copy.gridSpacingPx = min(max(gridSpacingPx, Self.minGridSpacingPx), Self.maxGridSpacingPx)
        copy.centerXNorm = min(max(centerXNorm, 0), 1)
        copy.centerYNorm = min(max(centerYNorm, 0), 1)
        copy.radialSegments = min(max(radialSegments, Self.minRadialSegments), Self.maxRadialSegments)
        copy.vanishingPoint1Norm = NormalizedPoint(
            x: min(max(vanishingPoint1Norm.x, Self.minVpNorm), Self.maxVpNorm),
            y: min(max(vanishingPoint1Norm.y, Self.minVpNorm), Self.maxVpNorm)
        )
        copy.vanishingPoint2Norm = NormalizedPoint(
            x: min(max(vanishingPoint2Norm.x, Self.minVpNorm), Self.maxVpNorm),
            y: min(max(vanishingPoint2Norm.y, Self.minVpNorm), Self.maxVpNorm)
        )
        copy.opacity = min(max(opacity, Self.minOpacity), Self.maxOpacity)
        return copy
    }

    func withMode(_ newMode: GuideMode) -> DrawingGuideConfig {
        if newMode == mode { return self }
        var copy = self
        copy.mode = newMode
        switch newMode {
        case .perspective1Pt:
            if mode == .perspective2Pt {
                copy.vanishingPoint1Norm = NormalizedPoint(
                    x: 0.5,
                    y: (vanishingPoint1Norm.y + vanishingPoint2Norm.y) * 0.5
                )
            }
        case .perspective2Pt:
            if vanishingPoint1Norm == NormalizedPoint(x: 0.5, y: 0.5) {
                copy.vanishingPoint1Norm = NormalizedPoint(x: 0.15, y: 0.5)
            }
            if copy.vanishingPoint2Norm == copy.vanishingPoint1Norm {
                copy.vanishingPoint2Norm = NormalizedPoint(x: 0.85, y: 0.5)
            }
        default:
            break
        }
        return copy
    }
}
