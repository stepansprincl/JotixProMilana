import SwiftUI

struct StudioView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette
    @Environment(\.horizontalSizeClass) private var hSizeClass

    var body: some View {
        GeometryReader { geo in
            let canDock = geo.size.width >= 840 && hSizeClass == .regular
            let leftHanded = viewModel.settings.leftHandedMode

            ZStack {
                // Fullscreen Metal Canvas
                CanvasInputView(
                    renderer: viewModel.renderer,
                    settings: viewModel.settings,
                    activeTool: viewModel.activeTool,
                    onStrokeBegin: { pt, hwEraser in
                        viewModel.handleStrokeBegin(point: pt, hardwareEraser: hwEraser)
                    },
                    onStrokeMove: { pts in
                        viewModel.handleStrokeMove(points: pts)
                    },
                    onStrokeEnd: { pt in
                        viewModel.handleStrokeEnd(point: pt)
                    },
                    onStrokeCancel: {
                        viewModel.handleStrokeCancel()
                    },
                    onViewportGesture: { dx, dy, zoom, rot, px, py in
                        viewModel.renderer.applyViewportGesture(panDx: dx, panDy: dy, zoomFactor: zoom, rotDeltaRad: rot, pivotX: px, pivotY: py)
                    },
                    onUndoGesture: {
                        viewModel.renderer.undo()
                        viewModel.showStatus(L10n.str("status_undo"))
                    },
                    onRedoGesture: {
                        viewModel.renderer.redo()
                        viewModel.showStatus(L10n.str("status_redo"))
                    },
                    onEyedropperPick: { cx, cy, _, _ in
                        viewModel.handleEyedropperPick(canvasX: cx, canvasY: cy)
                    },
                    onHoverChanged: { viewModel.hoverCursor = $0 },
                    onEyedropperLoupeChanged: { viewModel.handleEyedropperLoupeChanged($0) },
                    onZenModeGesture: { viewModel.toggleZenMode() },
                    onQuickMenuGesture: { sx, sy in
                        viewModel.quickMenuPosition = CGPoint(x: CGFloat(sx), y: CGFloat(sy))
                    },
                    onQuickShapeHold: { viewModel.handleQuickShapeHold(rawPoints: $0) },
                    onFillTap: { cx, cy in viewModel.handleFillTap(canvasX: cx, canvasY: cy) },
                    onSelectionBegin: { cx, cy in viewModel.handleSelectionBegin(canvasX: cx, canvasY: cy) },
                    onSelectionMove: { cx, cy in viewModel.handleSelectionMove(canvasX: cx, canvasY: cy) },
                    onSelectionEnd: { cx, cy in viewModel.handleSelectionEnd(canvasX: cx, canvasY: cy) },
                    onSelectionCancel: { viewModel.handleSelectionCancel() },
                    onLiquifyBegin: { _, _ in },
                    onLiquifyMove: { cx, cy, dx, dy in viewModel.handleLiquifyMove(canvasX: cx, canvasY: cy, dx: dx, dy: dy) },
                    onLiquifyEnd: {},
                    onLiquifyCancel: { viewModel.cancelLiquify() },
                    onTextTap: { cx, cy in viewModel.handleTextTap(canvasX: cx, canvasY: cy) },
                    onPencilDoubleTap: { viewModel.togglePencilDoubleTap() }
                )
                .ignoresSafeArea()

                // Guides & Symmetry overlay
                DrawingGuidesOverlayView(viewModel: viewModel)

                // Selection marching ants & toolbar
                SelectionOverlayView(viewModel: viewModel)

                // Free Transform overlay
                TransformOverlayView(viewModel: viewModel)

                // Hover cursor & Eyedropper loupe & ColorDrop orb
                HoverCursorOverlayView(
                    hover: viewModel.hoverCursor,
                    brushSizePx: viewModel.currentToolBrush.sizePx,
                    scale: viewModel.transform.scale
                )
                EyedropperLoupeView(
                    loupe: viewModel.eyedropperLoupe,
                    sampledColorArgb: viewModel.selectedColorArgb,
                    previousColorArgb: viewModel.previousColorArgb
                )
                ColorDropOverlayView(state: viewModel.colorDropState, colorArgb: viewModel.selectedColorArgb)

                // Main HUD
                if !viewModel.isZenMode {
                    VStack(spacing: 0) {
                        TopToolbarView(
                            viewModel: viewModel,
                            onOpenExport: { viewModel.showExportDialog = true },
                            onOpenSettings: { viewModel.showSettingsDialog = true }
                        )

                        ZStack {
                            HStack(alignment: .center) {
                                if !leftHanded {
                                    SideSlidersView(viewModel: viewModel)
                                        .padding(.leading, 10)
                                }

                                if canDock && viewModel.settings.pinnedColorPanel && !leftHanded {
                                    ColorPanelView(viewModel: viewModel, canPin: true)
                                        .padding(.leading, 10)
                                }

                                Spacer()

                                if canDock && viewModel.settings.pinnedLayersPanel {
                                    LayersPanelView(viewModel: viewModel, canPin: true)
                                        .padding(.trailing, 10)
                                }

                                if canDock && viewModel.settings.pinnedColorPanel && leftHanded {
                                    ColorPanelView(viewModel: viewModel, canPin: true)
                                        .padding(.trailing, 10)
                                }

                                if leftHanded {
                                    SideSlidersView(viewModel: viewModel)
                                        .padding(.trailing, 10)
                                }
                            }
                            .frame(maxWidth: .infinity, maxHeight: .infinity)

                            // Popovers
                            if viewModel.activePopover != .none {
                                Color.black.opacity(0.01)
                                    .contentShape(Rectangle())
                                    .onTapGesture { viewModel.activePopover = .none }

                                VStack {
                                    HStack {
                                        if viewModel.activePopover == .brushes || viewModel.activePopover == .guides {
                                            Spacer().frame(width: 120)
                                        } else {
                                            Spacer()
                                        }
                                        popoverContent(canPin: canDock)
                                            .padding(12)
                                        if viewModel.activePopover == .brushes || viewModel.activePopover == .guides {
                                            Spacer()
                                        }
                                    }
                                    Spacer()
                                }
                            }

                            // Floating Reference Window
                            if viewModel.settings.showReferenceWindow {
                                VStack {
                                    HStack {
                                        Spacer()
                                        ReferenceWindowOverlayView(viewModel: viewModel)
                                            .padding(16)
                                    }
                                    Spacer()
                                }
                            }

                            // Filters / Liquify bottom HUD
                            if viewModel.isFiltersSheetOpen {
                                VStack {
                                    Spacer()
                                    FiltersSheetView(viewModel: viewModel)
                                        .padding(.bottom, 14)
                                }
                            } else if viewModel.activeTool == .liquify {
                                VStack {
                                    Spacer()
                                    LiquifyBarView(viewModel: viewModel)
                                        .padding(.bottom, 14)
                                }
                            }
                        }
                    }
                } else {
                    VStack {
                        HStack {
                            Spacer()
                            Button {
                                viewModel.toggleZenMode()
                            } label: {
                                Label(L10n.str("exit_zen_mode"), systemImage: "arrow.down.right.and.arrow.up.left")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(palette.onSurface)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 8)
                                    .background(palette.surface.opacity(0.85), in: Capsule())
                            }
                            .padding(16)
                        }
                        Spacer()
                    }
                }

                // QuickMenu Radial Overlay
                QuickMenuOverlayView(viewModel: viewModel)

                // Status HUD Toast
                if let msg = viewModel.statusMessage {
                    VStack {
                        Text(msg)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(Color.black.opacity(0.75), in: Capsule())
                            .padding(.top, viewModel.isZenMode ? 18 : 66)
                        Spacer()
                    }
                    .allowsHitTesting(false)
                }
            }
        }
        .sheet(isPresented: $viewModel.showExportDialog) {
            ExportSheetView(viewModel: viewModel)
        }
        .sheet(isPresented: $viewModel.showSettingsDialog) {
            SettingsSheetView(viewModel: viewModel)
        }
        .sheet(item: Binding(
            get: { viewModel.pendingTextConfig.map { PendingTextWrapper(config: $0) } },
            set: { if $0 == nil { viewModel.pendingTextConfig = nil } }
        )) { wrapper in
            TextToolSheetView(
                initialConfig: wrapper.config,
                onCancel: { viewModel.pendingTextConfig = nil },
                onCommit: { viewModel.commitTextLayer($0) }
            )
        }
    }

    @ViewBuilder
    private func popoverContent(canPin: Bool) -> some View {
        switch viewModel.activePopover {
        case .brushes:
            BrushPopoverView(viewModel: viewModel)
        case .layers:
            LayersPanelView(viewModel: viewModel, canPin: canPin)
        case .color:
            ColorPanelView(viewModel: viewModel, canPin: canPin)
        case .guides:
            GuideSettingsPopoverView(viewModel: viewModel)
        case .none:
            EmptyView()
        }
    }
}

private struct PendingTextWrapper: Identifiable {
    let id = UUID()
    let config: TextLayerConfig
}
