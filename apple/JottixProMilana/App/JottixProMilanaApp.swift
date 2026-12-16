import SwiftUI

@main
struct JottixProMilanaApp: App {
    @StateObject private var viewModel = StudioViewModel()
    @Environment(\.colorScheme) private var systemColorScheme

    var body: some Scene {
        WindowGroup {
            let isDark: Bool = {
                switch viewModel.settings.themeMode {
                case .dark: return true
                case .light: return false
                case .system: return systemColorScheme == .dark
                }
            }()
            let palette = isDark ? StudioPalette.dark : StudioPalette.light

            Group {
                if viewModel.activeProject == nil {
                    GalleryView(viewModel: viewModel)
                } else {
                    StudioView(viewModel: viewModel)
                }
            }
            .environment(\.studioPalette, palette)
            .preferredColorScheme(resolveStudioColorScheme(viewModel.settings.themeMode))
        }
    }
}
