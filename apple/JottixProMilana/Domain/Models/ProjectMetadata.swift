import Foundation

struct ProjectMetadata: Codable, Equatable, Identifiable {
    var id: String = UUID().uuidString
    var title: String
    var width: Int
    var height: Int
    var dpi: Int = 300
    var backgroundColorArgb: Int32 = Int32(bitPattern: 0xFFFFFFFF)
    var backgroundVisible: Bool = true
    var createdAtEpochMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    var updatedAtEpochMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    var layers: [LayerModel]
    var activeLayerId: String
    var schemaVersion: Int = 1
}

struct ProjectSummary: Identifiable, Equatable {
    var id: String { metadata.id }
    var metadata: ProjectMetadata
    var thumbnailPath: String?
    var archiveSizeBytes: Int64
}
