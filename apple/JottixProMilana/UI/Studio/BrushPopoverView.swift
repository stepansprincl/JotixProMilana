import SwiftUI

struct BrushPopoverView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette
    @State private var showStudioControls = false

    private var visibleBrushes: [BrushConfig] {
        switch viewModel.activeTool {
        case .eraser:
            return viewModel.brushes.filter { $0.isEraser }
        case .smudge:
            return viewModel.brushes.filter { $0.isSmudge }
        default:
            return viewModel.brushes.filter { !$0.isEraser && !$0.isSmudge }
        }
    }

    private var headerTitle: String {
        switch viewModel.activeTool {
        case .eraser: return L10n.str("eraser_library")
        case .smudge: return L10n.str("smudge_library")
        default: return L10n.str("brush_library")
        }
    }

    var body: some View {
        let current = viewModel.currentToolBrush
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(headerTitle)
                    .font(.headline)
                    .foregroundStyle(palette.onSurface)
                Spacer()
                Button {
                    showStudioControls.toggle()
                } label: {
                    Image(systemName: showStudioControls ? "list.bullet" : "slider.horizontal.3")
                        .foregroundStyle(palette.primary)
                }
                Button {
                    viewModel.duplicateCurrentBrush()
                } label: {
                    Image(systemName: "plus.square.on.square")
                        .foregroundStyle(palette.onSurface)
                }
                if !current.isCustom {
                    Button {
                        viewModel.resetCurrentBrush()
                    } label: {
                        Image(systemName: "arrow.counterclockwise")
                            .foregroundStyle(palette.onSurfaceVariant)
                    }
                }
            }

            Divider()

            if showStudioControls {
                brushStudioEditor(current)
            } else {
                ScrollView {
                    LazyVStack(spacing: 6) {
                        ForEach(visibleBrushes) { brush in
                            let selected = brush.id == current.id
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(brush.name)
                                        .font(.subheadline.weight(.medium))
                                        .foregroundStyle(selected ? palette.onPrimary : palette.onSurface)
                                    Text("\(Int(brush.sizePx)) px • \(Int(brush.opacity * 100))%")
                                        .font(.caption2)
                                        .foregroundStyle(selected ? palette.onPrimary.opacity(0.8) : palette.onSurfaceVariant)
                                }
                                Spacer()
                                if brush.isCustom {
                                    Button(role: .destructive) {
                                        viewModel.deleteCustomBrush(brush.id)
                                    } label: {
                                        Image(systemName: "trash")
                                            .font(.caption)
                                    }
                                }
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 9)
                            .background(selected ? palette.primary : palette.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 10))
                            .contentShape(Rectangle())
                            .onTapGesture {
                                viewModel.selectBrush(brush)
                            }
                        }
                    }
                }
                .frame(maxHeight: 340)
            }
        }
        .padding(14)
        .frame(width: 310)
        .background(palette.surface, in: RoundedRectangle(cornerRadius: 18))
        .overlay(RoundedRectangle(cornerRadius: 18).stroke(palette.outlineVariant, lineWidth: 1))
        .shadow(color: .black.opacity(0.28), radius: 14, y: 6)
    }

    private func brushStudioEditor(_ brush: BrushConfig) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                sliderRow(L10n.str("brush_flow"), value: brush.flow, range: 0.02...1.0) { v in
                    viewModel.updateCurrentBrush { $0.flow = v }
                }
                sliderRow(L10n.str("brush_hardness"), value: brush.hardness, range: 0...1) { v in
                    viewModel.updateCurrentBrush { $0.hardness = v }
                }
                sliderRow(L10n.str("brush_spacing"), value: brush.spacing, range: 0.03...1.0) { v in
                    viewModel.updateCurrentBrush { $0.spacing = v }
                }
                sliderRow(L10n.str("brush_streamline"), value: brush.streamLine, range: 0...0.92) { v in
                    viewModel.updateCurrentBrush { $0.streamLine = v }
                }
                sliderRow(L10n.str("brush_pressure_size"), value: brush.pressureSizeSensitivity, range: 0...1) { v in
                    viewModel.updateCurrentBrush { $0.pressureSizeSensitivity = v }
                }
                sliderRow(L10n.str("brush_pressure_opacity"), value: brush.pressureOpacitySensitivity, range: 0...1) { v in
                    viewModel.updateCurrentBrush { $0.pressureOpacitySensitivity = v }
                }
                sliderRow(L10n.str("brush_tilt_shading"), value: brush.tiltSizeSensitivity, range: 0...1) { v in
                    viewModel.updateCurrentBrush { $0.tiltSizeSensitivity = v }
                }
                sliderRow(L10n.str("brush_grain"), value: brush.grainStrength, range: 0...1) { v in
                    viewModel.updateCurrentBrush { $0.grainStrength = v }
                }
                sliderRow(L10n.str("brush_scatter"), value: brush.scatter, range: 0...1) { v in
                    viewModel.updateCurrentBrush { $0.scatter = v }
                }
                sliderRow(L10n.str("brush_taper_start"), value: brush.taperStart, range: 0...1) { v in
                    viewModel.updateCurrentBrush { $0.taperStart = v }
                }
                sliderRow(L10n.str("brush_taper_end"), value: brush.taperEnd, range: 0...1) { v in
                    viewModel.updateCurrentBrush { $0.taperEnd = v }
                }
                if brush.isSmudge {
                    sliderRow(L10n.str("brush_smudge_strength"), value: brush.smudgeStrength, range: 0.05...1) { v in
                        viewModel.updateCurrentBrush { $0.smudgeStrength = v }
                    }
                }

                Text(L10n.str("brush_pressure_size_curve"))
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(palette.onSurfaceVariant)
                curvePresetsRow(selected: brush.pressureSizeCurve) { preset in
                    viewModel.updateCurrentBrush { $0.pressureSizeCurve = preset }
                }
            }
        }
        .frame(maxHeight: 360)
    }

    private func sliderRow(_ title: String, value: Float, range: ClosedRange<Float>, onChange: @escaping (Float) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text(title).font(.caption).foregroundStyle(palette.onSurface)
                Spacer()
                Text("\(Int((value * 100).rounded()))%").font(.caption2).foregroundStyle(palette.onSurfaceVariant)
            }
            Slider(
                value: Binding(get: { value }, set: { onChange($0) }),
                in: range
            )
            .tint(palette.primary)
        }
    }

    private func curvePresetsRow(selected: PressureCurve, onSelect: @escaping (PressureCurve) -> Void) -> some View {
        let items: [(String, PressureCurve)] = [
            (L10n.str("curve_linear"), .linear),
            (L10n.str("curve_soft"), .soft),
            (L10n.str("curve_firm"), .firm),
            (L10n.str("curve_s"), .sCurve),
        ]
        return HStack(spacing: 6) {
            ForEach(items, id: \.0) { title, curve in
                let isSel = curve == selected
                Button {
                    onSelect(curve)
                } label: {
                    Text(title)
                        .font(.caption2.weight(.medium))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 5)
                        .foregroundStyle(isSel ? palette.onPrimary : palette.onSurface)
                        .background(isSel ? palette.primary : palette.surfaceContainerHigh, in: Capsule())
                }
                .buttonStyle(.plain)
            }
        }
    }
}
