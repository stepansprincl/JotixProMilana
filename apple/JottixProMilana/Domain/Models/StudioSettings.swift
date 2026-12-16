import Foundation

enum InputMode: String, Codable, CaseIterable {
    case stylusOnlyDraw = "STYLUS_ONLY_DRAW"
    case stylusAndFingerDraw = "STYLUS_AND_FINGER_DRAW"
}

enum ThemeMode: String, Codable, CaseIterable {
    case dark = "DARK"
    case light = "LIGHT"
    case system = "SYSTEM"
}

enum ActiveTool: String, Codable, CaseIterable {
    case brush
    case smudge
    case eraser
    case fill
    case eyedropper
    case select
    case transform
    case liquify
    case text
}

enum ExportFormat: String, CaseIterable, Identifiable {
    case png = "PNG"
    case jpeg = "JPG"

    var id: String { rawValue }
    var fileExtension: String { self == .png ? "png" : "jpg" }
    var label: String { rawValue }
}

struct StudioSettings: Codable, Equatable {
    var inputMode: InputMode = .stylusOnlyDraw
    var leftHandedMode: Bool = false
    var themeMode: ThemeMode = .dark
    var pinnedLayersPanel: Bool = false
    var pinnedColorPanel: Bool = false
    var showStylusHoverCursor: Bool = true
    var twoFingerUndoEnabled: Bool = true
    var threeFingerRedoEnabled: Bool = true
    var longPressEyedropperEnabled: Bool = true
    var quickShapeEnabled: Bool = true
    var fourFingerZenEnabled: Bool = true
    var threeFingerQuickMenuEnabled: Bool = true
    var fillTolerance: Float = 0.15
    var showReferenceWindow: Bool = false
    var timelapseEnabled: Bool = true
    var recentColors: [UInt32] = [
        0xFF1A1C20,
        0xFFFFFFFF,
        0xFFE63946,
        0xFFF4A261,
        0xFFE9C46A,
        0xFF2A9D8F,
        0xFF457B9D,
        0xFF6C5CE7,
    ]
}
