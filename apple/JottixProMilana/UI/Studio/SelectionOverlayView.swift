import SwiftUI

struct SelectionOverlayView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette

    var body: some View {
        let sel = viewModel.selectionState
        let tf = viewModel.transform
        let isDraggingLasso = !viewModel.liveSelectionDragPoints.isEmpty
        let isDraggingBox = viewModel.liveSelectionDragStart != nil && viewModel.liveSelectionDragCurrent != nil
        let showBar = viewModel.activeTool == .select || sel.isActive

        ZStack {
            if sel.isActive || isDraggingLasso || isDraggingBox {
                TimelineView(.animation(minimumInterval: 1.0 / 30.0)) { timeline in
                    let phase = CGFloat(timeline.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.0) * 18)
                    Canvas { ctx, _ in
                        if isDraggingLasso {
                            var path = Path()
                            for (i, p) in viewModel.liveSelectionDragPoints.enumerated() {
                                let sp = pt(tf.canvasToScreen(canvasX: p.x, canvasY: p.y))
                                if i == 0 { path.move(to: sp) } else { path.addLine(to: sp) }
                            }
                            drawAnts(ctx: ctx, path: path, phase: phase)
                        } else if let s = viewModel.liveSelectionDragStart, let e = viewModel.liveSelectionDragCurrent {
                            let x0 = min(s.x, e.x), x1 = max(s.x, e.x)
                            let y0 = min(s.y, e.y), y1 = max(s.y, e.y)
                            var path = Path()
                            if sel.mode == .ellipse {
                                let steps = 48
                                let cx = (x0 + x1) * 0.5, cy = (y0 + y1) * 0.5
                                let rx = (x1 - x0) * 0.5, ry = (y1 - y0) * 0.5
                                for i in 0...steps {
                                    let a = (Float(i) / Float(steps)) * 2 * Float.pi
                                    let sp = pt(tf.canvasToScreen(canvasX: cx + cos(a) * rx, canvasY: cy + sin(a) * ry))
                                    if i == 0 { path.move(to: sp) } else { path.addLine(to: sp) }
                                }
                            } else {
                                let corners = [
                                    pt(tf.canvasToScreen(canvasX: x0, canvasY: y0)),
                                    pt(tf.canvasToScreen(canvasX: x1, canvasY: y0)),
                                    pt(tf.canvasToScreen(canvasX: x1, canvasY: y1)),
                                    pt(tf.canvasToScreen(canvasX: x0, canvasY: y1)),
                                ]
                                path.addLines(corners)
                                path.closeSubpath()
                            }
                            drawAnts(ctx: ctx, path: path, phase: phase)
                        } else if sel.isActive && !sel.outlinePoints.isEmpty {
                            var path = Path()
                            for (i, p) in sel.outlinePoints.enumerated() {
                                let sp = pt(tf.canvasToScreen(canvasX: p.x, canvasY: p.y))
                                if i == 0 { path.move(to: sp) } else { path.addLine(to: sp) }
                            }
                            path.closeSubpath()
                            drawAnts(ctx: ctx, path: path, phase: phase)
                        }
                    }
                    .allowsHitTesting(false)
                }
            }

            if showBar && !viewModel.isZenMode {
                VStack {
                    Spacer()
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            modeBtn(.lasso, icon: "lasso", title: L10n.str("select_lasso"))
                            modeBtn(.rectangle, icon: "rectangle.dashed", title: L10n.str("select_rect"))
                            modeBtn(.ellipse, icon: "circle.dashed", title: L10n.str("select_ellipse"))
                            modeBtn(.magicWand, icon: "wand.and.stars", title: L10n.str("select_wand"))

                            if sel.isActive {
                                Divider().frame(height: 20)
                                actionBtn(L10n.str("select_invert")) { viewModel.invertSelection() }
                                actionBtn(L10n.str("select_fill")) { viewModel.fillSelection() }
                                actionBtn(L10n.str("tool_transform")) { viewModel.setActiveTool(.transform) }
                                actionBtn(L10n.str("select_clear")) { viewModel.clearSelection() }
                            }
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                    }
                    .background(palette.surface.opacity(0.95), in: Capsule())
                    .overlay(Capsule().stroke(palette.outlineVariant, lineWidth: 1))
                    .padding(.horizontal, 16)
                    .padding(.bottom, 14)
                }
            }
        }
    }

    private func pt(_ pair: (Float, Float)) -> CGPoint {
        CGPoint(x: CGFloat(pair.0), y: CGFloat(pair.1))
    }

    private func drawAnts(ctx: GraphicsContext, path: Path, phase: CGFloat) {
        ctx.stroke(path, with: .color(.black.opacity(0.7)), lineWidth: 2)
        ctx.stroke(path, with: .color(.white), style: StrokeStyle(lineWidth: 1.5, dash: [6, 6], dashPhase: phase))
    }

    private func modeBtn(_ mode: SelectionMode, icon: String, title: String) -> some View {
        let active = viewModel.selectionState.mode == mode
        return Button {
            viewModel.setSelectionMode(mode)
        } label: {
            Label(title, systemImage: icon)
                .font(.caption.weight(.medium))
                .foregroundStyle(active ? palette.onPrimary : palette.onSurface)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(active ? palette.primary : palette.surfaceContainerHigh, in: Capsule())
        }
        .buttonStyle(.plain)
    }

    private func actionBtn(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(palette.onSurface)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(palette.surfaceContainerHigh, in: Capsule())
        }
        .buttonStyle(.plain)
    }
}
