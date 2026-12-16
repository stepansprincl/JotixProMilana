import Foundation

struct CanvasPreset: Identifiable, Hashable {
    let id: String
    let nameEn: String
    let nameCs: String
    let width: Int
    let height: Int
    let dpi: Int

    var localizedName: String {
        let lang = Locale.preferredLanguages.first ?? "cs"
        return lang.hasPrefix("cs") ? nameCs : nameEn
    }
}

enum CanvasPresets {
    static func builtIn(screenWidth: Int, screenHeight: Int) -> [CanvasPreset] {
        let clampedW = min(max(screenWidth, 1024), 4096)
        let clampedH = min(max(screenHeight, 768), 4096)
        return [
            CanvasPreset(id: "screen", nameEn: "Screen Size", nameCs: "Velikost obrazovky", width: clampedW, height: clampedH, dpi: 264),
            CanvasPreset(id: "fhd_landscape", nameEn: "Full HD (16:9)", nameCs: "Full HD (16:9)", width: 1920, height: 1080, dpi: 150),
            CanvasPreset(id: "square_2k", nameEn: "Square 2K", nameCs: "Čtverec 2K", width: 2048, height: 2048, dpi: 300),
            CanvasPreset(id: "a4_portrait", nameEn: "A4 Portrait (300 DPI)", nameCs: "A4 na výšku (300 DPI)", width: 2480, height: 3508, dpi: 300),
            CanvasPreset(id: "a4_landscape", nameEn: "A4 Landscape (300 DPI)", nameCs: "A4 na šířku (300 DPI)", width: 3508, height: 2480, dpi: 300),
            CanvasPreset(id: "uhd_4k", nameEn: "4K Ultra HD", nameCs: "4K Ultra HD", width: 3840, height: 2160, dpi: 300),
        ]
    }
}

enum CanvasMemoryCalculator {
    static let minCanvasDim = 64
    static let maxCanvasDim = 8192

    static func bytesPerLayer(width: Int, height: Int) -> Int64 {
        Int64(width) * Int64(height) * 4
    }

    static func megabytesPerLayer(width: Int, height: Int) -> Float {
        Float(bytesPerLayer(width: width, height: height)) / (1024 * 1024)
    }

    static func estimateMaxLayers(width: Int, height: Int, gpuMemoryBudgetMb: Int = 512) -> Int {
        guard width > 0, height > 0 else { return 0 }
        let layerBytes = bytesPerLayer(width: width, height: height)
        guard layerBytes > 0 else { return 0 }
        let budgetBytes = Int64(gpuMemoryBudgetMb) * 1024 * 1024
        let estimated = Int(budgetBytes / layerBytes) - 2
        return min(max(estimated, 4), 128)
    }

    static func isValidDimensions(width: Int, height: Int, maxTextureSize: Int = maxCanvasDim) -> Bool {
        (minCanvasDim...maxTextureSize).contains(width) && (minCanvasDim...maxTextureSize).contains(height)
    }
}
