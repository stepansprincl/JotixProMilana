import SwiftUI

struct SideSlidersView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette

    var body: some View {
        let brush = viewModel.currentToolBrush
        VStack(spacing: 14) {
            verticalSlider(
                label: "\(Int(brush.sizePx.rounded()))px",
                icon: "circle.fill",
                value: normalizedSize(brush),
                onChange: { norm in
                    let minS = brush.minSizePx
                    let maxS = brush.maxSizePx
                    let nextSize = minS + (maxS - minS) * pow(norm, 2)
                    viewModel.updateCurrentBrush { $0.sizePx = nextSize }
                }
            )

            Rectangle()
                .fill(palette.outlineVariant.opacity(0.6))
                .frame(width: 24, height: 1)

            verticalSlider(
                label: "\(Int((brush.opacity * 100).rounded()))%",
                icon: "circle.lefthalf.filled",
                value: brush.opacity,
                onChange: { norm in
                    viewModel.updateCurrentBrush { $0.opacity = norm }
                }
            )
        }
        .padding(.vertical, 12)
        .padding(.horizontal, 6)
        .background(palette.surface.opacity(0.90), in: RoundedRectangle(cornerRadius: 18))
        .overlay(
            RoundedRectangle(cornerRadius: 18)
                .stroke(palette.outlineVariant.opacity(0.65), lineWidth: 1)
        )
    }

    private func normalizedSize(_ brush: BrushConfig) -> Float {
        let span = max(brush.maxSizePx - brush.minSizePx, 1)
        let linear = min(max((brush.sizePx - brush.minSizePx) / span, 0), 1)
        return sqrt(linear)
    }

    private func verticalSlider(
        label: String,
        icon: String,
        value: Float,
        onChange: @escaping (Float) -> Void
    ) -> some View {
        VStack(spacing: 6) {
            Text(label)
                .font(.system(size: 10, weight: .semibold, design: .monospaced))
                .foregroundStyle(palette.onSurfaceVariant)
                .frame(width: 40)

            GeometryReader { geo in
                let h = max(geo.size.height, 1)
                let clamped = CGFloat(min(max(value, 0), 1))
                let fillH = h * clamped
                ZStack(alignment: .bottom) {
                    Capsule()
                        .fill(palette.surfaceContainerHigh)
                        .frame(width: 10, height: h)
                    Capsule()
                        .fill(palette.primary)
                        .frame(width: 10, height: max(fillH, 8))
                    Circle()
                        .fill(.white)
                        .frame(width: 18, height: 18)
                        .shadow(color: .black.opacity(0.35), radius: 2, y: 1)
                        .offset(y: -min(max(fillH - 9, 0), h - 18))
                }
                .frame(maxWidth: .infinity)
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { drag in
                            let norm = Float(1.0 - (drag.location.y / h))
                            onChange(min(max(norm, 0), 1))
                        }
                )
            }
            .frame(width: 34, height: 132)

            Image(systemName: icon)
                .font(.caption2)
                .foregroundStyle(palette.onSurfaceVariant)
        }
    }
}
