import SwiftUI
import UIKit

struct ExportSheetView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.dismiss) private var dismiss

    @State private var format: ExportFormat = .png
    @State private var includeBackground: Bool = true
    @State private var quality: Float = 0.92
    @State private var shareURL: URL? = nil

    var body: some View {
        NavigationStack {
            Form {
                Section(L10n.str("export_title")) {
                    Picker("", selection: $format) {
                        ForEach(ExportFormat.allCases) { f in
                            Text(f.label).tag(f)
                        }
                    }
                    .pickerStyle(.segmented)

                    if format == .png {
                        Toggle(isOn: $includeBackground) {
                            VStack(alignment: .leading) {
                                Text(L10n.str("include_background"))
                                Text(L10n.str("include_background_hint"))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    } else {
                        VStack(alignment: .leading) {
                            HStack {
                                Text(L10n.str("export_quality"))
                                Spacer()
                                Text("\(Int((quality * 100).rounded()))%").foregroundStyle(.secondary)
                            }
                            Slider(value: $quality, in: 0.3...1.0)
                        }
                    }

                    Button {
                        viewModel.exportImageToPhotos(
                            format: format,
                            includeBackground: format == .jpeg ? true : includeBackground,
                            quality: quality
                        )
                    } label: {
                        Label(L10n.str("export_save_button"), systemImage: "photo.on.rectangle.angled")
                    }
                    .disabled(viewModel.isExporting)

                    Button {
                        viewModel.exportImageShareURL(
                            format: format,
                            includeBackground: format == .jpeg ? true : includeBackground,
                            quality: quality
                        ) { url in
                            shareURL = url
                        }
                    } label: {
                        Label(L10n.str("export_share_button"), systemImage: "square.and.arrow.up")
                    }
                    .disabled(viewModel.isExporting)
                }

                Section("Adobe Photoshop (.psd)") {
                    Text(L10n.str("export_psd_hint"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Button {
                        viewModel.exportPsdShareURL { url in
                            shareURL = url
                        }
                    } label: {
                        Label(L10n.str("export_psd_button"), systemImage: "doc.zipper")
                    }
                    .disabled(viewModel.isExporting)
                }

                Section(L10n.str("timelapse_section")) {
                    Text(L10n.fmt("timelapse_frames_count", viewModel.timelapseFrameCount))
                        .font(.caption)
                        .foregroundStyle(.secondary)

                    if viewModel.isExportingTimelapse {
                        ProgressView(value: Double(viewModel.timelapseExportProgress)) {
                            Text(L10n.fmt("timelapse_exporting", Int((viewModel.timelapseExportProgress * 100).rounded())))
                                .font(.caption)
                        }
                    } else {
                        Button {
                            viewModel.exportTimelapseToPhotos()
                        } label: {
                            Label(L10n.str("timelapse_export_mp4"), systemImage: "film")
                        }
                        .disabled(viewModel.timelapseFrameCount == 0)
                    }

                    if viewModel.timelapseFrameCount > 0 {
                        Button(role: .destructive) {
                            viewModel.clearTimelapse()
                        } label: {
                            Label(L10n.str("timelapse_clear"), systemImage: "trash")
                        }
                    }
                }
            }
            .navigationTitle(L10n.str("export"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.str("close")) { dismiss() }
                }
            }
            .sheet(item: Binding(
                get: { shareURL.map { ShareableFileItem(url: $0) } },
                set: { if $0 == nil { shareURL = nil } }
            )) { item in
                ActivityShareSheet(activityItems: [item.url])
            }
        }
    }
}

struct SettingsSheetView: View {
    @ObservedObject var viewModel: StudioViewModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section(L10n.str("input_mode_label")) {
                    Picker(L10n.str("input_mode_label"), selection: Binding(
                        get: { viewModel.settings.inputMode },
                        set: { mode in viewModel.updateSettings { $0.inputMode = mode } }
                    )) {
                        Text(L10n.str("input_stylus_only")).tag(InputMode.stylusOnlyDraw)
                        Text(L10n.str("input_stylus_and_finger")).tag(InputMode.stylusAndFingerDraw)
                    }

                    Toggle(isOn: Binding(
                        get: { viewModel.settings.showStylusHoverCursor },
                        set: { v in viewModel.updateSettings { $0.showStylusHoverCursor = v } }
                    )) {
                        VStack(alignment: .leading) {
                            Text(L10n.str("stylus_hover_cursor"))
                            Text(L10n.str("stylus_hover_cursor_hint")).font(.caption).foregroundStyle(.secondary)
                        }
                    }

                    Toggle(isOn: Binding(
                        get: { viewModel.settings.leftHandedMode },
                        set: { v in viewModel.updateSettings { $0.leftHandedMode = v } }
                    )) {
                        VStack(alignment: .leading) {
                            Text(L10n.str("left_handed_mode"))
                            Text(L10n.str("left_handed_mode_hint")).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }

                Section(L10n.str("theme_label")) {
                    Picker(L10n.str("theme_label"), selection: Binding(
                        get: { viewModel.settings.themeMode },
                        set: { mode in viewModel.updateSettings { $0.themeMode = mode } }
                    )) {
                        Text(L10n.str("theme_dark")).tag(ThemeMode.dark)
                        Text(L10n.str("theme_light")).tag(ThemeMode.light)
                        Text(L10n.str("theme_system")).tag(ThemeMode.system)
                    }
                    .pickerStyle(.segmented)
                }

                Section {
                    Toggle(isOn: Binding(
                        get: { viewModel.settings.quickShapeEnabled },
                        set: { v in viewModel.updateSettings { $0.quickShapeEnabled = v } }
                    )) {
                        VStack(alignment: .leading) {
                            Text(L10n.str("quick_shape_enabled"))
                            Text(L10n.str("quick_shape_hint")).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    Toggle(isOn: Binding(
                        get: { viewModel.settings.twoFingerUndoEnabled },
                        set: { v in viewModel.updateSettings { $0.twoFingerUndoEnabled = v; $0.threeFingerRedoEnabled = v } }
                    )) {
                        VStack(alignment: .leading) {
                            Text(L10n.str("gesture_two_finger_undo"))
                            Text(L10n.str("gesture_three_finger_redo_hint")).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    Toggle(isOn: Binding(
                        get: { viewModel.settings.longPressEyedropperEnabled },
                        set: { v in viewModel.updateSettings { $0.longPressEyedropperEnabled = v } }
                    )) {
                        VStack(alignment: .leading) {
                            Text(L10n.str("gesture_long_press_eyedropper"))
                            Text(L10n.str("gesture_long_press_eyedropper_hint")).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    Toggle(isOn: Binding(
                        get: { viewModel.settings.fourFingerZenEnabled },
                        set: { v in viewModel.updateSettings { $0.fourFingerZenEnabled = v } }
                    )) {
                        VStack(alignment: .leading) {
                            Text(L10n.str("gesture_four_finger_zen"))
                            Text(L10n.str("gesture_four_finger_zen_hint")).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    Toggle(isOn: Binding(
                        get: { viewModel.settings.threeFingerQuickMenuEnabled },
                        set: { v in viewModel.updateSettings { $0.threeFingerQuickMenuEnabled = v } }
                    )) {
                        VStack(alignment: .leading) {
                            Text(L10n.str("gesture_three_finger_quickmenu"))
                            Text(L10n.str("gesture_three_finger_quickmenu_hint")).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }

                Section(L10n.str("timelapse_section")) {
                    Toggle(isOn: Binding(
                        get: { viewModel.settings.timelapseEnabled },
                        set: { v in viewModel.updateSettings { $0.timelapseEnabled = v } }
                    )) {
                        VStack(alignment: .leading) {
                            Text(L10n.str("timelapse_enabled"))
                            Text(L10n.str("timelapse_enabled_hint")).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }

                if let project = viewModel.activeProject {
                    Section(L10n.str("canvas_info_label")) {
                        HStack {
                            Text(project.title)
                            Spacer()
                            Text("\(project.width) × \(project.height) px • \(project.dpi) DPI")
                                .foregroundStyle(.secondary)
                        }
                        Button(L10n.str("fit_canvas")) {
                            viewModel.renderer.fitToViewport()
                            dismiss()
                        }
                    }
                }
            }
            .navigationTitle(L10n.str("studio_settings_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(L10n.str("done")) { dismiss() }
                }
            }
        }
    }
}

private struct ShareableFileItem: Identifiable {
    let id = UUID()
    let url: URL
}

struct ActivityShareSheet: UIViewControllerRepresentable {
    let activityItems: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: activityItems, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
