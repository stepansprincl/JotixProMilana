import SwiftUI

struct DrawingGuidesOverlayView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette

    var body: some View {
        let cfg = viewModel.guideConfig
        if cfg.mode != .none, let project = viewModel.activeProject {
            GeometryReader { geo in
                let tf = viewModel.transform
                let cw = project.width
                let ch = project.height

                ZStack {
                    Canvas { ctx, _ in
                        let guideColor = palette.primary.opacity(Double(cfg.opacity))
                        let strokeStyle = StrokeStyle(lineWidth: 1.25, dash: [6, 5])

                        switch cfg.mode {
                        case .grid2D:
                            let step = max(cfg.gridSpacingPx, 8)
                            var x: Float = step
                            while x < Float(cw) {
                                let p0 = pt(tf.canvasToScreen(canvasX: x, canvasY: 0))
                                let p1 = pt(tf.canvasToScreen(canvasX: x, canvasY: Float(ch)))
                                var path = Path(); path.move(to: p0); path.addLine(to: p1)
                                ctx.stroke(path, with: .color(guideColor), lineWidth: 0.8)
                                x += step
                            }
                            var y: Float = step
                            while y < Float(ch) {
                                let p0 = pt(tf.canvasToScreen(canvasX: 0, canvasY: y))
                                let p1 = pt(tf.canvasToScreen(canvasX: Float(cw), canvasY: y))
                                var path = Path(); path.move(to: p0); path.addLine(to: p1)
                                ctx.stroke(path, with: .color(guideColor), lineWidth: 0.8)
                                y += step
                            }

                        case .symmetryVertical:
                            let cx = cfg.centerXNorm * Float(cw)
                            let p0 = pt(tf.canvasToScreen(canvasX: cx, canvasY: 0))
                            let p1 = pt(tf.canvasToScreen(canvasX: cx, canvasY: Float(ch)))
                            var p = Path(); p.move(to: p0); p.addLine(to: p1)
                            ctx.stroke(p, with: .color(guideColor), style: strokeStyle)

                        case .symmetryHorizontal:
                            let cy = cfg.centerYNorm * Float(ch)
                            let p0 = pt(tf.canvasToScreen(canvasX: 0, canvasY: cy))
                            let p1 = pt(tf.canvasToScreen(canvasX: Float(cw), canvasY: cy))
                            var p = Path(); p.move(to: p0); p.addLine(to: p1)
                            ctx.stroke(p, with: .color(guideColor), style: strokeStyle)

                        case .symmetryQuadrant:
                            let cx = cfg.centerXNorm * Float(cw)
                            let cy = cfg.centerYNorm * Float(ch)
                            var p = Path()
                            p.move(to: pt(tf.canvasToScreen(canvasX: cx, canvasY: 0)))
                            p.addLine(to: pt(tf.canvasToScreen(canvasX: cx, canvasY: Float(ch))))
                            p.move(to: pt(tf.canvasToScreen(canvasX: 0, canvasY: cy)))
                            p.addLine(to: pt(tf.canvasToScreen(canvasX: Float(cw), canvasY: cy)))
                            ctx.stroke(p, with: .color(guideColor), style: strokeStyle)

                        case .symmetryRadial:
                            let cx = cfg.centerXNorm * Float(cw)
                            let cy = cfg.centerYNorm * Float(ch)
                            let len = Float(max(cw, ch)) * 1.5
                            let n = cfg.radialSegments
                            let step = 2 * Float.pi / Float(n)
                            var p = Path()
                            let centerPt = pt(tf.canvasToScreen(canvasX: cx, canvasY: cy))
                            for k in 0..<n {
                                let ang = Float(k) * step - Float.pi * 0.5
                                let ex = cx + cos(ang) * len
                                let ey = cy + sin(ang) * len
                                p.move(to: centerPt)
                                p.addLine(to: pt(tf.canvasToScreen(canvasX: ex, canvasY: ey)))
                            }
                            ctx.stroke(p, with: .color(guideColor), style: strokeStyle)

                        case .perspective1Pt:
                            drawPerspectiveRays(ctx: ctx, tf: tf, vp: cfg.vanishingPoint1Norm, cw: cw, ch: ch, color: guideColor)

                        case .perspective2Pt:
                            drawPerspectiveRays(ctx: ctx, tf: tf, vp: cfg.vanishingPoint1Norm, cw: cw, ch: ch, color: guideColor)
                            drawPerspectiveRays(ctx: ctx, tf: tf, vp: cfg.vanishingPoint2Norm, cw: cw, ch: ch, color: palette.tertiary.opacity(Double(cfg.opacity)))
                            let p1 = pt(tf.canvasToScreen(canvasX: cfg.vanishingPoint1Norm.toCanvasX(cw), canvasY: cfg.vanishingPoint1Norm.toCanvasY(ch)))
                            let p2 = pt(tf.canvasToScreen(canvasX: cfg.vanishingPoint2Norm.toCanvasX(cw), canvasY: cfg.vanishingPoint2Norm.toCanvasY(ch)))
                            var horizon = Path(); horizon.move(to: p1); horizon.addLine(to: p2)
                            ctx.stroke(horizon, with: .color(guideColor), style: strokeStyle)

                        case .none:
                            break
                        }
                    }
                    .allowsHitTesting(false)

                    if viewModel.isEditingGuides {
                        if cfg.isSymmetryMode {
                            let pos = pt(tf.canvasToScreen(canvasX: cfg.centerXNorm * Float(cw), canvasY: cfg.centerYNorm * Float(ch)))
                            guideHandle(position: pos, color: palette.primary) { dragLoc in
                                let (cx, cy) = tf.screenToCanvas(screenX: Float(dragLoc.x), screenY: Float(dragLoc.y))
                                viewModel.updateGuideConfig {
                                    $0.centerXNorm = cx / Float(max(cw, 1))
                                    $0.centerYNorm = cy / Float(max(ch, 1))
                                }
                            }
                        }
                        if cfg.isPerspectiveMode {
                            let p1 = pt(tf.canvasToScreen(canvasX: cfg.vanishingPoint1Norm.toCanvasX(cw), canvasY: cfg.vanishingPoint1Norm.toCanvasY(ch)))
                            guideHandle(position: p1, color: palette.primary) { dragLoc in
                                let (cx, cy) = tf.screenToCanvas(screenX: Float(dragLoc.x), screenY: Float(dragLoc.y))
                                viewModel.updateGuideConfig {
                                    $0.vanishingPoint1Norm = NormalizedPoint(x: cx / Float(max(cw, 1)), y: cy / Float(max(ch, 1)))
                                }
                            }
                        }
                        if cfg.mode == .perspective2Pt {
                            let p2 = pt(tf.canvasToScreen(canvasX: cfg.vanishingPoint2Norm.toCanvasX(cw), canvasY: cfg.vanishingPoint2Norm.toCanvasY(ch)))
                            guideHandle(position: p2, color: palette.tertiary) { dragLoc in
                                let (cx, cy) = tf.screenToCanvas(screenX: Float(dragLoc.x), screenY: Float(dragLoc.y))
                                viewModel.updateGuideConfig {
                                    $0.vanishingPoint2Norm = NormalizedPoint(x: cx / Float(max(cw, 1)), y: cy / Float(max(ch, 1)))
                                }
                            }
                        }

                        VStack {
                            HStack(spacing: 10) {
                                Text(L10n.str("guide_editing_banner"))
                                    .font(.caption.weight(.medium))
                                Button(L10n.str("done")) {
                                    viewModel.isEditingGuides = false
                                }
                                .font(.caption.weight(.bold))
                                .foregroundStyle(palette.primary)
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(palette.surface.opacity(0.94), in: Capsule())
                            .padding(.top, 12)
                            Spacer()
                        }
                        .frame(width: geo.size.width, height: geo.size.height)
                    }
                }
            }
        }
    }

    private func pt(_ pair: (Float, Float)) -> CGPoint {
        CGPoint(x: CGFloat(pair.0), y: CGFloat(pair.1))
    }

    private func drawPerspectiveRays(
        ctx: GraphicsContext,
        tf: CanvasTransform,
        vp: NormalizedPoint,
        cw: Int,
        ch: Int,
        color: Color
    ) {
        let vx = vp.toCanvasX(cw)
        let vy = vp.toCanvasY(ch)
        let center = pt(tf.canvasToScreen(canvasX: vx, canvasY: vy))
        let len = Float(max(cw, ch)) * 2.5
        let spokes = 16
        var path = Path()
        for i in 0..<spokes {
            let ang = (Float(i) / Float(spokes)) * 2 * Float.pi
            let ex = vx + cos(ang) * len
            let ey = vy + sin(ang) * len
            path.move(to: center)
            path.addLine(to: pt(tf.canvasToScreen(canvasX: ex, canvasY: ey)))
        }
        ctx.stroke(path, with: .color(color.opacity(0.75)), lineWidth: 0.9)
    }

    private func guideHandle(position: CGPoint, color: Color, onDrag: @escaping (CGPoint) -> Void) -> some View {
        Circle()
            .fill(color)
            .frame(width: 24, height: 24)
            .overlay(Circle().stroke(.white, lineWidth: 2.5))
            .shadow(color: .black.opacity(0.4), radius: 3)
            .position(position)
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { val in
                        onDrag(val.location)
                    }
            )
    }
}
