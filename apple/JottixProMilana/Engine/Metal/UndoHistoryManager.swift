import Foundation
import Compression

/// Memory-bounded Undo/Redo stack storing zlib-compressed dirty pixel region patches.
final class UndoHistoryManager {
    struct PixelPatchEntry {
        let layerId: String
        let x: Int
        let y: Int
        let width: Int
        let height: Int
        let beforeCompressed: Data
        let afterCompressed: Data
        let rawByteCount: Int

        var compressedMemoryBytes: Int64 {
            Int64(beforeCompressed.count + afterCompressed.count)
        }
    }

    private let maxSteps: Int
    private let maxMemoryBytes: Int64
    private var undoStack: [PixelPatchEntry] = []
    private var redoStack: [PixelPatchEntry] = []
    private var totalMemoryBytes: Int64 = 0

    init(maxSteps: Int = 50, maxMemoryBytes: Int64 = 96 * 1024 * 1024) {
        self.maxSteps = maxSteps
        self.maxMemoryBytes = maxMemoryBytes
    }

    var canUndo: Bool { !undoStack.isEmpty }
    var canRedo: Bool { !redoStack.isEmpty }
    var undoCount: Int { undoStack.count }
    var redoCount: Int { redoStack.count }

    func pushPixelPatch(
        layerId: String,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        beforeRaw: [UInt8],
        afterRaw: [UInt8]
    ) {
        let entry = PixelPatchEntry(
            layerId: layerId,
            x: x,
            y: y,
            width: width,
            height: height,
            beforeCompressed: Self.compress(beforeRaw),
            afterCompressed: Self.compress(afterRaw),
            rawByteCount: beforeRaw.count
        )

        while let dropped = redoStack.popLast() {
            totalMemoryBytes -= dropped.compressedMemoryBytes
        }

        undoStack.append(entry)
        totalMemoryBytes += entry.compressedMemoryBytes
        trimToBudget()
    }

    func popUndo() -> PixelPatchEntry? {
        guard let entry = undoStack.popLast() else { return nil }
        redoStack.append(entry)
        return entry
    }

    func popRedo() -> PixelPatchEntry? {
        guard let entry = redoStack.popLast() else { return nil }
        undoStack.append(entry)
        return entry
    }

    func removeEntries(forLayerId layerId: String) {
        undoStack.removeAll { $0.layerId == layerId }
        redoStack.removeAll { $0.layerId == layerId }
        totalMemoryBytes = undoStack.reduce(0) { $0 + $1.compressedMemoryBytes }
            + redoStack.reduce(0) { $0 + $1.compressedMemoryBytes }
    }

    func clear() {
        undoStack.removeAll()
        redoStack.removeAll()
        totalMemoryBytes = 0
    }

    private func trimToBudget() {
        while undoStack.count > maxSteps || (totalMemoryBytes > maxMemoryBytes && undoStack.count > 1) {
            let removed = undoStack.removeFirst()
            totalMemoryBytes -= removed.compressedMemoryBytes
        }
    }

    static func compress(_ raw: [UInt8]) -> Data {
        guard !raw.isEmpty else { return Data() }
        let dstCapacity = max(raw.count + 64, 128)
        var dstBuffer = [UInt8](repeating: 0, count: dstCapacity)
        let compressedSize = raw.withUnsafeBytes { srcPtr -> Int in
            guard let srcBase = srcPtr.bindMemory(to: UInt8.self).baseAddress else { return 0 }
            return compression_encode_buffer(
                &dstBuffer, dstCapacity,
                srcBase, raw.count,
                nil,
                COMPRESSION_ZLIB
            )
        }
        if compressedSize > 0 {
            return Data(dstBuffer.prefix(compressedSize))
        }
        return Data(raw)
    }

    static func decompress(_ compressed: Data, expectedSize: Int) -> [UInt8] {
        guard expectedSize > 0, !compressed.isEmpty else {
            return [UInt8](repeating: 0, count: max(expectedSize, 0))
        }
        if compressed.count == expectedSize {
            // Fallback check: try zlib decode, and if it fails return raw
            var out = [UInt8](repeating: 0, count: expectedSize)
            let decodedSize = compressed.withUnsafeBytes { srcPtr -> Int in
                guard let srcBase = srcPtr.bindMemory(to: UInt8.self).baseAddress else { return 0 }
                return compression_decode_buffer(
                    &out, expectedSize,
                    srcBase, compressed.count,
                    nil,
                    COMPRESSION_ZLIB
                )
            }
            return decodedSize == expectedSize ? out : [UInt8](compressed)
        }
        var out = [UInt8](repeating: 0, count: expectedSize)
        let decodedSize = compressed.withUnsafeBytes { srcPtr -> Int in
            guard let srcBase = srcPtr.bindMemory(to: UInt8.self).baseAddress else { return 0 }
            return compression_decode_buffer(
                &out, expectedSize,
                srcBase, compressed.count,
                nil,
                COMPRESSION_ZLIB
            )
        }
        if decodedSize == 0 && compressed.count <= expectedSize {
            return [UInt8](compressed) + [UInt8](repeating: 0, count: expectedSize - compressed.count)
        }
        return out
    }
}
