import SwiftUI

struct TopToolbarView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette
    @Environment(\.horizontalSizeClass) private var hSizeClass

    let onOpenExport: () -> Void
    let onOpenSettings: () -> Void

    var body: some View {
        HStack(spacing: 6) {
            // Back to Gallery
            toolbarIcon(systemName: "chevron.left", label: L10n.str("gallery")) {
                viewModel.closeProjectAndSave()
            }

            // Pencil / Finger mode chip
            Button {
                let next: InputMode = viewModel.settings.inputMode == .stylusOnlyDraw
                    ? .stylusAndFingerDraw
                    : .stylusOnlyDraw
                viewModel.updateSettings { $0.inputMode = next }
                viewModel.showStatus(L10n.str(next == .stylusOnlyDraw ? "status_stylus_only_mode" : "status_finger_and_stylus_mode"))
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: viewModel.settings.inputMode == .stylusOnlyDraw ? "pencil.tip" : "hand.draw")
                        .font(.caption.weight(.semibold))
                    if hSizeClass == .regular {
                        Text(L10n.str(viewModel.settings.inputMode == .stylusOnlyDraw ? "stylus_chip" : "finger_chip"))
                            .font(.caption.weight(.medium))
                    }
                }
                .foregroundStyle(palette.onSurface)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(palette.surfaceContainerHigh, in: Capsule())
            }

            Spacer(minLength: 4)

            // Center scrollable tools
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 4) {
                    toolButton(.brush, icon: "paintbrush.pointed.fill", title: L10n.str("tool_brush"), popover: .brushes)
                    toolButton(.smudge, icon: "hand.point.up.braille.fill", title: L10n.str("tool_smudge"), popover: .brushes)
                    toolButton(.eraser, icon: "eraser.fill", title: L10n.str("tool_eraser"), popover: .brushes)
                    toolButton(.fill, icon: "drop.fill", title: L10n.str("tool_fill"))
                    toolButton(.eyedropper, icon: "eyedropper", title: L10n.str("tool_eyedropper"))
                    toolButton(.select, icon: "lasso", title: L10n.str("tool_select"))
                    toolButton(.transform, icon: "arrow.up.left.and.arrow.down.right", title: L10n.str("tool_transform"))

                    toolbarIcon(
                        systemName: "slider.horizontal.3",
                        label: L10n.str("tool_filters"),
                        isActive: viewModel.isFiltersSheetOpen
                    ) {
                        viewModel.openFiltersSheet()
                    }

                    toolButton(.liquify, icon: "waveform.path", title: L10n.str("tool_liquify"))
                    toolButton(.text, icon: "textformat", title: L10n.str("tool_text"))

                    toolbarIcon(
                        systemName: "grid",
                        label: L10n.str("tool_guides"),
                        isActive: viewModel.guideConfig.mode != .none || viewModel.activePopover == .guides
                    ) {
                        viewModel.activePopover = (viewModel.activePopover == .guides) ? .none : .guides
                    }
                }
                .padding(.horizontal, 4)
            }

            Spacer(minLength: 4)

            // Undo / Redo
            toolbarIcon(systemName: "arrow.uturn.backward", label: L10n.str("undo"), disabled: !viewModel.canUndo) {
                viewModel.renderer.undo()
            }
            toolbarIcon(systemName: "arrow.uturn.forward", label: L10n.str("redo"), disabled: !viewModel.canRedo) {
                viewModel.renderer.redo()
            }

            // Layers button
            toolbarIcon(
                systemName: "square.3.layers.3d",
                label: L10n.str("layers"),
                isActive: viewModel.activePopover == .layers || viewModel.settings.pinnedLayersPanel
            ) {
                viewModel.activePopover = (viewModel.activePopover == .layers) ? .none : .layers
            }

            // Color swatch (tap to open ColorPanel, drag to ColorDrop!)
            colorSwatchButton

            // Overflow actions menu
            Menu {
                Button { onOpenExport() } label: {
                    Label(L10n.str("export"), systemImage: "square.and.arrow.up")
                }
                Button { onOpenSettings() } label: {
                    Label(L10n.str("settings"), systemImage: "gearshape")
                }
                Divider()
                Button {
                    viewModel.updateSettings { $0.showReferenceWindow.toggle() }
                } label: {
                    Label(L10n.str("tool_reference"), systemImage: "photo.on.rectangle")
                }
                Button { viewModel.renderer.fitToViewport() } label: {
                    Label(L10n.str("fit_canvas"), systemImage: "arrow.up.left.and.down.right.magnifyingglass")
                }
                Button { viewModel.toggleZenMode() } label: {
                    Label(L10n.str("zen_mode"), systemImage: "sparkles.rectangle.stack")
                }
            } label: {
                Image(systemName: "ellipsis.circle")
                    .font(.body.weight(.medium))
                    .foregroundStyle(palette.onSurface)
                    .frame(width: 34, height: 34)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(palette.surface.opacity(0.96))
        .overlay(alignment: .bottom) {
            Divider().background(palette.outlineVariant.opacity(0.6))
        }
    }

    private func toolButton(_ tool: ActiveTool, icon: String, title: String, popover: StudioPopover? = nil) -> some View {
        let isSelected = viewModel.activeTool == tool
        return Button {
            if isSelected, let popover {
                viewModel.activePopover = (viewModel.activePopover == popover) ? .none : popover
            } else {
                viewModel.setActiveTool(tool)
                if popover != nil && viewModel.activePopover == .brushes {
                    // keep open
                } else {
                    viewModel.activePopover = .none
                }
            }
        } label: {
            Image(systemName: icon)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(isSelected ? palette.onPrimary : palette.onSurface)
                .frame(width: 36, height: 36)
                .background(isSelected ? palette.primary : Color.clear, in: RoundedRectangle(cornerRadius: 10))
        }
        .accessibilityLabel(title)
    }

    private func toolbarIcon(
        systemName: String,
        label: String,
        isActive: Bool = false,
        disabled: Bool = false,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(
                    disabled ? palette.onSurfaceVariant.opacity(0.35)
                        : (isActive ? palette.primary : palette.onSurface)
                )
                .frame(width: 34, height: 34)
                .background(isActive ? palette.primary.opacity(0.15) : Color.clear, in: RoundedRectangle(cornerRadius: 9))
        }
        .disabled(disabled)
        .accessibilityLabel(label)
    }

    private var colorSwatchButton: some View {
        Circle()
            .fill(Color(argb: viewModel.selectedColorArgb))
            .frame(width: 30, height: 30)
            .overlay(Circle().stroke(Color.white, lineWidth: 2))
            .overlay(Circle().stroke(Color.black.opacity(0.25), lineWidth: 1))
            .contentShape(Circle())
            .onTapGesture {
                viewModel.activePopover = (viewModel.activePopover == .color) ? .none : .color
            }
            .simultaneousGesture(
                DragGesture(minimumDistance: 12, coordinateSpace: .global)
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
            .accessibilityLabel(L10n.str("color_panel_title"))
    }
}
