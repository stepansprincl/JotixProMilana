import Foundation
import Photos
import UIKit

struct LoadedProject {
    let metadata: ProjectMetadata
    let layerImages: [String: UIImage]
    let maskImages: [String: UIImage]
}

/// Manages native multi-layer `.jottix` project directories (`manifest.json`, `thumbnail.png`, `layers/<id>.png`, `masks/<id>.png`),
/// thumbnail caching, and PNG/JPEG export to Apple Photos or Share Sheet.
final class ProjectRepository {
    private static let manifestFile = "manifest.json"
    private static let thumbnailFile = "thumbnail.png"
    private static let layersDirName = "layers"
    private static let masksDirName = "masks"

    private let rootDir: URL
    private let projectsDir: URL
    private let fm = FileManager.default
    private let encoder: JSONEncoder
    private let decoder = JSONDecoder()

    init(baseDirectory: URL? = nil) {
        let docs = baseDirectory ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        self.rootDir = docs
        self.projectsDir = docs.appendingPathComponent("Projects", isDirectory: true)
        try? fm.createDirectory(at: projectsDir, withIntermediateDirectories: true)
        let enc = JSONEncoder()
        enc.outputFormatting = [.prettyPrinted, .sortedKeys]
        self.encoder = enc
    }

    private func projectDir(for projectId: String) -> URL {
        projectsDir.appendingPathComponent("\(projectId).jottix", isDirectory: true)
    }

    func listProjects() -> [ProjectSummary] {
        guard let items = try? fm.contentsOfDirectory(at: projectsDir, includingPropertiesForKeys: nil, options: .skipsHiddenFiles) else {
            return []
        }

        var summaries: [ProjectSummary] = []
        for url in items where url.pathExtension == "jottix" {
            let manifestURL = url.appendingPathComponent(Self.manifestFile)
            guard let data = try? Data(contentsOf: manifestURL),
                  let meta = try? decoder.decode(ProjectMetadata.self, from: data) else {
                continue
            }
            let thumbURL = url.appendingPathComponent(Self.thumbnailFile)
            let thumbPath = fm.fileExists(atPath: thumbURL.path) ? thumbURL.path : nil
            let size = directorySizeBytes(url)
            summaries.append(ProjectSummary(metadata: meta, thumbnailPath: thumbPath, archiveSizeBytes: size))
        }

        return summaries.sorted { $0.metadata.updatedAtEpochMs > $1.metadata.updatedAtEpochMs }
    }

    func createProject(
        title: String,
        width: Int,
        height: Int,
        dpi: Int,
        backgroundColorArgb: Int32,
        backgroundVisible: Bool,
        defaultLayerName: String
    ) -> ProjectMetadata {
        let firstLayer = LayerModel(name: defaultLayerName)
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let meta = ProjectMetadata(
            id: UUID().uuidString,
            title: trimmed.isEmpty ? L10n.str("untitled_artwork") : trimmed,
            width: width,
            height: height,
            dpi: dpi,
            backgroundColorArgb: backgroundColorArgb,
            backgroundVisible: backgroundVisible,
            createdAtEpochMs: now,
            updatedAtEpochMs: now,
            layers: [firstLayer],
            activeLayerId: firstLayer.id
        )

        let thumb = createThumbnailFromColor(width: width, height: height, colorArgb: backgroundColorArgb, visible: backgroundVisible)
        writeProjectBundle(metadata: meta, thumbnail: thumb, layerImages: [:], maskImages: [:])
        return meta
    }

    func loadProject(projectId: String) -> LoadedProject? {
        let bundle = projectDir(for: projectId)
        let manifestURL = bundle.appendingPathComponent(Self.manifestFile)
        guard let data = try? Data(contentsOf: manifestURL),
              let meta = try? decoder.decode(ProjectMetadata.self, from: data) else {
            return nil
        }

        var layerImgs: [String: UIImage] = [:]
        var maskImgs: [String: UIImage] = [:]
        let layersDir = bundle.appendingPathComponent(Self.layersDirName, isDirectory: true)
        let masksDir = bundle.appendingPathComponent(Self.masksDirName, isDirectory: true)

        for layer in meta.layers {
            let lFile = layersDir.appendingPathComponent("\(layer.id).png")
            if let img = UIImage(contentsOfFile: lFile.path) {
                layerImgs[layer.id] = img
            }
            let mFile = masksDir.appendingPathComponent("\(layer.id).png")
            if let mImg = UIImage(contentsOfFile: mFile.path) {
                maskImgs[layer.id] = mImg
            }
        }
        return LoadedProject(metadata: meta, layerImages: layerImgs, maskImages: maskImgs)
    }

