import Foundation

enum LiquifyMode: Int32, CaseIterable, Identifiable {
    case push = 0
    case twirlCW = 1
    case twirlCCW = 2
    case pinch = 3
    case expand = 4

    var id: Int32 { rawValue }
    var shaderId: Int32 { rawValue }
}

enum FilterTab: String, CaseIterable, Identifiable {
    case hsb
    case blurSharpen
    case curves
    case liquify

    var id: String { rawValue }
}

struct FilterPreviewParams: Equatable {
    var hueDegrees: Float = 0
    var saturation: Float = 0
    var brightness: Float = 0
    var blurRadiusPx: Float = 0
    var sharpenStrength: Float = 0
    var toneCurve: PressureCurve = .linear

    var isIdentity: Bool {
        abs(hueDegrees) < 0.01 &&
            abs(saturation) < 0.01 &&
            abs(brightness) < 0.01 &&
            blurRadiusPx < 0.01 &&
            sharpenStrength < 0.01 &&
            toneCurve == .linear
    }

    func buildToneCurveLut256() -> [UInt8] {
        var lut = [UInt8](repeating: 0, count: 256)
        for i in 0..<256 {
            let out = min(max(toneCurve.evaluate(Float(i) / 255.0), 0), 1)
            lut[i] = UInt8(min(max(Int((out * 255.0).rounded()), 0), 255))
        }
        return lut
    }
}

struct LiquifyParams: Equatable {
    var mode: LiquifyMode = .push
    var radiusPx: Float = 120
    var strength: Float = 0.55
}

struct HoverCursorState: Equatable {
    var visible: Bool = false
    var screenX: Float = 0
    var screenY: Float = 0
    var isEraserTip: Bool = false
}

struct EyedropperLoupeState: Equatable {
    var visible: Bool = false
    var screenX: Float = 0
    var screenY: Float = 0
}
