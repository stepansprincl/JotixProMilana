import SwiftUI
import UIKit

struct ColorPanelView: View {
    @ObservedObject var viewModel: StudioViewModel
    let canPin: Bool
    @Environment(\.studioPalette) private var palette

    @State private var hue: CGFloat = 0
    @State private var sat: CGFloat = 0
    @State private var bri: CGFloat = 0.12

    private let studioPaletteColors: [UInt32] = [
        0xFF0E1118, 0xFF334155, 0xFF94A3B8, 0xFFFFFFFF,
        0xFFE63946, 0xFFF97316, 0xFFE9C46A, 0xFF2A9D8F,
        0xFF06B6D4, 0xFF3B82F6, 0xFF6C5CE7, 0xFFEC4899,
    ]

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(L10n.str("color_panel_title"))
                    .font(.headline)
                    .foregroundStyle(palette.onSurface)
                Spacer()

                // Draggable ColorDrop swatch
                RoundedRectangle(cornerRadius: 8)
                    .fill(Color(argb: viewModel.selectedColorArgb))
                    .frame(width: 44, height: 26)
                    .overlay(RoundedRectangle(cornerRadius: 8).stroke(Color.white.opacity(0.6), lineWidth: 1.5))
                    .gesture(
                        DragGesture(minimumDistance: 6, coordinateSpace: .global)
                            .onChanged { val in
                                if !viewModel.colorDropState.isDragging {
                                    viewModel.startColorDrop(at: val.location)
                                } else {
                                    viewModel.updateColorDrop(to: val.location)
                                }
                            }
                            .onEnded { _ in
                                viewModel.commitColorDrop()
                            }
                    )

                if canPin {
                    Button {
                        viewModel.updateSettings { $0.pinnedColorPanel.toggle() }
                    } label: {
                        Image(systemName: viewModel.settings.pinnedColorPanel ? "pin.fill" : "pin")
                            .foregroundStyle(viewModel.settings.pinnedColorPanel ? palette.primary : palette.onSurfaceVariant)
                    }
                    .accessibilityLabel(L10n.str("pin_panel"))
                }
            }

            // Saturation / Brightness Square
            satBriSquare

            // Hue Slider
            hueSlider

            // Quick Native ColorPicker & Hex
            HStack {
                ColorPicker("", selection: Binding(
                    get: { Color(argb: viewModel.selectedColorArgb) },
                    set: { newCol in
                        viewModel.selectColor(newCol.argbUInt32, recordRecent: true)
                        syncHsbFromSelected()
                    }
                ), supportsOpacity: false)
                .labelsHidden()

                Text(hexString(viewModel.selectedColorArgb))
                    .font(.system(.caption, design: .monospaced).weight(.semibold))
                    .foregroundStyle(palette.onSurfaceVariant)

                Spacer()

                Text(L10n.str("color_drop_drag_hint"))
                    .font(.caption2)
                    .foregroundStyle(palette.onSurfaceVariant)
                    .lineLimit(1)
            }

            Divider()

            Text(L10n.str("recent_colors"))
                .font(.caption.weight(.semibold))
                .foregroundStyle(palette.onSurfaceVariant)
            swatchGrid(viewModel.settings.recentColors)

            Text(L10n.str("studio_palette"))
                .font(.caption.weight(.semibold))
                .foregroundStyle(palette.onSurfaceVariant)
            swatchGrid(studioPaletteColors)
        }
        .padding(14)
        .frame(width: 286)
        .background(palette.surface, in: RoundedRectangle(cornerRadius: 18))
        .overlay(RoundedRectangle(cornerRadius: 18).stroke(palette.outlineVariant, lineWidth: 1))
        .shadow(color: .black.opacity(0.25), radius: 12, y: 4)
        .onAppear { syncHsbFromSelected() }
        .onChange(of: viewModel.selectedColorArgb) { _, _ in syncHsbFromSelected() }
    }

    private var satBriSquare: some View {
        GeometryReader { geo in
            let w = max(geo.size.width, 1)
            let h = max(geo.size.height, 1)
            ZStack {
                Color(hue: hue, saturation: 1, brightness: 1)
                LinearGradient(colors: [.white, .clear], startPoint: .leading, endPoint: .trailing)
                LinearGradient(colors: [.clear, .black], startPoint: .top, endPoint: .bottom)

                Circle()
                    .stroke(.white, lineWidth: 2.5)
                    .shadow(color: .black.opacity(0.5), radius: 2)
                    .frame(width: 18, height: 18)
                    .position(x: sat * w, y: (1 - bri) * h)
            }
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { val in
                        sat = min(max(val.location.x / w, 0), 1)
                        bri = min(max(1 - val.location.y / h, 0), 1)
                        applyHsb(recordRecent: false)
                    }
                    .onEnded { _ in
                        applyHsb(recordRecent: true)
                    }
            )
        }
        .frame(height: 150)
    }

    private var hueSlider: some View {
        GeometryReader { geo in
            let w = max(geo.size.width, 1)
            ZStack(alignment: .leading) {
                LinearGradient(
                    colors: stride(from: 0.0, through: 1.0, by: 0.1).map { Color(hue: $0, saturation: 1, brightness: 1) },
                    startPoint: .leading,
                    endPoint: .trailing
                )
                .clipShape(Capsule())

                Circle()
                    .fill(Color(hue: hue, saturation: 1, brightness: 1))
                    .overlay(Circle().stroke(.white, lineWidth: 2))
                    .shadow(color: .black.opacity(0.35), radius: 2)
                    .frame(width: 20, height: 20)
                    .offset(x: min(max(hue * w - 10, 0), w - 20))
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { val in
                        hue = min(max(val.location.x / w, 0), 1)
                        applyHsb(recordRecent: false)
                    }
                    .onEnded { _ in
                        applyHsb(recordRecent: true)
                    }
            )
        }
        .frame(height: 20)
    }

    private func swatchGrid(_ colors: [UInt32]) -> some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 6), spacing: 6) {
            ForEach(Array(colors.enumerated()), id: \.offset) { _, argb in
                let isSel = argb == viewModel.selectedColorArgb
                Circle()
                    .fill(Color(argb: argb))
                    .frame(width: 28, height: 28)
                    .overlay(
                        Circle().stroke(isSel ? palette.primary : palette.outlineVariant, lineWidth: isSel ? 2.5 : 1)
                    )
                    .onTapGesture {
                        viewModel.selectColor(argb, recordRecent: true)
                    }
            }
        }
    }

    private func syncHsbFromSelected() {
        let ui = UIColor(Color(argb: viewModel.selectedColorArgb))
        var h: CGFloat = 0, s: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        if ui.getHue(&h, saturation: &s, brightness: &b, alpha: &a) {
            hue = h
            sat = s
            bri = b
        }
    }

    private func applyHsb(recordRecent: Bool) {
        let ui = UIColor(hue: hue, saturation: sat, brightness: bri, alpha: 1)
        let argb = Color(uiColor: ui).argbUInt32
        viewModel.selectColor(argb, recordRecent: recordRecent)
    }

    private func hexString(_ argb: UInt32) -> String {
        String(format: "#%06X", argb & 0xFFFFFF)
    }
}