    func saveProject(
        metadata: ProjectMetadata,
        compositeImage: UIImage?,
        layerImages: [String: UIImage],
        maskImages: [String: UIImage] = [:]
    ) -> ProjectMetadata {
        var updated = metadata
        updated.updatedAtEpochMs = Int64(Date().timeIntervalSince1970 * 1000)

        let thumb: UIImage?
        if let comp = compositeImage {
            thumb = scaleToMaxEdge(comp, maxEdge: 512)
        } else {
            thumb = createThumbnailFromColor(
                width: metadata.width,
                height: metadata.height,
                colorArgb: metadata.backgroundColorArgb,
                visible: metadata.backgroundVisible
            )
        }
        writeProjectBundle(metadata: updated, thumbnail: thumb, layerImages: layerImages, maskImages: maskImages)
        return updated
    }

    func renameProject(projectId: String, newTitle: String) {
        let bundle = projectDir(for: projectId)
        let manifestURL = bundle.appendingPathComponent(Self.manifestFile)
        guard let data = try? Data(contentsOf: manifestURL),
              var meta = try? decoder.decode(ProjectMetadata.self, from: data) else {
            return
        }
        let trimmed = newTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        meta.title = trimmed
        meta.updatedAtEpochMs = Int64(Date().timeIntervalSince1970 * 1000)
        if let encoded = try? encoder.encode(meta) {
            try? encoded.write(to: manifestURL, options: .atomic)
        }
    }

    func duplicateProject(projectId: String, copySuffix: String) -> ProjectMetadata? {
        guard let loaded = loadProject(projectId: projectId) else { return nil }
        let oldMeta = loaded.metadata
        let newId = UUID().uuidString
        let now = Int64(Date().timeIntervalSince1970 * 1000)

        var newIdByOldId: [String: String] = [:]
        for l in oldMeta.layers {
            newIdByOldId[l.id] = UUID().uuidString
        }

        let newLayers = oldMeta.layers.map { l -> LayerModel in
            var copy = l
            copy.id = newIdByOldId[l.id] ?? UUID().uuidString
            if let pg = l.parentGroupId {
                copy.parentGroupId = newIdByOldId[pg]
            }
            return copy
        }

        let newActive = newIdByOldId[oldMeta.activeLayerId] ?? newLayers.first?.id ?? UUID().uuidString
        var newMeta = oldMeta
        newMeta.id = newId
        newMeta.title = "\(oldMeta.title) (\(copySuffix))"
        newMeta.createdAtEpochMs = now
        newMeta.updatedAtEpochMs = now
        newMeta.layers = newLayers
        newMeta.activeLayerId = newActive

        var newLayerImages: [String: UIImage] = [:]
        for (oldLId, img) in loaded.layerImages {
            if let mapped = newIdByOldId[oldLId] {
                newLayerImages[mapped] = img
            }
        }
        var newMaskImages: [String: UIImage] = [:]
        for (oldLId, img) in loaded.maskImages {
            if let mapped = newIdByOldId[oldLId] {
                newMaskImages[mapped] = img
            }
        }

        let oldThumb = UIImage(contentsOfFile: projectDir(for: projectId).appendingPathComponent(Self.thumbnailFile).path)
        writeProjectBundle(metadata: newMeta, thumbnail: oldThumb, layerImages: newLayerImages, maskImages: newMaskImages)
        return newMeta
    }

    func deleteProject(projectId: String) {
        let bundle = projectDir(for: projectId)
        try? fm.removeItem(at: bundle)
    }

    // MARK: - Image Export

    func exportImageToTemporaryFile(
        image: UIImage,
        title: String,
        format: ExportFormat,
        quality: Float
    ) -> URL? {
        let safeTitle = sanitizeFileName(title)
        let url = fm.temporaryDirectory.appendingPathComponent("\(safeTitle).\(format.fileExtension)")
        let data: Data?
        switch format {
        case .png:
            data = image.pngData()
        case .jpeg:
            data = image.jpegData(compressionQuality: CGFloat(min(max(quality, 0.1), 1.0)))
        }
        guard let data else { return nil }
        do {
            try data.write(to: url, options: .atomic)
            return url
        } catch {
            return nil
        }
    }

