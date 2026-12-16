import SwiftUI

struct TransformOverlayView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette

    @State private var dragStartState: LayerTransformState? = nil

    var body: some View {
        let state = viewModel.transformState
        if state.isActive {
            let tf = viewModel.transform
            let corners = state.computeCornerPairs().map {
                CGPoint(
                    x: CGFloat(tf.canvasToScreen(canvasX: $0.x, canvasY: $0.y).0),
                    y: CGFloat(tf.canvasToScreen(canvasX: $0.x, canvasY: $0.y).1)
                )
            }
            let centerScreen = CGPoint(
                x: corners.reduce(0) { $0 + $1.x } / 4,
                y: corners.reduce(0) { $0 + $1.y } / 4
            )
            let topMid = CGPoint(
                x: (corners[0].x + corners[1].x) * 0.5,
                y: (corners[0].y + corners[1].y) * 0.5
            )
            let rotHandle = CGPoint(x: topMid.x, y: topMid.y - 36)

            ZStack {
                // Drag body anywhere inside to translate
                Color.clear
                    .contentShape(Rectangle())
                    .gesture(
                        DragGesture(minimumDistance: 2)
                            .onChanged { val in
                                if dragStartState == nil { dragStartState = state }
                                guard let base = dragStartState else { return }
                                let (c0x, c0y) = tf.screenToCanvas(screenX: Float(val.startLocation.x), screenY: Float(val.startLocation.y))
                                let (c1x, c1y) = tf.screenToCanvas(screenX: Float(val.location.x), screenY: Float(val.location.y))
                                let dx = c1x - c0x
                                let dy = c1y - c0y
                                var next = base
                                if base.mode == .distort && base.distortCorners.count == 4 {
                                    next.distortCorners = base.distortCorners.map { SelectionPoint(x: $0.x + dx, y: $0.y + dy) }
                                } else {
                                    next.tx = base.tx + dx
                                    next.ty = base.ty + dy
                                }
                                viewModel.updateTransformState(next)
                            }
                            .onEnded { _ in dragStartState = nil }
                    )

                // Quad outline & diagonal cross
                Canvas { ctx, _ in
                    var quad = Path()
                    quad.addLines(corners)
                    quad.closeSubpath()
                    ctx.stroke(quad, with: .color(palette.primary), lineWidth: 2)

                    if state.mode != .distort {
                        var stem = Path()
                        stem.move(to: topMid)
                        stem.addLine(to: rotHandle)
                        ctx.stroke(stem, with: .color(palette.primary), lineWidth: 1.5)
                    }
                }
                .allowsHitTesting(false)

                // Corner handles
                ForEach(0..<4, id: \.self) { idx in
                    Circle()
                        .fill(.white)
                        .frame(width: 22, height: 22)
                        .overlay(Circle().stroke(palette.primary, lineWidth: 2.5))
                        .shadow(color: .black.opacity(0.35), radius: 2)
                        .position(corners[idx])
                        .gesture(
                            DragGesture(minimumDistance: 0)
                                .onChanged { val in
                                    if dragStartState == nil { dragStartState = state }
                                    guard let base = dragStartState else { return }
                                    let (cx, cy) = tf.screenToCanvas(screenX: Float(val.location.x), screenY: Float(val.location.y))
                                    var next = base
                                    if base.mode == .distort && base.distortCorners.count == 4 {
                                        next.distortCorners[idx] = SelectionPoint(x: cx, y: cy)
                                    } else {
                                        let pivX = base.pivotX + base.tx
                                        let pivY = base.pivotY + base.ty
                                        let cosR = cos(-base.rotationRad)
                                        let sinR = sin(-base.rotationRad)
                                        let lx = (cx - pivX) * cosR - (cy - pivY) * sinR
                                        let ly = (cx - pivX) * sinR + (cy - pivY) * cosR
                                        let halfW = max(base.srcWidth * 0.5, 4)
                                        let halfH = max(base.srcHeight * 0.5, 4)
                                        let sx = min(max(abs(lx) / halfW, 0.05), 10)
                                        let sy = min(max(abs(ly) / halfH, 0.05), 10)
                                        if base.mode == .uniform {
                                            let u = max(sx, sy)
                                            next.scaleX = u
                                            next.scaleY = u
                                        } else {
                                            next.scaleX = sx
                                            next.scaleY = sy
                                        }
                                    }
                                    viewModel.updateTransformState(next)
                                }
                                .onEnded { _ in dragStartState = nil }
                        )
                }

                // Rotation handle
                if state.mode != .distort {
                    Circle()
                        .fill(palette.primary)
                        .frame(width: 22, height: 22)
                        .overlay(Image(systemName: "rotate.right").font(.system(size: 11, weight: .bold)).foregroundStyle(.white))
                        .position(rotHandle)
                        .gesture(
                            DragGesture(minimumDistance: 0)
                                .onChanged { val in
                                    if dragStartState == nil { dragStartState = state }
                                    guard let base = dragStartState else { return }
                                    let angleNow = atan2(val.location.y - centerScreen.y, val.location.x - centerScreen.x)
                                    let angleStart = atan2(val.startLocation.y - centerScreen.y, val.startLocation.x - centerScreen.x)
                                    var next = base
                                    next.rotationRad = base.rotationRad + Float(angleNow - angleStart)
                                    viewModel.updateTransformState(next)
                                }
                                .onEnded { _ in dragStartState = nil }
                        )
                }

                // Bottom toolbar
                VStack {
                    Spacer()
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            modeBtn(.uniform, title: L10n.str("transform_uniform"))
                            modeBtn(.free, title: L10n.str("transform_free"))
                            modeBtn(.distort, title: L10n.str("transform_distort"))
                            Divider().frame(height: 20)
                            actionBtn(L10n.str("flip_horizontal")) { viewModel.updateTransformState(state.applyFlipH()) }
                            actionBtn(L10n.str("flip_vertical")) { viewModel.updateTransformState(state.applyFlipV()) }
                            actionBtn(L10n.str("transform_rotate_90")) { viewModel.updateTransformState(state.applyRotate90()) }
                            actionBtn(L10n.str("transform_reset")) { viewModel.updateTransformState(state.reset()) }
                            Divider().frame(height: 20)
                            Button(L10n.str("cancel")) { viewModel.cancelTransform() }
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(palette.onSurfaceVariant)
                                .padding(.horizontal, 10)
                            Button(L10n.str("apply")) { viewModel.applyTransform() }
                                .font(.caption.weight(.bold))
                                .foregroundStyle(palette.onPrimary)
                                .padding(.horizontal, 14)
                                .padding(.vertical, 6)
                                .background(palette.primary, in: Capsule())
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

    private func modeBtn(_ mode: TransformMode, title: String) -> some View {
        let active = viewModel.transformState.mode == mode
        return Button {
            viewModel.updateTransformState(viewModel.transformState.withMode(mode))
        } label: {
            Text(title)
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
                .font(.caption.weight(.medium))
                .foregroundStyle(palette.onSurface)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(palette.surfaceContainerHigh, in: Capsule())
        }
        .buttonStyle(.plain)
    }
}
