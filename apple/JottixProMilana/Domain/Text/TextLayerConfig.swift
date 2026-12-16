import Foundation
import UIKit
import CoreGraphics

enum TextFontFamily: String, CaseIterable, Identifiable {
    case sans = "SANS"
    case serif = "SERIF"
    case monospace = "MONOSPACE"
    case cursive = "CURSIVE"

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .sans: return "Sans"
        case .serif: return "Serif"
        case .monospace: return "Mono"
        case .cursive: return "Script"
        }
    }
}

enum TextAlignOption: String, CaseIterable, Identifiable {
    case left = "LEFT"
    case center = "CENTER"
    case right = "RIGHT"

    var id: String { rawValue }
}

struct TextLayerConfig: Equatable {
    var text: String = ""
    var fontFamily: TextFontFamily = .sans
    var fontSizePx: Float = 72
    var isBold: Bool = false
    var isItalic: Bool = false
    var align: TextAlignOption = .left
    var letterSpacing: Float = 0
    var colorArgb: UInt32 = 0xFF000000
    var canvasX: Float = 120
    var canvasY: Float = 120
}

enum TextLayerRenderer {
    /// Renders text into a premultiplied RGBA8 top-down byte buffer (`width * height * 4`).
    static func renderToRGBA(
        config: TextLayerConfig,
        canvasWidth: Int,
        canvasHeight: Int
    ) -> [UInt8] {
        let safeW = max(canvasWidth, 1)
        let safeH = max(canvasHeight, 1)
        var rgba = [UInt8](repeating: 0, count: safeW * safeH * 4)
        if config.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return rgba
        }

        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
        guard let ctx = CGContext(
            data: &rgba,
            width: safeW,
            height: safeH,
            bitsPerComponent: 8,
            bytesPerRow: safeW * 4,
            space: colorSpace,
            bitmapInfo: bitmapInfo
        ) else {
            return rgba
        }

        let fontSize = CGFloat(min(max(config.fontSizePx, 8), 1024))
        let font = resolveFont(family: config.fontFamily, size: fontSize, bold: config.isBold, italic: config.isItalic)

        let a = CGFloat((config.colorArgb >> 24) & 0xFF) / 255.0
        let r = CGFloat((config.colorArgb >> 16) & 0xFF) / 255.0
        let g = CGFloat((config.colorArgb >> 8) & 0xFF) / 255.0
        let b = CGFloat(config.colorArgb & 0xFF) / 255.0
        let uiColor = UIColor(red: r, green: g, blue: b, alpha: a)

        let paragraph = NSMutableParagraphStyle()
        switch config.align {
        case .left: paragraph.alignment = .left
        case .center: paragraph.alignment = .center
        case .right: paragraph.alignment = .right
        }

        let kern = CGFloat(min(max(config.letterSpacing, -0.2), 1.0)) * fontSize
        let attrs: [NSAttributedString.Key: Any] = [
            .font: font,
            .foregroundColor: uiColor,
            .paragraphStyle: paragraph,
            .kern: kern,
        ]
        let attrString = NSAttributedString(string: config.text, attributes: attrs)

        let margin: CGFloat = 16
        let cx = CGFloat(config.canvasX)
        let cy = CGFloat(config.canvasY)
        let layoutWidth: CGFloat
        let drawX: CGFloat
        switch config.align {
        case .left:
            layoutWidth = min(max(CGFloat(safeW) - cx - margin, 64), CGFloat(safeW))
            drawX = cx
        case .right:
            layoutWidth = min(max(cx - margin, 64), CGFloat(safeW))
            drawX = cx - layoutWidth
        case .center:
            let halfSpan = min(cx, CGFloat(safeW) - cx)
            if halfSpan >= 64 {
                layoutWidth = min(max(halfSpan * 2, 64), CGFloat(safeW))
            } else {
                layoutWidth = min(max(CGFloat(safeW) - margin * 2, 64), CGFloat(safeW))
            }
            drawX = cx - layoutWidth * 0.5
        }

        // Flip UIKit coordinate system (top-down) onto CoreGraphics context
        UIGraphicsPushContext(ctx)
        ctx.saveGState()
        ctx.translateBy(x: 0, y: CGFloat(safeH))
        ctx.scaleBy(x: 1, y: -1)
        let rect = CGRect(x: drawX, y: cy, width: layoutWidth, height: CGFloat(safeH) - cy)
        attrString.draw(with: rect, options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil)
        ctx.restoreGState()
        UIGraphicsPopContext()

        return rgba
    }

    private static func resolveFont(family: TextFontFamily, size: CGFloat, bold: Bool, italic: Bool) -> UIFont {
        let base: UIFont
        switch family {
        case .sans:
            base = UIFont.systemFont(ofSize: size, weight: bold ? .bold : .regular)
        case .serif:
            base = UIFont(name: bold ? "Georgia-Bold" : "Georgia", size: size)
                ?? UIFont.systemFont(ofSize: size, weight: bold ? .bold : .regular)
        case .monospace:
            base = UIFont.monospacedSystemFont(ofSize: size, weight: bold ? .bold : .regular)
        case .cursive:
            base = UIFont(name: bold ? "SnellRoundhand-Bold" : "SnellRoundhand", size: size)
                ?? UIFont(name: "BradleyHandITCTT-Bold", size: size)
                ?? UIFont.italicSystemFont(ofSize: size)
        }

        var traits: UIFontDescriptor.SymbolicTraits = []
        if bold { traits.insert(.traitBold) }
        if italic { traits.insert(.traitItalic) }
        if !traits.isEmpty, let desc = base.fontDescriptor.withSymbolicTraits(traits) {
            return UIFont(descriptor: desc, size: size)
        }
        return base
    }
}
