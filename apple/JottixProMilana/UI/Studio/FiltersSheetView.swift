import SwiftUI

struct FiltersSheetView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(L10n.str("filters_title"))
                    .font(.headline)
                    .foregroundStyle(palette.onSurface)
                Spacer()
                Button(L10n.str("cancel")) { viewModel.cancelFilters() }
                    .font(.subheadline)
                    .foregroundStyle(palette.onSurfaceVariant)
                Button(L10n.str("apply")) { viewModel.applyFilters() }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.onPrimary)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 6)
                    .background(palette.primary, in: Capsule())
            }

            HStack(spacing: 6) {
                tabBtn(.hsb, title: L10n.str("filter_tab_hsb"))
                tabBtn(.blurSharpen, title: L10n.str("filter_tab_blur"))
                tabBtn(.curves, title: L10n.str("filter_tab_curves"))
            }

            switch viewModel.filterTab {
            case .hsb:
                sliderRow(
                    title: L10n.str("filter_hue"),
                    valueText: "\(Int(viewModel.filterParams.hueDegrees))°",
                    value: Binding(
                        get: { viewModel.filterParams.hueDegrees },
                        set: { v in var p = viewModel.filterParams; p.hueDegrees = v; viewModel.updateFilterParams(p) }
                    ),
                    range: -180...180
                )
                sliderRow(
                    title: L10n.str("filter_saturation"),
                    valueText: "\(Int(viewModel.filterParams.saturation))",
                    value: Binding(
                        get: { viewModel.filterParams.saturation },
                        set: { v in var p = viewModel.filterParams; p.saturation = v; viewModel.updateFilterParams(p) }
                    ),
                    range: -100...100
                )
                sliderRow(
                    title: L10n.str("filter_brightness"),
                    valueText: "\(Int(viewModel.filterParams.brightness))",
                    value: Binding(
                        get: { viewModel.filterParams.brightness },
                        set: { v in var p = viewModel.filterParams; p.brightness = v; viewModel.updateFilterParams(p) }
                    ),
                    range: -100...100
                )

            case .blurSharpen:
                sliderRow(
                    title: L10n.str("filter_blur"),
                    valueText: String(format: "%.1f px", viewModel.filterParams.blurRadiusPx),
                    value: Binding(
                        get: { viewModel.filterParams.blurRadiusPx },
                        set: { v in var p = viewModel.filterParams; p.blurRadiusPx = v; viewModel.updateFilterParams(p) }
                    ),
                    range: 0...40
                )
                sliderRow(
                    title: L10n.str("filter_sharpen"),
                    valueText: "\(Int(viewModel.filterParams.sharpenStrength * 100))%",
                    value: Binding(
                        get: { viewModel.filterParams.sharpenStrength },
                        set: { v in var p = viewModel.filterParams; p.sharpenStrength = v; viewModel.updateFilterParams(p) }
                    ),
                    range: 0...2
                )

            case .curves, .liquify:
                toneCurveEditor
            }
        }
        .padding(16)
        .frame(maxWidth: 420)
        .background(palette.surface.opacity(0.97), in: RoundedRectangle(cornerRadius: 20))
        .overlay(RoundedRectangle(cornerRadius: 20).stroke(palette.outlineVariant, lineWidth: 1))
        .shadow(color: .black.opacity(0.3), radius: 14, y: 6)
    }

    private func tabBtn(_ tab: FilterTab, title: String) -> some View {
        let active = viewModel.filterTab == tab
        return Button {
            viewModel.filterTab = tab
        } label: {
            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(active ? palette.onPrimary : palette.onSurface)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 7)
                .background(active ? palette.primary : palette.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 9))
        }
        .buttonStyle(.plain)
    }

    private func sliderRow(title: String, valueText: String, value: Binding<Float>, range: ClosedRange<Float>) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text(title).font(.caption).foregroundStyle(palette.onSurface)
                Spacer()
                Text(valueText).font(.caption2.monospacedDigit()).foregroundStyle(palette.onSurfaceVariant)
            }
            Slider(value: value, in: range).tint(palette.primary)
        }
    }

    private var toneCurveEditor: some View {
        let curve = viewModel.filterParams.toneCurve
        return VStack(spacing: 8) {
            GeometryReader { geo in
                let w = max(geo.size.width, 1)
                let h = max(geo.size.height, 1)
                ZStack {
                    RoundedRectangle(cornerRadius: 10).fill(palette.surfaceContainerHigh)
                    Canvas { ctx, sz in
                        var grid = Path()
                        for i in 1...3 {
                            let gx = sz.width * CGFloat(i) / 4
                            let gy = sz.height * CGFloat(i) / 4
                            grid.move(to: CGPoint(x: gx, y: 0)); grid.addLine(to: CGPoint(x: gx, y: sz.height))
                            grid.move(to: CGPoint(x: 0, y: gy)); grid.addLine(to: CGPoint(x: sz.width, y: gy))
                        }
                        ctx.stroke(grid, with: .color(palette.outlineVariant.opacity(0.6)), lineWidth: 0.7)

                        var path = Path()
                        for i in 0...64 {
                            let t = Float(i) / 64.0
                            let y = curve.evaluate(t)
                            let pt = CGPoint(x: CGFloat(t) * sz.width, y: (1 - CGFloat(y)) * sz.height)
                            if i == 0 { path.move(to: pt) } else { path.addLine(to: pt) }
                        }
                        ctx.stroke(path, with: .color(palette.primary), lineWidth: 2.5)
                    }
                    .allowsHitTesting(false)

                    ForEach(Array(curve.points.enumerated()), id: \.offset) { idx, pt in
                        Circle()
                            .fill(.white)
                            .frame(width: 16, height: 16)
                            .overlay(Circle().stroke(palette.primary, lineWidth: 2))
                            .position(x: CGFloat(pt.x) * w, y: (1 - CGFloat(pt.y)) * h)
                            .gesture(
                                DragGesture(minimumDistance: 0)
                                    .onChanged { val in
                                        let nx = Float(val.location.x / w)
                                        let ny = Float(1 - val.location.y / h)
                                        var p = viewModel.filterParams
                                        p.toneCurve = curve.withUpdatedPoint(index: idx, newX: nx, newY: ny)
                                        viewModel.updateFilterParams(p)
                                    }
                            )
                    }
                }
            }
            .frame(height: 150)

            HStack {
                ForEach([
                    (L10n.str("curve_linear"), PressureCurve.linear),
                    (L10n.str("curve_soft"), PressureCurve.soft),
                    (L10n.str("curve_firm"), PressureCurve.firm),
                    (L10n.str("curve_s"), PressureCurve.sCurve),
                ], id: \.0) { title, preset in
                    Button(title) {
                        var p = viewModel.filterParams
                        p.toneCurve = preset
                        viewModel.updateFilterParams(p)
                    }
                    .font(.caption2.weight(.medium))
                    .padding(.horizontal, 9)
                    .padding(.vertical, 5)
                    .background(palette.surfaceContainerHigh, in: Capsule())
                    .foregroundStyle(palette.onSurface)
                }
            }
        }
    }
}

