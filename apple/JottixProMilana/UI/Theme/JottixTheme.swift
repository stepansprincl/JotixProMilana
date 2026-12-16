import SwiftUI
import UIKit

struct StudioPalette {
    let isDark: Bool
    let background: Color
    let surface: Color
    let surfaceContainer: Color
    let surfaceContainerHigh: Color
    let onSurface: Color
    let onSurfaceVariant: Color
    let primary: Color
    let onPrimary: Color
    let primaryContainer: Color
    let onPrimaryContainer: Color
    let secondaryContainer: Color
    let onSecondaryContainer: Color
    let tertiary: Color
    let outline: Color
    let outlineVariant: Color
    let error: Color

    static let dark = StudioPalette(
        isDark: true,
        background: Color(hex: 0x111318),
        surface: Color(hex: 0x191C24),
        surfaceContainer: Color(hex: 0x1C202A),
        surfaceContainerHigh: Color(hex: 0x232834),
        onSurface: Color(hex: 0xF2F4F8),
        onSurfaceVariant: Color(hex: 0xA2AAB8),
        primary: Color(hex: 0x64A2FF),
        onPrimary: Color(hex: 0x07162B),
        primaryContainer: Color(hex: 0x1C355E),
        onPrimaryContainer: Color(hex: 0xDCEBFF),
        secondaryContainer: Color(hex: 0x252B38),
        onSecondaryContainer: Color(hex: 0xE5EAF4),
        tertiary: Color(hex: 0xA78BFA),
        outline: Color(hex: 0x434B5E),
        outlineVariant: Color(hex: 0x2A303E),
        error: Color(hex: 0xFF6B7A)
    )

    static let light = StudioPalette(
        isDark: false,
        background: Color(hex: 0xEDF0F5),
        surface: Color(hex: 0xFAFBFE),
        surfaceContainer: Color(hex: 0xECEFF5),
        surfaceContainerHigh: Color(hex: 0xE3E7F0),
        onSurface: Color(hex: 0x12151C),
        onSurfaceVariant: Color(hex: 0x4F5868),
        primary: Color(hex: 0x2563EB),
        onPrimary: .white,
        primaryContainer: Color(hex: 0xDCEBFF),
        onPrimaryContainer: Color(hex: 0x16357A),
        secondaryContainer: Color(hex: 0xE3E8F1),
        onSecondaryContainer: Color(hex: 0x1C2638),
        tertiary: Color(hex: 0x7C3AED),
        outline: Color(hex: 0xB3BCCB),
        outlineVariant: Color(hex: 0xD5DCE7),
        error: Color(hex: 0xDC2626)
    )
}

extension Color {
    init(hex: UInt32) {
        let a = ((hex >> 24) & 0xFF) == 0 && hex <= 0xFFFFFF ? 1.0 : Double((hex >> 24) & 0xFF) / 255.0
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: a)
    }

    init(argb: UInt32) {
        let a = Double((argb >> 24) & 0xFF) / 255.0
        let r = Double((argb >> 16) & 0xFF) / 255.0
        let g = Double((argb >> 8) & 0xFF) / 255.0
        let b = Double(argb & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: a)
    }

    var argbUInt32: UInt32 {
        let ui = UIColor(self)
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        ui.getRed(&r, green: &g, blue: &b, alpha: &a)
        let ai = UInt32(min(max(Int((a * 255).rounded()), 0), 255))
        let ri = UInt32(min(max(Int((r * 255).rounded()), 0), 255))
        let gi = UInt32(min(max(Int((g * 255).rounded()), 0), 255))
        let bi = UInt32(min(max(Int((b * 255).rounded()), 0), 255))
        return (ai << 24) | (ri << 16) | (gi << 8) | bi
    }
}

private struct StudioPaletteKey: EnvironmentKey {
    static let defaultValue: StudioPalette = .dark
}

extension EnvironmentValues {
    var studioPalette: StudioPalette {
        get { self[StudioPaletteKey.self] }
        set { self[StudioPaletteKey.self] = newValue }
    }
}

func resolveStudioColorScheme(_ mode: ThemeMode) -> ColorScheme? {
    switch mode {
    case .dark: return .dark
    case .light: return .light
    case .system: return nil
    }
}
