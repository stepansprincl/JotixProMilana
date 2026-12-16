import SwiftUI

struct QuickMenuOverlayView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette

    private var actions: [(String, String, () -> Void)] {
        [
            (L10n.str("undo"), "arrow.uturn.backward", { viewModel.renderer.undo() }),
            (L10n.str("redo"), "arrow.uturn.forward", { viewModel.renderer.redo() }),
            (L10n.str("flip_horizontal"), "arrow.left.and.right.righttriangle.left.righttriangle.right", {
                viewModel.renderer.toggleFlipHorizontal()
                viewModel.showStatus(L10n.str("status_flipped_h"))
            }),
            (L10n.str("flip_vertical"), "arrow.up.and.down.righttriangle.up.righttriangle.down", {
                viewModel.renderer.toggleFlipVertical()
                viewModel.showStatus(L10n.str("status_flipped_v"))
            }),
            (L10n.str("clear_layer"), "trash", { viewModel.clearActiveLayer() }),
            (L10n.str("fit_canvas"), "viewfinder", { viewModel.renderer.fitToViewport() }),
        ]
    }

    var body: some View {
        if let center = viewModel.quickMenuPosition {
            GeometryReader { geo in
                let cx = min(max(center.x, 140), geo.size.width - 140)
                let cy = min(max(center.y, 140), geo.size.height - 140)
                ZStack {
                    Color.black.opacity(0.25)
                        .ignoresSafeArea()
                        .onTapGesture { viewModel.quickMenuPosition = nil }

                    ZStack {
                        ForEach(Array(actions.enumerated()), id: \.offset) { idx, item in
                            let angle = (Double(idx) / Double(actions.count)) * 2 * .pi - .pi / 2
                            let r: CGFloat = 104
                            Button {
                                item.2()
                                viewModel.quickMenuPosition = nil
                            } label: {
                                VStack(spacing: 4) {
                                    Image(systemName: item.1)
                                        .font(.system(size: 16, weight: .semibold))
                                    Text(item.0)
                                        .font(.system(size: 10, weight: .medium))
                                        .lineLimit(1)
                                }
                                .foregroundStyle(palette.onSurface)
                                .frame(width: 82, height: 54)
                                .background(palette.surface.opacity(0.96), in: RoundedRectangle(cornerRadius: 14))
                                .overlay(RoundedRectangle(cornerRadius: 14).stroke(palette.outlineVariant, lineWidth: 1))
                                .shadow(color: .black.opacity(0.25), radius: 6)
                            }
                            .position(x: cx + cos(angle) * r, y: cy + sin(angle) * r)
                        }

                        Button {
                            viewModel.quickMenuPosition = nil
                        } label: {
                            Image(systemName: "xmark")
                                .font(.headline)
                                .foregroundStyle(palette.onPrimary)
                                .frame(width: 44, height: 44)
                                .background(palette.primary, in: Circle())
                                .shadow(color: .black.opacity(0.3), radius: 6)
                        }
                        .position(x: cx, y: cy)
                    }
                }
            }
        }
    }
}
