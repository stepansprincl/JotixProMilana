import SwiftUI
import UIKit

struct NewCanvasSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.studioPalette) private var palette

    let onCreate: (String, Int, Int, Int, Int32, Bool) -> Void

    @State private var title: String = ""
    @State private var widthText: String = "2048"
    @State private var heightText: String = "2048"
    @State private var selectedPresetId: String = "square_2k"
    @State private var selectedDpi: Int = 300
    @State private var bgVisible: Bool = true
    @State private var bgColorArgb: UInt32 = 0xFFFFFFFF

    private var presets: [CanvasPreset] {
        let bounds = UIScreen.main.nativeBounds
        return CanvasPresets.builtIn(screenWidth: Int(bounds.width), screenHeight: Int(bounds.height))
    }

    private var parsedW: Int? { Int(widthText.trimmingCharacters(in: .whitespaces)) }
    private var parsedH: Int? { Int(heightText.trimmingCharacters(in: .whitespaces)) }
    private var isValid: Bool {
        guard let w = parsedW, let h = parsedH else { return false }
        return CanvasMemoryCalculator.isValidDimensions(width: w, height: h)
    }

    private let bgSwatches: [(UInt32, Bool)] = [
        (0xFFFFFFFF, true),
        (0xFFF6F2E9, true),
        (0xFF1A1C20, true),
        (0xFF000000, false),
    ]

    var body: some View {
        NavigationStack {
            Form {
                Section(L10n.str("presets_label")) {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            ForEach(presets) { preset in
                                Button {
                                    selectedPresetId = preset.id
                                    widthText = "\(preset.width)"
                                    heightText = "\(preset.height)"
                                    selectedDpi = preset.dpi
                                } label: {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(preset.localizedName)
                                            .font(.caption.weight(.semibold))
                                        Text("\(preset.width)×\(preset.height)")
                                            .font(.caption2)
                                            .opacity(0.8)
                                    }
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 8)
                                    .foregroundStyle(selectedPresetId == preset.id ? palette.onPrimary : palette.onSurface)
                                    .background(
                                        selectedPresetId == preset.id ? palette.primary : palette.surfaceContainerHigh,
                                        in: RoundedRectangle(cornerRadius: 10)
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }

                Section {
                    TextField(L10n.str("untitled_artwork"), text: $title)
                    HStack {
                        VStack(alignment: .leading) {
                            Text(L10n.str("width_px")).font(.caption).foregroundStyle(.secondary)
                            TextField("2048", text: $widthText)
                                .keyboardType(.numberPad)
                        }
                        Button {
                            let tmp = widthText
                            widthText = heightText
                            heightText = tmp
                        } label: {
                            Image(systemName: "arrow.left.arrow.right")
                                .padding(8)
                        }
                        .accessibilityLabel(L10n.str("swap_dimensions"))
                        VStack(alignment: .leading) {
                            Text(L10n.str("height_px")).font(.caption).foregroundStyle(.secondary)
                            TextField("2048", text: $heightText)
                                .keyboardType(.numberPad)
                        }
                    }

                    if let w = parsedW, let h = parsedH, isValid {
                        let maxLayers = CanvasMemoryCalculator.estimateMaxLayers(width: w, height: h)
                        Text(L10n.fmt("max_layers_estimate", maxLayers))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    } else {
                        Text(L10n.fmt("invalid_dimensions_hint", CanvasMemoryCalculator.minCanvasDim, CanvasMemoryCalculator.maxCanvasDim))
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }

                Section(L10n.str("background_label")) {
                    HStack(spacing: 12) {
                        ForEach(Array(bgSwatches.enumerated()), id: \.offset) { _, item in
                            let (argb, vis) = item
                            let selected = bgVisible == vis && (!vis || bgColorArgb == argb)
                            Button {
                                bgVisible = vis
                                bgColorArgb = argb
                            } label: {
                                ZStack {
                                    if vis {
                                        Circle().fill(Color(argb: argb))
                                    } else {
                                        Circle().fill(Color.gray.opacity(0.25))
                                        Image(systemName: "checkerboard.rectangle")
                                            .font(.caption)
                                            .foregroundStyle(.primary)
                                    }
                                }
                                .frame(width: 34, height: 34)
                                .overlay(
                                    Circle().stroke(selected ? palette.primary : Color.gray.opacity(0.4), lineWidth: selected ? 3 : 1)
                                )
                            }
                            .buttonStyle(.plain)
                        }
                        if !bgVisible {
                            Text(L10n.str("transparent")).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
            }
            .navigationTitle(L10n.str("new_canvas_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.str("cancel")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L10n.str("create_canvas")) {
                        guard let w = parsedW, let h = parsedH, isValid else { return }
                        onCreate(title, w, h, selectedDpi, Int32(bitPattern: bgColorArgb), bgVisible)
                        dismiss()
                    }
                    .disabled(!isValid)
                }
            }
        }
    }
}
