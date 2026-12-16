import SwiftUI

private struct QuickMenuAction: Identifiable {
    let id: Int
    let title: String
    let icon: String
    let run: () -> Void
}

struct QuickMenuOverlayView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette

    private var actions: [QuickMenuAction] {
        [
            QuickMenuAction(id: 0, title: L10n.str("undo"), icon: "arrow.uturn.backward") {
                viewModel.renderer.undo()
            },
            QuickMenuAction(id: 1, title: L10n.str("redo"), icon: "arrow.uturn.forward") {
                viewModel.renderer.redo()
            },
            QuickMenuAction(id: 2, title: L10n.str("flip_horizontal"), icon: "arrow.left.and.right.righttriangle.left.righttriangle.right") {
                viewModel.renderer.toggleFlipHorizontal()
                viewModel.showStatus(L10n.str("status_flipped_h"))
            },
            QuickMenuAction(id: 3, title: L10n.str("flip_vertical"), icon: "arrow.up.and.down.righttriangle.up.righttriangle.down") {
                viewModel.renderer.toggleFlipVertical()
                viewModel.showStatus(L10n.str("status_flipped_v"))
            },
            QuickMenuAction(id: 4, title: L10n.str("clear_layer"), icon: "trash") {
                viewModel.clearActiveLayer()
            },
            QuickMenuAction(id: 5, title: L10n.str("fit_canvas"), icon: "viewfinder") {
                viewModel.renderer.fitToViewport()
            },
        ]
    }

    var body: some View {
        if let center = viewModel.quickMenuPosition {
            GeometryReader { geo in
                let cx = min(max(center.x, 140), geo.size.width - 140)
                let cy = min(max(center.y, 140), geo.size.height - 140)
                let items = actions
                ZStack {
                    Color.black.opacity(0.25)
                        .ignoresSafeArea()
                        .onTapGesture { viewModel.quickMenuPosition = nil }

                    ForEach(items) { item in
                        menuButton(item, cx: cx, cy: cy, total: items.count)
                    }

                    closeButton(cx: cx, cy: cy)
                }
            }
        }
    }

    private func menuButton(_ item: QuickMenuAction, cx: CGFloat, cy: CGFloat, total: Int) -> some View {
        let angle = (Double(item.id) / Double(max(total, 1))) * 2.0 * Double.pi - Double.pi / 2.0
        let radius: CGFloat = 104
        let xPos: CGFloat = cx + CGFloat(cos(angle)) * radius
        let yPos: CGFloat = cy + CGFloat(sin(angle)) * radius

        return Button {
            item.run()
            viewModel.quickMenuPosition = nil
        } label: {
            VStack(spacing: 4) {
                Image(systemName: item.icon)
                    .font(.system(size: 16, weight: .semibold))
                Text(item.title)
                    .font(.system(size: 10, weight: .medium))
                    .lineLimit(1)
            }
            .foregroundStyle(palette.onSurface)
            .frame(width: 82, height: 54)
            .background(palette.surface.opacity(0.96), in: RoundedRectangle(cornerRadius: 14))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(palette.outlineVariant, lineWidth: 1))
            .shadow(color: .black.opacity(0.25), radius: 6)
        }
        .position(x: xPos, y: yPos)
    }

    private func closeButton(cx: CGFloat, cy: CGFloat) -> some View {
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
