import SwiftUI

struct TextToolSheetView: View {
    let initialConfig: TextLayerConfig
    let onCancel: () -> Void
    let onCommit: (TextLayerConfig) -> Void

    @State private var config: TextLayerConfig

    init(initialConfig: TextLayerConfig, onCancel: @escaping () -> Void, onCommit: @escaping (TextLayerConfig) -> Void) {
        self.initialConfig = initialConfig
        self.onCancel = onCancel
        self.onCommit = onCommit
        self._config = State(initialValue: initialConfig)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(L10n.str("text_placeholder"), text: $config.text, axis: .vertical)
                        .lineLimit(3...6)
                }

                Section {
                    Picker(L10n.str("text_font"), selection: $config.fontFamily) {
                        ForEach(TextFontFamily.allCases) { f in
                            Text(f.displayName).tag(f)
                        }
                    }
                    .pickerStyle(.segmented)

                    VStack(alignment: .leading) {
                        HStack {
                            Text(L10n.str("text_size"))
                            Spacer()
                            Text("\(Int(config.fontSizePx)) px").foregroundStyle(.secondary)
                        }
                        Slider(value: $config.fontSizePx, in: 16...360)
                    }

                    VStack(alignment: .leading) {
                        HStack {
                            Text(L10n.str("text_tracking"))
                            Spacer()
                            Text(String(format: "%.2f", config.letterSpacing)).foregroundStyle(.secondary)
                        }
                        Slider(value: $config.letterSpacing, in: -0.15...0.6)
                    }

                    Toggle(L10n.str("text_bold"), isOn: $config.isBold)
                    Toggle(L10n.str("text_italic"), isOn: $config.isItalic)

                    Picker("", selection: $config.align) {
                        Image(systemName: "text.alignleft").tag(TextAlignOption.left)
                        Image(systemName: "text.aligncenter").tag(TextAlignOption.center)
                        Image(systemName: "text.alignright").tag(TextAlignOption.right)
                    }
                    .pickerStyle(.segmented)
                }
            }
            .navigationTitle(L10n.str("text_tool_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.str("cancel"), action: onCancel)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L10n.str("apply")) {
                        onCommit(config)
                    }
                    .disabled(config.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }
}
