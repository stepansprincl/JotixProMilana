import AVFoundation
import Foundation
import Photos
import UIKit

/// Records throttled JPEG timelapse frames per project and exports H.264 `.mp4` videos via `AVAssetWriter`.
final class TimelapseRecorder {
    private static let minFrameIntervalSec: TimeInterval = 0.35
    private static let maxFrames = 1200
    private static let maxEdge = 1280
    private static let jpegQuality: CGFloat = 0.85

    private let rootDir: URL
    private let fm = FileManager.default
    private let queue = DispatchQueue(label: "com.jottix.milan.timelapse", qos: .utility)
    private var lastAppendByProject: [String: TimeInterval] = [:]

    init(baseDirectory: URL? = nil) {
        let docs = baseDirectory ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        self.rootDir = docs.appendingPathComponent("Timelapse", isDirectory: true)
        try? fm.createDirectory(at: rootDir, withIntermediateDirectories: true)
    }

    private func projectDir(for projectId: String) -> URL {
        let safe = projectId.replacingOccurrences(of: "[^a-zA-Z0-9_-]", with: "_", options: .regularExpression)
        return rootDir.appendingPathComponent(safe, isDirectory: true)
    }

    func appendFrame(projectId: String, compositeImage: UIImage) {
        let now = Date().timeIntervalSince1970
        queue.async { [weak self] in
            guard let self else { return }
            if let last = self.lastAppendByProject[projectId], now - last < Self.minFrameIntervalSec {
                return
            }

            let dir = self.projectDir(for: projectId)
            try? self.fm.createDirectory(at: dir, withIntermediateDirectories: true)
            let existing = self.sortedFrameURLs(in: dir)
            if existing.count >= Self.maxFrames { return }

            let nextIndex = (existing.last.flatMap { self.parseFrameNumber($0.lastPathComponent) } ?? 0) + 1
            let fileName = String(format: "frame_%06d.jpg", nextIndex)
            let dst = dir.appendingPathComponent(fileName)

            let size = Self.evenScaledSize(
                width: Int(compositeImage.size.width * compositeImage.scale),
                height: Int(compositeImage.size.height * compositeImage.scale)
            )
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            format.opaque = true
            let rendered = UIGraphicsImageRenderer(size: CGSize(width: size.0, height: size.1), format: format).image { ctx in
                UIColor.white.setFill()
                ctx.fill(CGRect(x: 0, y: 0, width: size.0, height: size.1))
                compositeImage.draw(in: CGRect(x: 0, y: 0, width: size.0, height: size.1))
            }

            if let data = rendered.jpegData(compressionQuality: Self.jpegQuality) {
                try? data.write(to: dst, options: .atomic)
                self.lastAppendByProject[projectId] = Date().timeIntervalSince1970
            }
        }
    }

    func getFrameCount(projectId: String) -> Int {
        let dir = projectDir(for: projectId)
        return sortedFrameURLs(in: dir).count
    }

    func clearTimelapse(projectId: String) {
        queue.sync {
            let dir = projectDir(for: projectId)
            try? fm.removeItem(at: dir)
            lastAppendByProject.removeValue(forKey: projectId)
        }
    }

