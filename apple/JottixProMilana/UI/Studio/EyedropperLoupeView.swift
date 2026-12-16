import SwiftUI

struct EyedropperLoupeView: View {
    let loupe: EyedropperLoupeState
    let sampledColorArgb: UInt32
    let previousColorArgb: UInt32

    var body: some View {
        if loupe.visible {
            let x = CGFloat(loupe.screenX)
            let y = max(CGFloat(loupe.screenY) - 68, 52)
            ZStack {
                Circle()
                    .trim(from: 0.5, to: 1.0)
                    .stroke(Color(argb: previousColorArgb), lineWidth: 12)
                    .frame(width: 72, height: 72)
                Circle()
                    .trim(from: 0.0, to: 0.5)
                    .stroke(Color(argb: sampledColorArgb), lineWidth: 12)
                    .frame(width: 72, height: 72)
                Circle()
                    .stroke(.white, lineWidth: 2.5)
                    .frame(width: 84, height: 84)
                Circle()
                    .stroke(.black.opacity(0.5), lineWidth: 1)
                    .frame(width: 58, height: 58)
            }
            .shadow(color: .black.opacity(0.4), radius: 8)
            .position(x: x, y: y)
            .allowsHitTesting(false)
        }
    }
}

struct HoverCursorOverlayView: View {
    let hover: HoverCursorState
    let brushSizePx: Float
    let scale: Float

    var body: some View {
        if hover.visible {
            let d = max(CGFloat(brushSizePx * scale), 6)
            Circle()
                .stroke(hover.isEraserTip ? Color.pink.opacity(0.85) : Color.white.opacity(0.9), lineWidth: 1.4)
                .background(Circle().stroke(Color.black.opacity(0.45), lineWidth: 2.4))
                .frame(width: d, height: d)
                .position(x: CGFloat(hover.screenX), y: CGFloat(hover.screenY))
                .allowsHitTesting(false)
        }
    }
}

struct ColorDropOverlayView: View {
    let state: ColorDropState
    let colorArgb: UInt32
    @Environment(\.studioPalette) private var palette

    var body: some View {
        if state.isDragging {
            ZStack {
                // Floating color drop orb
                Circle()
                    .fill(Color(argb: colorArgb))
                    .frame(width: 44, height: 44)
                    .overlay(Circle().stroke(.white, lineWidth: 3))
                    .shadow(color: .black.opacity(0.4), radius: 6)
                    .position(x: CGFloat(state.screenX), y: CGFloat(state.screenY) - 24)

                // Tolerance pill
                VStack(spacing: 4) {
                    Text(L10n.str("color_drop_hint"))
                        .font(.caption.weight(.semibold))
                    if state.isAdjustingTolerance {
                        Text(L10n.fmt("color_drop_tolerance", Int((state.tolerance * 100).rounded())))
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(palette.primary)
                        ProgressView(value: Double(state.tolerance), total: 0.75)
                            .tint(palette.primary)
                            .frame(width: 140)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(palette.surface.opacity(0.95), in: Capsule())
                .position(x: CGFloat(state.screenX), y: max(CGFloat(state.screenY) - 82, 54))
            }
            .allowsHitTesting(false)
        }
    }
}
