import PhotosUI
import SwiftUI
import UIKit

struct LayersPanelView: View {
    @ObservedObject var viewModel: StudioViewModel
    let canPin: Bool
    @Environment(\.studioPalette) private var palette

    @State private var photoPickerItem: PhotosPickerItem? = nil
    @State private var renamingLayer: LayerModel? = nil
    @State private var renameText: String = ""

    private var project: ProjectMetadata? { viewModel.activeProject }

    /// Display top-most layer first
    private var orderedDisplayLayers: [LayerModel] {
        guard let project else { return [] }
        let topDown = Array(project.layers.reversed())
        return topDown.filter { layer in
            guard let gid = layer.parentGroupId else { return true }
            return !viewModel.collapsedGroupIds.contains(gid)
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            // Header
            HStack(spacing: 8) {
                Text(L10n.str("layers"))
                    .font(.headline)
                    .foregroundStyle(palette.onSurface)
                Spacer()

                PhotosPicker(selection: $photoPickerItem, matching: .images) {
                    Image(systemName: "photo.badge.plus")
                        .foregroundStyle(palette.onSurface)
                }
                .accessibilityLabel(L10n.str("import_photo_layer"))

                Button { viewModel.addGroup() } label: {
                    Image(systemName: "folder.badge.plus")
                        .foregroundStyle(palette.onSurface)
                }
                .accessibilityLabel(L10n.str("add_group"))

                Button { viewModel.addLayer() } label: {
                    Image(systemName: "plus.circle.fill")
                        .font(.title3)
                        .foregroundStyle(palette.primary)
                }
                .accessibilityLabel(L10n.str("add_layer"))

                if canPin {
                    Button {
                        viewModel.updateSettings { $0.pinnedLayersPanel.toggle() }
                    } label: {
                        Image(systemName: viewModel.settings.pinnedLayersPanel ? "pin.fill" : "pin")
                            .foregroundStyle(viewModel.settings.pinnedLayersPanel ? palette.primary : palette.onSurfaceVariant)
                    }
                }
            }

            // Active layer opacity & blend mode quick bar
            if let active = viewModel.activeLayer {
                VStack(spacing: 6) {
                    HStack(spacing: 8) {
                        Text(L10n.str("opacity"))
                            .font(.caption2)
                            .foregroundStyle(palette.onSurfaceVariant)
                        Slider(
                            value: Binding(
                                get: { active.opacity },
                                set: { viewModel.setLayerOpacity(active.id, opacity: $0) }
                            ),
                            in: 0...1
                        )
                        .tint(palette.primary)
                        Text("\(Int((active.opacity * 100).rounded()))%")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(palette.onSurfaceVariant)
                            .frame(width: 36, alignment: .trailing)
                    }

                    if active.type != .group {
                        HStack {
                            Text(L10n.str("blend_mode"))
                                .font(.caption2)
                                .foregroundStyle(palette.onSurfaceVariant)
                            Spacer()
                            Menu {
                                ForEach(JottixBlendMode.allCases) { mode in
                                    Button {
                                        viewModel.setLayerBlendMode(active.id, blendMode: mode)
                                    } label: {
                                        HStack {
                                            Text(mode.displayName)
                                            if mode == active.blendMode {
                                                Image(systemName: "checkmark")
                                            }
                                        }
                                    }
                                }
                            } label: {
                                HStack(spacing: 4) {
                                    Text(active.blendMode.displayName)
                                        .font(.caption.weight(.medium))
                                    Image(systemName: "chevron.up.chevron.down")
                                        .font(.caption2)
                                }
                                .foregroundStyle(palette.primary)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(palette.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 7))
                            }
                        }
                    }
                }
                .padding(8)
                .background(palette.surfaceContainer, in: RoundedRectangle(cornerRadius: 10))
            }

            // Layer list
            ScrollView {
                LazyVStack(spacing: 6) {
                    ForEach(orderedDisplayLayers) { layer in
                        layerRow(layer)
                    }
                }
            }
            .frame(maxHeight: 340)

            Divider()

            // Footer actions
            HStack(spacing: 8) {
                Button {
                    viewModel.mergeActiveLayerDown()
                } label: {
                    Text(L10n.str("merge_down"))
                        .font(.caption.weight(.medium))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 7)
                        .background(palette.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 8))
                }
                .disabled(!viewModel.canMergeActiveLayerDown)