    func exportMp4ToPhotos(
        projectId: String,
        title: String,
        fps: Int32 = 24,
        onProgress: @escaping (Float) -> Void,
        completion: @escaping (Bool) -> Void
    ) {
        let frames = sortedFrameURLs(in: projectDir(for: projectId))
        guard !frames.isEmpty,
              let firstImg = UIImage(contentsOfFile: frames[0].path) else {
            DispatchQueue.main.async { completion(false) }
            return
        }

        let (vidW, vidH) = Self.evenScaledSize(
            width: Int(firstImg.size.width * firstImg.scale),
            height: Int(firstImg.size.height * firstImg.scale)
        )
        let outURL = fm.temporaryDirectory.appendingPathComponent("\(UUID().uuidString)_timelapse.mp4")
        try? fm.removeItem(at: outURL)

        queue.async {
            do {
                let writer = try AVAssetWriter(outputURL: outURL, fileType: .mp4)
                let settings: [String: Any] = [
                    AVVideoCodecKey: AVVideoCodecType.h264,
                    AVVideoWidthKey: vidW,
                    AVVideoHeightKey: vidH,
                    AVVideoCompressionPropertiesKey: [
                        AVVideoAverageBitRateKey: 4_500_000,
                        AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel,
                    ],
                ]
                let input = AVAssetWriterInput(mediaType: .video, outputSettings: settings)
                input.expectsMediaDataInRealTime = false
                let adaptor = AVAssetWriterInputPixelBufferAdaptor(
                    assetWriterInput: input,
                    sourcePixelBufferAttributes: [
                        kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32ARGB,
                        kCVPixelBufferWidthKey as String: vidW,
                        kCVPixelBufferHeightKey as String: vidH,
                    ]
                )

                guard writer.canAdd(input) else {
                    DispatchQueue.main.async { completion(false) }
                    return
                }
                writer.add(input)
                writer.startWriting()
                writer.startSession(atSourceTime: .zero)

                for (index, frameURL) in frames.enumerated() {
                    while !input.isReadyForMoreMediaData {
                        Thread.sleep(forTimeInterval: 0.01)
                    }
                    if let img = UIImage(contentsOfFile: frameURL.path),
                       let pb = Self.makePixelBuffer(from: img, width: vidW, height: vidH) {
                        let time = CMTime(value: CMTimeValue(index), timescale: fps)
                        adaptor.append(pb, withPresentationTime: time)
                    }
                    let progress = Float(index + 1) / Float(frames.count)
                    DispatchQueue.main.async { onProgress(progress) }
                }

                input.markAsFinished()
                let sem = DispatchSemaphore(value: 0)
                writer.finishWriting { sem.signal() }
                sem.wait()

                guard writer.status == .completed else {
                    try? self.fm.removeItem(at: outURL)
                    DispatchQueue.main.async { completion(false) }
                    return
                }

                PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
                    guard status == .authorized || status == .limited else {
                        try? self.fm.removeItem(at: outURL)
                        DispatchQueue.main.async { completion(false) }
                        return
                    }
                    PHPhotoLibrary.shared().performChanges({
                        PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: outURL)
                    }) { success, _ in
                        try? self.fm.removeItem(at: outURL)
                        DispatchQueue.main.async { completion(success) }
                    }
                }
            } catch {
                try? self.fm.removeItem(at: outURL)
                DispatchQueue.main.async { completion(false) }
            }
        }
    }

    // MARK: - Helpers

    private func sortedFrameURLs(in dir: URL) -> [URL] {
        guard let files = try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil, options: .skipsHiddenFiles) else {
            return []
        }
        return files
            .filter { $0.pathExtension.lowercased() == "jpg" }
            .sorted { $0.lastPathComponent < $1.lastPathComponent }
    }

    private func parseFrameNumber(_ name: String) -> Int? {
        let digits = name.components(separatedBy: CharacterSet.decimalDigits.inverted).joined()
        return Int(digits)
    }

    private static func evenScaledSize(width: Int, height: Int) -> (Int, Int) {
        let w = max(width, 2)
        let h = max(height, 2)
        let scale = min(1.0, Double(maxEdge) / Double(max(w, h)))
        let sw = max((Int((Double(w) * scale).rounded()) / 2) * 2, 2)
        let sh = max((Int((Double(h) * scale).rounded()) / 2) * 2, 2)
        return (sw, sh)
    }

    private static func makePixelBuffer(from image: UIImage, width: Int, height: Int) -> CVPixelBuffer? {
        var pb: CVPixelBuffer?
        let attrs: [String: Any] = [
            kCVPixelBufferCGImageCompatibilityKey as String: true,
            kCVPixelBufferCGBitmapContextCompatibilityKey as String: true,
        ]
        let status = CVPixelBufferCreate(kCFAllocatorDefault, width, height, kCVPixelFormatType_32ARGB, attrs as CFDictionary, &pb)
        guard status == kCVReturnSuccess, let buffer = pb else { return nil }

        CVPixelBufferLockBaseAddress(buffer, [])
        defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
        guard let base = CVPixelBufferGetBaseAddress(buffer),
              let cg = image.cgImage else { return nil }

        let cs = CGColorSpaceCreateDeviceRGB()
        guard let ctx = CGContext(
            data: base,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: CVPixelBufferGetBytesPerRow(buffer),
            space: cs,
            bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue
        ) else { return nil }

        ctx.draw(cg, in: CGRect(x: 0, y: 0, width: width, height: height))
        return buffer
    }
}
