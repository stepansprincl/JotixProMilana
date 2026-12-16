import Foundation

final class BrushRepository {
    private let fileURL: URL

    init(directory: URL? = nil) {
        let docs = directory ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        self.fileURL = docs.appendingPathComponent("brushes.json")
    }

    func load() -> [BrushConfig] {
        guard let data = try? Data(contentsOf: fileURL),
              let saved = try? JSONDecoder().decode([BrushConfig].self, from: data),
              !saved.isEmpty else {
            return DefaultBrushes.all
        }

        let byId = Dictionary(uniqueKeysWithValues: saved.map { ($0.id, $0.clamped()) })
        var merged = DefaultBrushes.all.map { def in
            byId[def.id] ?? def
        }
        for b in saved where b.isCustom {
            if !merged.contains(where: { $0.id == b.id }) {
                merged.append(b.clamped())
            }
        }
        return merged
    }

    func save(_ brushes: [BrushConfig]) {
        let clamped = brushes.map { $0.clamped() }
        if let data = try? JSONEncoder().encode(clamped) {
            try? data.write(to: fileURL, options: .atomic)
        }
    }
}