struct LiquifyBarView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette

    private let modes: [(LiquifyMode, String)] = [
        (.push, "liquify_push"),
        (.twirlCW, "liquify_twirl_cw"),
        (.twirlCCW, "liquify_twirl_ccw"),
        (.pinch, "liquify_pinch"),
        (.expand, "liquify_expand"),
    ]

    var body: some View {
        VStack(spacing: 8) {
            HStack(spacing: 8) {
                ForEach(modes, id: \.0) { mode, key in
                    let active = viewModel.liquifyParams.mode == mode
                    Button(L10n.str(key)) {
                        viewModel.liquifyParams.mode = mode
                    }
                    .font(.caption.weight(.medium))
                    .foregroundStyle(active ? palette.onPrimary : palette.onSurface)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(active ? palette.primary : palette.surfaceContainerHigh, in: Capsule())
                }
                Spacer()
                Button(L10n.str("cancel")) { viewModel.cancelLiquify() }
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(palette.onSurfaceVariant)
                Button(L10n.str("apply")) { viewModel.applyLiquify() }
                    .font(.caption.weight(.bold))
                    .foregroundStyle(palette.onPrimary)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(palette.primary, in: Capsule())
            }
            HStack(spacing: 16) {
                HStack {
                    Text(L10n.str("liquify_size")).font(.caption2).foregroundStyle(palette.onSurfaceVariant)
                    Slider(value: $viewModel.liquifyParams.radiusPx, in: 24...360).tint(palette.primary)
                }
                HStack {
                    Text(L10n.str("liquify_strength")).font(.caption2).foregroundStyle(palette.onSurfaceVariant)
                    Slider(value: $viewModel.liquifyParams.strength, in: 0.1...1.0).tint(palette.primary)
                }
            }
        }
        .padding(12)
        .background(palette.surface.opacity(0.95), in: RoundedRectangle(cornerRadius: 16))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(palette.outlineVariant, lineWidth: 1))
        .padding(.horizontal, 16)
    }
}
