import Foundation

/// Full pro blend mode catalog aligned with Metal shader IDs and Photoshop PSD 4-char keys.
/// Named `JottixBlendMode` to avoid collision with `SwiftUI.BlendMode`.
enum JottixBlendMode: String, CaseIterable, Codable, Identifiable {
    case normal = "NORMAL"
    case multiply = "MULTIPLY"
    case screen = "SCREEN"
    case overlay = "OVERLAY"
    case softLight = "SOFT_LIGHT"
    case hardLight = "HARD_LIGHT"
    case add = "ADD"
    case colorDodge = "COLOR_DODGE"
    case colorBurn = "COLOR_BURN"
    case darken = "DARKEN"
    case lighten = "LIGHTEN"
    case difference = "DIFFERENCE"
    case hue = "HUE"
    case saturation = "SATURATION"
    case color = "COLOR"
    case luminosity = "LUMINOSITY"

    var id: String { rawValue }

    var shaderId: Int32 {
        switch self {
        case .normal: return 0
        case .multiply: return 1
        case .screen: return 2
        case .overlay: return 3
        case .softLight: return 4
        case .hardLight: return 5
        case .add: return 6
        case .colorDodge: return 7
        case .colorBurn: return 8
        case .darken: return 9
        case .lighten: return 10
        case .difference: return 11
        case .hue: return 12
        case .saturation: return 13
        case .color: return 14
        case .luminosity: return 15
        }
    }

    var psdKey: String {
        switch self {
        case .normal: return "norm"
        case .multiply: return "mul "
        case .screen: return "scrn"
        case .overlay: return "over"
        case .softLight: return "sLit"
        case .hardLight: return "hLit"
        case .add: return "lddg"
        case .colorDodge: return "div "
        case .colorBurn: return "idiv"
        case .darken: return "dark"
        case .lighten: return "lite"
        case .difference: return "diff"
        case .hue: return "hue "
        case .saturation: return "sat "
        case .color: return "colr"
        case .luminosity: return "lum "
        }
    }

    var displayName: String {
        switch self {
        case .normal: return "Normal"
        case .multiply: return "Multiply"
        case .screen: return "Screen"
        case .overlay: return "Overlay"
        case .softLight: return "Soft Light"
        case .hardLight: return "Hard Light"
        case .add: return "Add (Linear Dodge)"
        case .colorDodge: return "Color Dodge"
        case .colorBurn: return "Color Burn"
        case .darken: return "Darken"
        case .lighten: return "Lighten"
        case .difference: return "Difference"
        case .hue: return "Hue"
        case .saturation: return "Saturation"
        case .color: return "Color"
        case .luminosity: return "Luminosity"
        }
    }

    static func fromPsdKey(_ key: String) -> JottixBlendMode {
        allCases.first { $0.psdKey == key } ?? .normal
    }
}
