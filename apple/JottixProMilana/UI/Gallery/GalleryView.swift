import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct GalleryView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.studioPalette) private var palette

    @State private var showNewCanvas = false
    @State private var showPsdImporter = false
    @State private var renamingProject: ProjectSummary? = nil
    @State private var renameText: String = ""
    @State private var deletingProject: ProjectSummary? = nil

    private let columns = [
        GridItem(.adaptive(minimum: 220, maximum: 300), spacing: 18),
    ]

    var body: some View {
        ZStack {
            palette.background.ignoresSafeArea()

            VStack(spacing: 0) {
                headerBar
                Divider().background(palette.outlineVariant.opacity(0.65))

                if viewModel.projects.isEmpty {
                    emptyState
                } else {
                    ScrollView {
                        LazyVGrid(columns: columns, spacing: 18) {
                            ForEach(viewModel.projects) { summary in
                                projectCard(summary)
                            }
                        }
                        .padding(24)
                    }
                }
            }

            if viewModel.isImportingPsd {
                Color.black.opacity(0.35).ignoresSafeArea()
                VStack(spacing: 12) {
                    ProgressView()
                    Text(L10n.str("importing_psd"))
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(palette.onSurface)
                }
                .padding(24)
                .background(palette.surface, in: RoundedRectangle(cornerRadius: 18))
            }

            if let msg = viewModel.statusMessage {
                VStack {
                    Spacer()
                    Text(msg)
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 9)
                        .background(Color.black.opacity(0.78), in: Capsule())
                        .padding(.bottom, 28)
                }
                .transition(.opacity)
            }
        }
        .sheet(isPresented: $showNewCanvas) {
            NewCanvasSheet { title, w, h, dpi, bgArgb, bgVisible in
                viewModel.createAndOpenProject(
                    title: title,
                    width: w,
                    height: h,
                    dpi: dpi,
                    bgColorArgb: bgArgb,
                    bgVisible: bgVisible
                )
            }
        }
        .fileImporter(
            isPresented: $showPsdImporter,
            allowedContentTypes: [UTType(filenameExtension: "psd") ?? .data],
            allowsMultipleSelection: false
        ) { result in
            if case .success(let urls) = result, let first = urls.first {
                viewModel.importPsd(from: first)
            }
        }
        .alert(L10n.str("rename_project"), isPresented: Binding(
            get: { renamingProject != nil },
            set: { if !$0 { renamingProject = nil } }
        )) {
            TextField(L10n.str("canvas_name_label"), text: $renameText)
            Button(L10n.str("cancel"), role: .cancel) { renamingProject = nil }
            Button(L10n.str("save")) {
                if let p = renamingProject {
                    viewModel.renameProject(projectId: p.id, newTitle: renameText)
                }
                renamingProject = nil
            }
        }
        .alert(L10n.str("delete_project_title"), isPresented: Binding(
            get: { deletingProject != nil },
            set: { if !$0 { deletingProject = nil } }
        )) {
            Button(L10n.str("cancel"), role: .cancel) { deletingProject = nil }
            Button(L10n.str("delete"), role: .destructive) {
                if let p = deletingProject {
                    viewModel.deleteProject(projectId: p.id)
                }
                deletingProject = nil
            }
        } message: {
            if let p = deletingProject {
                Text(L10n.fmt("delete_project_confirm", p.metadata.title))
            }
        }
    }

    private var headerBar: some View {
        HStack(spacing: 14) {
            JottixLogoMark(size: 42)
            VStack(alignment: .leading, spacing: 2) {
                Text(L10n.str("app_name"))
                    .font(.title2.weight(.semibold))
                    .foregroundStyle(palette.onSurface)
                Text(L10n.fmt("gallery_subtitle", viewModel.projects.count))
                    .font(.caption)
                    .foregroundStyle(palette.onSurfaceVariant)
            }

            Spacer()

            Button {
                viewModel.toggleTheme()
            } label: {
                Image(systemName: viewModel.isDarkActive ? "sun.max.fill" : "moon.fill")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(palette.onSurface)
                    .frame(width: 38, height: 38)
                    .background(palette.surfaceContainerHigh, in: Circle())
            }
            .accessibilityLabel(L10n.str("toggle_theme"))

            Button {
                showPsdImporter = true
            } label: {
                Label(L10n.str("import_psd"), systemImage: "doc.badge.plus")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(palette.onSurface)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 9)
                    .background(palette.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 12))
            }

            Button {
                showNewCanvas = true
            } label: {
                Label(L10n.str("new_canvas_button"), systemImage: "plus")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.onPrimary)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 9)
                    .background(palette.primary, in: RoundedRectangle(cornerRadius: 12))
            }
        }
        .padding(.horizontal, 22)
        .padding(.vertical, 14)
        .background(palette.surface)
    }

    private var emptyState: some View {
        VStack(spacing: 16) {
            Spacer()
            JottixLogoMark(size: 72)
            Text(L10n.str("empty_gallery_title"))
                .font(.title2.weight(.semibold))
                .foregroundStyle(palette.onSurface)
            Text(L10n.str("empty_gallery_subtitle"))
                .font(.subheadline)
                .foregroundStyle(palette.onSurfaceVariant)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 420)

            HStack(spacing: 12) {
                Button {
                    showNewCanvas = true
                } label: {
                    Label(L10n.str("new_canvas_button"), systemImage: "plus")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.onPrimary)
                        .padding(.horizontal, 18)
                        .padding(.vertical, 11)
                        .background(palette.primary, in: RoundedRectangle(cornerRadius: 14))
                }
                Button {
                    showPsdImporter = true
                } label: {
                    Label(L10n.str("import_psd"), systemImage: "doc.badge.plus")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(palette.onSurface)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 11)
                        .background(palette.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 14))
                }
            }
            .padding(.top, 4)
            Spacer()
        }
        .padding(32)
    }

    private func projectCard(_ summary: ProjectSummary) -> some View {
        let meta = summary.metadata
        return VStack(alignment: .leading, spacing: 0) {
            ZStack {
                CheckerboardPattern()
                if let path = summary.thumbnailPath, let img = UIImage(contentsOfFile: path) {
                    Image(uiImage: img)
                        .resizable()
                        .scaledToFill()
                }
            }
            .frame(height: 168)
            .clipped()
            .contentShape(Rectangle())
            .onTapGesture {
                viewModel.openProject(projectId: meta.id)
            }

            HStack(alignment: .center, spacing: 8) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(meta.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.onSurface)
                        .lineLimit(1)
                    let layerCount = meta.layers.filter { $0.type != .group }.count
                    Text("\(meta.width) × \(meta.height) px • \(layerCount) \(layerCount == 1 ? L10n.str("layer_unit") : L10n.str("layers_unit"))")
                        .font(.caption2)
                        .foregroundStyle(palette.onSurfaceVariant)
                        .lineLimit(1)
                }

                Spacer()

                Menu {
                    Button {
                        renameText = meta.title
                        renamingProject = summary
                    } label: {
                        Label(L10n.str("rename"), systemImage: "pencil")
                    }
                    Button {
                        viewModel.duplicateProject(projectId: meta.id)
                    } label: {
                        Label(L10n.str("duplicate"), systemImage: "plus.square.on.square")
                    }
                    Divider()
                    Button(role: .destructive) {
                        deletingProject = summary
                    } label: {
                        Label(L10n.str("delete"), systemImage: "trash")
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .font(.title3)
                        .foregroundStyle(palette.onSurfaceVariant)
                        .padding(6)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .background(palette.surface)
        }
        .clipShape(RoundedRectangle(cornerRadius: 16))
        .overlay(
            RoundedRectangle(cornerRadius: 16)
                .stroke(palette.outlineVariant.opacity(0.8), lineWidth: 1)
        )
    }
}

private struct CheckerboardPattern: View {
    var body: some View {
        Canvas { ctx, size in
            let tile: CGFloat = 14
            let cols = Int(ceil(size.width / tile))
            let rows = Int(ceil(size.height / tile))
            for r in 0..<rows {
                for c in 0..<cols {
                    let isLight = (r + c) % 2 == 0
                    ctx.fill(
                        Path(CGRect(x: CGFloat(c) * tile, y: CGFloat(r) * tile, width: tile, height: tile)),
                        with: .color(isLight ? Color(white: 0.90) : Color(white: 0.78))
                    )
                }
            }
        }
    }
}