    func saveImageToPhotos(
        image: UIImage,
        format: ExportFormat,
        quality: Float,
        completion: @escaping (Bool) -> Void
    ) {
        let data: Data? = (format == .png)
            ? image.pngData()
            : image.jpegData(compressionQuality: CGFloat(min(max(quality, 0.1), 1.0)))
        guard let data else {
            completion(false)
            return
        }

        PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
            guard status == .authorized || status == .limited else {
                DispatchQueue.main.async { completion(false) }
                return
            }
            PHPhotoLibrary.shared().performChanges({
                let req = PHAssetCreationRequest.forAsset()
                req.addResource(with: .photo, data: data, options: nil)
            }) { success, _ in
                DispatchQueue.main.async { completion(success) }
            }
        }
    }

    // MARK: - Helpers

    private func writeProjectBundle(
        metadata: ProjectMetadata,
        thumbnail: UIImage?,
        layerImages: [String: UIImage],
        maskImages: [String: UIImage]
    ) {
        let target = projectDir(for: metadata.id)
        let tmp = projectsDir.appendingPathComponent("\(metadata.id).jottix.tmp", isDirectory: true)
        try? fm.removeItem(at: tmp)

        let layersDir = tmp.appendingPathComponent(Self.layersDirName, isDirectory: true)
        let masksDir = tmp.appendingPathComponent(Self.masksDirName, isDirectory: true)
        try? fm.createDirectory(at: layersDir, withIntermediateDirectories: true)
        try? fm.createDirectory(at: masksDir, withIntermediateDirectories: true)

        if let manifestData = try? encoder.encode(metadata) {
            try? manifestData.write(to: tmp.appendingPathComponent(Self.manifestFile))
        }
        if let thumb = thumbnail, let png = thumb.pngData() {
            try? png.write(to: tmp.appendingPathComponent(Self.thumbnailFile))
        }
        for (layerId, img) in layerImages {
            if let png = img.pngData() {
                try? png.write(to: layersDir.appendingPathComponent("\(layerId).png"))
            }
        }
        for (layerId, mImg) in maskImages {
            if let png = mImg.pngData() {
                try? png.write(to: masksDir.appendingPathComponent("\(layerId).png"))
            }
        }

        if fm.fileExists(atPath: target.path) {
            try? fm.removeItem(at: target)
        }
        try? fm.moveItem(at: tmp, to: target)
    }

    private func createThumbnailFromColor(width: Int, height: Int, colorArgb: Int32, visible: Bool) -> UIImage {
        let maxEdge: CGFloat = 256
        let scale = min(1.0, maxEdge / CGFloat(max(max(width, height), 1)))
        let tw = max(Int((CGFloat(width) * scale).rounded()), 1)
        let th = max(Int((CGFloat(height) * scale).rounded()), 1)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = false
        return UIGraphicsImageRenderer(size: CGSize(width: tw, height: th), format: format).image { ctx in
            if visible {
                let u = UInt32(bitPattern: colorArgb)
                let color = UIColor(
                    red: CGFloat((u >> 16) & 0xFF) / 255,
                    green: CGFloat((u >> 8) & 0xFF) / 255,
                    blue: CGFloat(u & 0xFF) / 255,
                    alpha: CGFloat((u >> 24) & 0xFF) / 255
                )
                color.setFill()
                ctx.fill(CGRect(x: 0, y: 0, width: tw, height: th))
            }
        }
    }

    private func scaleToMaxEdge(_ image: UIImage, maxEdge: CGFloat) -> UIImage {
        let w = image.size.width * image.scale
        let h = image.size.height * image.scale
        let scale = min(1.0, maxEdge / max(max(w, h), 1))
        if scale >= 1.0 { return image }
        let nw = max(Int((w * scale).rounded()), 1)
        let nh = max(Int((h * scale).rounded()), 1)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = false
        return UIGraphicsImageRenderer(size: CGSize(width: nw, height: nh), format: format).image { _ in
            image.draw(in: CGRect(x: 0, y: 0, width: nw, height: nh))
        }
    }

    private func directorySizeBytes(_ url: URL) -> Int64 {
        guard let enumerator = fm.enumerator(at: url, includingPropertiesForKeys: [.fileSizeKey]) else { return 0 }
        var total: Int64 = 0
        for case let fileURL as URL in enumerator {
            if let size = (try? fileURL.resourceValues(forKeys: [.fileSizeKey]))?.fileSize {
                total += Int64(size)
            }
        }
        return total
    }

    private func sanitizeFileName(_ name: String) -> String {
        let invalid = CharacterSet(charactersIn: "/\\:*?\"<>|")
        let cleaned = name.components(separatedBy: invalid).joined(separator: "_").trimmingCharacters(in: .whitespacesAndNewlines)
        return cleaned.isEmpty ? "JottixArtwork" : cleaned
    }
}
