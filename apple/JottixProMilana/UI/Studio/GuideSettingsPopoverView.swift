import SwiftUI

struct GuideSettingsPopoverView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette

    private let modes: [(GuideMode, String)] = [
        (.none, "guide_mode_none"),
        (.grid2D, "guide_mode_grid"),
        (.symmetryVertical, "guide_mode_sym_vertical"),
        (.symmetryHorizontal, "guide_mode_sym_horizontal"),
        (.symmetryQuadrant, "guide_mode_sym_quadrant"),
        (.symmetryRadial, "guide_mode_sym_radial"),
        (.perspective1Pt, "guide_mode_persp_1pt"),
        (.perspective2Pt, "guide_mode_persp_2pt"),
    ]

    var body: some View {
        let cfg = viewModel.guideConfig
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(L10n.str("guides_title"))
                    .font(.headline)
                    .foregroundStyle(palette.onSurface)
                Spacer()
                if cfg.mode != .none {
                    Button(L10n.str("guide_reset")) {
                        viewModel.updateGuideConfig {
                            $0.centerXNorm = 0.5
                            $0.centerYNorm = 0.5
                            $0.vanishingPoint1Norm = NormalizedPoint(x: cfg.mode == .perspective2Pt ? 0.15 : 0.5, y: 0.5)
                            $0.vanishingPoint2Norm = NormalizedPoint(x: 0.85, y: 0.5)
                        }
                    }
                    .font(.caption.weight(.medium))
                }
            }

            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 6) {
                ForEach(modes, id: \.0) { mode, key in
                    let isSel = cfg.mode == mode
                    Button {
                        viewModel.updateGuideConfig { $0 = $0.withMode(mode) }
                        if mode == .none { viewModel.isEditingGuides = false }
                    } label: {
                        Text(L10n.str(key))
                            .font(.caption.weight(.medium))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                            .foregroundStyle(isSel ? palette.onPrimary : palette.onSurface)
                            .background(isSel ? palette.primary : palette.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 8))
                    }
                    .buttonStyle(.plain)
                }
            }

            if cfg.mode == .grid2D {
                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        Text(L10n.str("guide_grid_spacing")).font(.caption).foregroundStyle(palette.onSurface)
                        Spacer()
                        Text("\(Int(cfg.gridSpacingPx)) px").font(.caption2).foregroundStyle(palette.onSurfaceVariant)
                    }
                    Slider(
                        value: Binding(
                            get: { cfg.gridSpacingPx },
                            set: { v in viewModel.updateGuideConfig { $0.gridSpacingPx = v } }
                        ),
                        in: DrawingGuideConfig.minGridSpacingPx...DrawingGuideConfig.maxGridSpacingPx
                    )
                    .tint(palette.primary)
                }
            }

            if cfg.mode == .symmetryRadial {
                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        Text(L10n.str("guide_radial_segments")).font(.caption).foregroundStyle(palette.onSurface)
                        Spacer()
                        Text("\(cfg.radialSegments)").font(.caption2).foregroundStyle(palette.onSurfaceVariant)
                    }
                    Slider(
                        value: Binding(
                            get: { Float(cfg.radialSegments) },
                            set: { v in viewModel.updateGuideConfig { $0.radialSegments = Int(v.rounded()) } }
                        ),
                        in: Float(DrawingGuideConfig.minRadialSegments)...Float(DrawingGuideConfig.maxRadialSegments),
                        step: 1
                    )
                    .tint(palette.primary)
                }

                Toggle(isOn: Binding(
                    get: { cfg.radialRotationalOnly },
                    set: { v in viewModel.updateGuideConfig { $0.radialRotationalOnly = v } }
                )) {
                    VStack(alignment: .leading) {
                        Text(L10n.str("guide_rotational_only")).font(.caption.weight(.medium))
                        Text(L10n.str("guide_rotational_only_hint")).font(.caption2).foregroundStyle(palette.onSurfaceVariant)
                    }
                }
                .tint(palette.primary)
            }

            if cfg.isAssistableMode {
                Toggle(isOn: Binding(
                    get: { cfg.assistedDrawing },
                    set: { v in viewModel.updateGuideConfig { $0.assistedDrawing = v } }
                )) {
                    VStack(alignment: .leading) {
                        Text(L10n.str("guide_assisted_drawing")).font(.caption.weight(.medium))
                        Text(L10n.str("guide_assisted_drawing_hint")).font(.caption2).foregroundStyle(palette.onSurfaceVariant)
                    }
                }
                .tint(palette.primary)
            }

            if cfg.isSymmetryMode || cfg.isPerspectiveMode {
                Button {
                    viewModel.isEditingGuides.toggle()
                    if viewModel.isEditingGuides {
                        viewModel.activePopover = .none
                    }
                } label: {
                    Text(L10n.str(viewModel.isEditingGuides ? "guide_done_editing" : "guide_edit_handles"))
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(palette.onPrimary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .background(palette.primary, in: RoundedRectangle(cornerRadius: 10))
                }
            }
        }
        .padding(14)
        .frame(width: 290)
        .background(palette.surface, in: RoundedRectangle(cornerRadius: 18))
        .overlay(RoundedRectangle(cornerRadius: 18).stroke(palette.outlineVariant, lineWidth: 1))
        .shadow(color: .black.opacity(0.25), radius: 12, y: 4)
    }
}
