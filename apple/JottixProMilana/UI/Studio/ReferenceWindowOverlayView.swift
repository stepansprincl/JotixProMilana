import PhotosUI
import SwiftUI
import UIKit

struct ReferenceWindowOverlayView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette

    @State private var tab: Int = 0
    @State private var offset: CGSize = .zero
    @State private var dragStart: CGSize = .zero
    @State private var photoItem: PhotosPickerItem? = nil

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 6) {
                Text(L10n.str("reference_window_title"))
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(palette.onSurface)
                Spacer()
                Button {
                    viewModel.updateSettings { $0.showReferenceWindow = false }
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(palette.onSurfaceVariant)
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 7)
            .background(palette.surfaceContainerHigh)
            .gesture(
                DragGesture()
                    .onChanged { val in
                        offset = CGSize(width: dragStart.width + val.translation.width, height: dragStart.height + val.translation.height)
                    }
                    .onEnded { _ in
                        dragStart = offset
                    }
            )

            Picker("", selection: $tab) {
                Text(L10n.str("reference_tab_canvas")).tag(0)
                Text(L10n.str("reference_tab_image")).tag(1)
            }
            .pickerStyle(.segmented)
            .padding(6)

            ZStack {
                Color.black.opacity(0.15)
                if tab == 0 {
                    if let preview = viewModel.canvasPreviewImage {
                        Image(uiImage: preview)
                            .resizable()
                            .scaledToFit()
                            .padding(4)
                    } else {
                        Text(L10n.str("reference_no_preview"))
                            .font(.caption2)
                            .foregroundStyle(palette.onSurfaceVariant)
                    }
                } else {
                    if let refImg = viewModel.referenceImage {
                        Image(uiImage: refImg)
                            .resizable()
                            .scaledToFit()
                            .padding(4)
                    } else {
                        PhotosPicker(selection: $photoItem, matching: .images) {
                            Label(L10n.str("pick_reference_image"), systemImage: "photo")
                                .font(.caption.weight(.medium))
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .background(palette.primary, in: Capsule())
                                .foregroundStyle(palette.onPrimary)
                        }
                    }
                }
            }
            .frame(width: 210, height: 170)

            if tab == 1 && viewModel.referenceImage != nil {
                PhotosPicker(selection: $photoItem, matching: .images) {
                    Text(L10n.str("pick_reference_image"))
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(palette.primary)
                        .padding(.vertical, 6)
                }
            }
        }
        .frame(width: 210)
        .background(palette.surface, in: RoundedRectangle(cornerRadius: 14))
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(palette.outlineVariant, lineWidth: 1))
        .shadow(color: .black.opacity(0.3), radius: 10)
        .offset(offset)
        .onChange(of: photoItem) { _, newItem in
            guard let item = newItem else { return }
            Task {
                if let data = try? await item.loadTransferable(type: Data.self),
                   let img = UIImage(data: data) {
                    await MainActor.run { viewModel.referenceImage = img }
                }
                await MainActor.run { photoItem = nil }
            }
        }
    }
}