                Button {
                    viewModel.flattenAllLayers()
                } label: {
                    Text(L10n.str("flatten_layers"))
                        .font(.caption.weight(.medium))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 7)
                        .background(palette.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 8))
                }
            }
            .foregroundStyle(palette.onSurface)
        }
        .padding(14)
        .frame(width: 300)
        .background(palette.surface, in: RoundedRectangle(cornerRadius: 18))
        .overlay(RoundedRectangle(cornerRadius: 18).stroke(palette.outlineVariant, lineWidth: 1))
        .shadow(color: .black.opacity(0.25), radius: 12, y: 4)
        .onChange(of: photoPickerItem) { _, newItem in
            guard let item = newItem else { return }
            Task {
                if let data = try? await item.loadTransferable(type: Data.self),
                   let img = UIImage(data: data) {
                    await MainActor.run {
                        viewModel.importPhotoAsLayer(img)
                    }
                }
                await MainActor.run { photoPickerItem = nil }
            }
        }
        .alert(L10n.str("rename_layer"), isPresented: Binding(
            get: { renamingLayer != nil },
            set: { if !$0 { renamingLayer = nil } }
        )) {
            TextField(L10n.str("layer_name_label"), text: $renameText)
            Button(L10n.str("cancel"), role: .cancel) { renamingLayer = nil }
            Button(L10n.str("save")) {
                if let l = renamingLayer {
                    viewModel.renameLayer(l.id, newName: renameText)
                }
                renamingLayer = nil
            }
        }
    }

    private func layerRow(_ layer: LayerModel) -> some View {
        let isActive = project?.activeLayerId == layer.id
        let isGroup = layer.type == .group
        let isEditingMask = viewModel.editingMaskLayerId == layer.id
        let indent: CGFloat = layer.parentGroupId != nil ? 16 : 0
        let groups = project?.layers.filter { $0.type == .group } ?? []

        return HStack(spacing: 8) {
            if indent > 0 {
                Spacer().frame(width: indent)
            }

            if isGroup {
                Button {
                    viewModel.toggleGroupCollapsed(layer.id)
                } label: {
                    Image(systemName: viewModel.collapsedGroupIds.contains(layer.id) ? "chevron.right" : "chevron.down")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(palette.onSurfaceVariant)
                        .frame(width: 24, height: 34)
                }
                Image(systemName: "folder.fill")
                    .font(.title3)
                    .foregroundStyle(palette.primary)
            } else {
                if layer.clippingMask {
                    Image(systemName: "arrow.turn.down.right")
                        .font(.caption2)
                        .foregroundStyle(palette.primary)
                }
                // Thumbnail
                ZStack {
                    Color.gray.opacity(0.2)
                    if let thumb = viewModel.layerThumbnails[layer.id] {
                        Image(uiImage: thumb)
                            .resizable()
                            .scaledToFill()
                    }
                }
                .frame(width: 36, height: 36)
                .clipShape(RoundedRectangle(cornerRadius: 6))
                .overlay(RoundedRectangle(cornerRadius: 6).stroke(palette.outlineVariant, lineWidth: 1))

                // Optional mask thumb
                if layer.hasLayerMask {
                    ZStack {
                        Color.white
                        if let mThumb = viewModel.maskThumbnails[layer.id] {
                            Image(uiImage: mThumb)
                                .resizable()
                                .scaledToFill()
                        }
                    }
                    .frame(width: 26, height: 36)
                    .clipShape(RoundedRectangle(cornerRadius: 5))
                    .overlay(
                        RoundedRectangle(cornerRadius: 5)
                            .stroke(isEditingMask ? palette.tertiary : palette.outlineVariant, lineWidth: isEditingMask ? 2 : 1)
                    )
                    .onTapGesture {
                        viewModel.selectLayer(layer.id)
                        viewModel.toggleEditLayerMask(layer.id)
                    }
                }
            }

            VStack(alignment: .leading, spacing: 2) {
                Text(layer.name)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(palette.onSurface)
                    .lineLimit(1)

                HStack(spacing: 4) {
                    if isGroup {
                        badge(L10n.str("group_subtitle"))
                    } else {
                        if layer.alphaLock { badge("α") }
                        if layer.clippingMask { badge(L10n.str("clip_short")) }
                        if layer.isReference { badge("Ref") }
                        if isEditingMask { badge(L10n.str("mask_short")) }
                        Text("\(Int((layer.opacity * 100).rounded()))%")
                            .font(.system(size: 10))
                            .foregroundStyle(palette.onSurfaceVariant)
                    }
                }
            }

            Spacer()

            if layer.isLocked {
                Image(systemName: "lock.fill")
                    .font(.caption2)
                    .foregroundStyle(palette.onSurfaceVariant)
            }

            Button {
                viewModel.toggleLayerVisibility(layer.id)
            } label: {
                Image(systemName: layer.isVisible ? "eye.fill" : "eye.slash")
                    .font(.caption)
                    .foregroundStyle(layer.isVisible ? palette.onSurface : palette.onSurfaceVariant.opacity(0.45))
                    .frame(width: 26, height: 26)
            }
            .buttonStyle(.plain)

            Menu {
                Button {
                    renameText = layer.name
                    renamingLayer = layer
                } label: {
                    Label(L10n.str("rename_layer"), systemImage: "pencil")
                }

                if !isGroup {
                    Button { viewModel.toggleLayerAlphaLock(layer.id) } label: {
                        Label(L10n.str("alpha_lock"), systemImage: layer.alphaLock ? "checkmark.square" : "square")
                    }
                    Button { viewModel.toggleClippingMask(layer.id) } label: {
                        Label(L10n.str("clipping_mask"), systemImage: layer.clippingMask ? "checkmark.square" : "square")
                    }
                    Button { viewModel.toggleReferenceLayer(layer.id) } label: {
                        Label(L10n.str("reference_layer"), systemImage: layer.isReference ? "checkmark.square" : "square")
                    }
                    if layer.hasLayerMask {
                        Button { viewModel.toggleEditLayerMask(layer.id) } label: {
                            Label(L10n.str("editing_mask"), systemImage: isEditingMask ? "checkmark.circle" : "circle")
                        }
                        Button(role: .destructive) { viewModel.removeLayerMask(layer.id) } label: {
                            Label(L10n.str("remove_mask"), systemImage: "theatermask.and.paintbrush")
                        }
                    } else {
                        Button { viewModel.addLayerMask(layer.id) } label: {
                            Label(L10n.str("add_mask"), systemImage: "theatermask.and.paintbrush")
                        }
                    }
                    Button { viewModel.duplicateLayer(layer.id) } label: {
                        Label(L10n.str("duplicate"), systemImage: "plus.square.on.square")
                    }
                    Button { viewModel.clearActiveLayer() } label: {
                        Label(L10n.str("clear_layer"), systemImage: "eraser")
                    }

                    if !groups.isEmpty {
                        Menu(L10n.str("move_to_group")) {
                            if layer.parentGroupId != nil {
                                Button(L10n.str("remove_from_group")) {
                                    viewModel.assignLayerToGroup(layer.id, groupId: nil)
                                }
                            }
                            ForEach(groups) { g in
                                Button(g.name) {
                                    viewModel.assignLayerToGroup(layer.id, groupId: g.id)
                                }
                            }
                        }
                    }
                }

                Divider()
                Button { viewModel.toggleLayerLock(layer.id) } label: {
                    Label(L10n.str("lock_layer"), systemImage: layer.isLocked ? "lock.open" : "lock")
                }
                Button { viewModel.moveLayerUp(layer.id) } label: {
                    Label(L10n.str("move_up"), systemImage: "arrow.up")
                }
                Button { viewModel.moveLayerDown(layer.id) } label: {
                    Label(L10n.str("move_down"), systemImage: "arrow.down")
                }
                Divider()
                Button(role: .destructive) { viewModel.deleteLayer(layer.id) } label: {
                    Label(L10n.str("delete"), systemImage: "trash")
                }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(palette.onSurfaceVariant)
                    .frame(width: 24, height: 26)
            }
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .background(isActive ? palette.primaryContainer.opacity(0.45) : palette.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 10))
        .overlay(
            RoundedRectangle(cornerRadius: 10)
                .stroke(isActive ? palette.primary : Color.clear, lineWidth: 1.5)
        )
        .contentShape(Rectangle())
        .onTapGesture {
            viewModel.selectLayer(layer.id)
        }
    }

    private func badge(_ text: String) -> some View {
        Text(text)
            .font(.system(size: 9, weight: .bold))
            .foregroundStyle(palette.primary)
            .padding(.horizontal, 5)
            .padding(.vertical, 1)
            .background(palette.primary.opacity(0.15), in: Capsule())
    }
}
