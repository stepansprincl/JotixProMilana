import Foundation
import UIKit
import CoreGraphics

struct PsdLayerData {
    let name: String
    let opacity: Float
    let blendMode: JottixBlendMode
    let isVisible: Bool
    let left: Int
    let top: Int
    let image: UIImage
}

struct PsdDocument {
    let width: Int
    let height: Int
    let dpi: Int
    let layers: [PsdLayerData]
    let compositeImage: UIImage?
}

struct PsdRawLayer: Equatable {
    let name: String
    let opacity: Float
    let blendMode: JottixBlendMode
    let isVisible: Bool
    let left: Int
    let top: Int
    let width: Int
    let height: Int
    /// Premultiplied RGBA8 top-down bytes (`width * height * 4`).
    let premulRgbaBytes: [UInt8]
}

struct PsdRawDocument: Equatable {
    let width: Int
    let height: Int
    let dpi: Int
    let layers: [PsdRawLayer]
    let compositePremulRgba: [UInt8]?
}

enum PsdCodecError: Error {
    case invalidSignature(String)
    case unsupportedVersion(Int)
    case unsupportedChannels(Int)
    case invalidDimensions(Int, Int)
    case unsupportedBitDepth(Int)
    case unsupportedColorMode(Int)
    case truncatedData
}

/// Pure-Swift binary Adobe Photoshop `.psd` (v1, 8-bit RGB/RGBA, big-endian) reader & writer.
enum PsdCodec {
    private static let psdSignature = "8BPS"
    private static let resourceSignature = "8BIM"
    private static let resourceSignature64 = "8B64"
    private static let resourceIdResolution: UInt16 = 0x03ED
    private static let psdVersion1: UInt16 = 1
    private static let psdDepth8: UInt16 = 8
    private static let psdColorModeRgb: UInt16 = 3
    private static let compressionRaw: UInt16 = 0
    private static let compressionRle: UInt16 = 1
    private static let channelAlpha: Int16 = -1
    private static let channelRed: Int16 = 0
    private static let channelGreen: Int16 = 1
    private static let channelBlue: Int16 = 2

    // MARK: - Premultiplied <-> Straight RGBA helpers

    static func unpremultiplyPixel(pr: UInt8, pg: UInt8, pb: UInt8, a: UInt8) -> (UInt8, UInt8, UInt8, UInt8) {
        if a == 0 { return (0, 0, 0, 0) }
        if a == 255 { return (pr, pg, pb, 255) }
        let ai = Int(a)
        let halfA = ai >> 1
        let r = UInt8(min(max((Int(pr) * 255 + halfA) / ai, 0), 255))
        let g = UInt8(min(max((Int(pg) * 255 + halfA) / ai, 0), 255))
        let b = UInt8(min(max((Int(pb) * 255 + halfA) / ai, 0), 255))
        return (r, g, b, a)
    }

    static func premultiplyPixel(r: UInt8, g: UInt8, b: UInt8, a: UInt8) -> (UInt8, UInt8, UInt8, UInt8) {
        if a == 0 { return (0, 0, 0, 0) }
        if a == 255 { return (r, g, b, 255) }
        let ai = Int(a)
        let pr = UInt8((Int(r) * ai + 127) / 255)
        let pg = UInt8((Int(g) * ai + 127) / 255)
        let pb = UInt8((Int(b) * ai + 127) / 255)
        return (pr, pg, pb, a)
    }

    // MARK: - PackBits RLE

    static func encodePackBits(_ input: [UInt8], offset: Int = 0, length: Int? = nil) -> [UInt8] {
        let len = length ?? (input.count - offset)
        guard len > 0 else { return [] }
        let end = min(input.count, offset + len)
        var out: [UInt8] = []
        out.reserveCapacity(len + (len / 128) + 2)
        var i = offset
        while i < end {
            var runLen = 1
            let current = input[i]
            while i + runLen < end && runLen < 128 && input[i + runLen] == current {
                runLen += 1
            }
            if runLen >= 3 {
                out.append(UInt8(bitPattern: Int8(1 - runLen)))
                out.append(current)
                i += runLen
            } else {
                let litStart = i
                var litLen = 0
                while i < end && litLen < 128 {
                    if i + 2 < end && input[i] == input[i + 1] && input[i] == input[i + 2] {
                        break
                    }
                    i += 1
                    litLen += 1
                }
                if litLen > 0 {
                    out.append(UInt8(litLen - 1))
                    out.append(contentsOf: input[litStart..<(litStart + litLen)])
                }
            }
        }
        return out
    }

    static func decodePackBits(_ input: [UInt8], offset: Int = 0, length: Int? = nil, expectedSize: Int) -> [UInt8] {
        var out = [UInt8](repeating: 0, count: max(expectedSize, 0))
        let len = length ?? (input.count - offset)
        guard expectedSize > 0, len > 0 else { return out }
        let end = min(input.count, offset + len)
        var src = offset
        var dst = 0
        while src < end && dst < expectedSize {
            let header = Int(Int8(bitPattern: input[src]))
            src += 1
            if header >= 0 && header <= 127 {
                let count = header + 1
                let avail = min(count, min(end - src, expectedSize - dst))
                for k in 0..<avail {
                    out[dst + k] = input[src + k]
                }
                src += count
                dst += avail
            } else if header >= -127 && header <= -1 {
                let count = 1 - header
                if src >= end { break }
                let value = input[src]
                src += 1
                let toWrite = min(count, expectedSize - dst)
                for _ in 0..<toWrite {
                    out[dst] = value
                    dst += 1
                }
            }
        }
        return out
    }

    // MARK: - High-Level UIImage API

    static func writePsd(
        metadata: ProjectMetadata,
        layerImages: [String: UIImage],
        compositeImage: UIImage
    ) -> Data {
        let docW = max(metadata.width, 1)
        let docH = max(metadata.height, 1)
        let rawLayers = metadata.layers.filter { $0.type != .group }.map { layer -> PsdRawLayer in
            let rgba: [UInt8]
            if let img = layerImages[layer.id], let cg = img.cgImage {
                rgba = extractPremulRgba(from: cg, width: docW, height: docH)
            } else {
                rgba = [UInt8](repeating: 0, count: docW * docH * 4)
            }
            return PsdRawLayer(
                name: layer.name,
                opacity: min(max(layer.opacity, 0), 1),
                blendMode: layer.blendMode,
                isVisible: layer.isVisible,
                left: 0,
                top: 0,
                width: docW,
                height: docH,
                premulRgbaBytes: rgba
            )
        }
        let compRgba = compositeImage.cgImage.map { extractPremulRgba(from: $0, width: docW, height: docH) }
            ?? [UInt8](repeating: 0, count: docW * docH * 4)

        let rawDoc = PsdRawDocument(
            width: docW,
            height: docH,
            dpi: min(max(metadata.dpi, 1), 2400),
            layers: rawLayers,
            compositePremulRgba: compRgba
        )
        return writePsdRaw(rawDoc)
    }

    static func readPsd(data: Data) throws -> PsdDocument {
        let raw = try readPsdRaw(data: data)
        let layers = raw.layers.compactMap { layer -> PsdLayerData? in
            guard let img = createImage(fromPremulRgba: layer.premulRgbaBytes, width: raw.width, height: raw.height) else {
                return nil
            }
            return PsdLayerData(
                name: layer.name,
                opacity: layer.opacity,
                blendMode: layer.blendMode,
                isVisible: layer.isVisible,
                left: layer.left,
                top: layer.top,
                image: img
            )
        }
        let compImg = raw.compositePremulRgba.flatMap { createImage(fromPremulRgba: $0, width: raw.width, height: raw.height) }
        return PsdDocument(width: raw.width, height: raw.height, dpi: raw.dpi, layers: layers, compositeImage: compImg)
    }

    // MARK: - Pure-Swift Raw API

    static func writePsdRaw(_ document: PsdRawDocument) -> Data {
        let width = max(document.width, 1)
        let height = max(document.height, 1)
        let dpi = min(max(document.dpi, 1), 2400)
        var writer = BigEndianWriter()

        // 1. Header
        writer.writeAscii(psdSignature)
        writer.writeUInt16(psdVersion1)
        writer.writeZeros(6)
        writer.writeUInt16(4)
        writer.writeInt32(Int32(height))
        writer.writeInt32(Int32(width))
        writer.writeUInt16(psdDepth8)
        writer.writeUInt16(psdColorModeRgb)

        // 2. Color Mode Data
        writer.writeInt32(0)

        // 3. Image Resources (0x03ED ResolutionInfo)
        let resData = buildResolutionResourceBlock(dpi: dpi)
        writer.writeInt32(Int32(resData.count))
        writer.writeData(resData)

        // 4. Layer & Mask Info
        if document.layers.isEmpty {
            writer.writeInt32(0)
        } else {
            let section = buildLayerAndMaskSection(layers: document.layers)
            writer.writeInt32(Int32(section.count))
            writer.writeData(section)
        }

        // 5. Merged Image Data
        let comp = document.compositePremulRgba ?? [UInt8](repeating: 0, count: width * height * 4)
        writeMergedImageDataRle(into: &writer, width: width, height: height, compositeRgba: comp)

        return writer.data
    }

    static func readPsdRaw(data: Data) throws -> PsdRawDocument {
        var reader = BigEndianReader(data: data)
        let sig = try reader.readAscii(4)
        guard sig == psdSignature else { throw PsdCodecError.invalidSignature(sig) }
        let version = try reader.readUInt16()
        guard version == psdVersion1 else { throw PsdCodecError.unsupportedVersion(Int(version)) }
        try reader.skip(6)
        let numChannels = Int(try reader.readUInt16())
        guard numChannels >= 3 else { throw PsdCodecError.unsupportedChannels(numChannels) }
        let height = Int(try reader.readInt32())
        let width = Int(try reader.readInt32())
        guard (1...30000).contains(width), (1...30000).contains(height) else {
            throw PsdCodecError.invalidDimensions(width, height)
        }
        let depth = try reader.readUInt16()
        guard depth == psdDepth8 else { throw PsdCodecError.unsupportedBitDepth(Int(depth)) }
        let colorMode = try reader.readUInt16()
        guard colorMode == psdColorModeRgb else { throw PsdCodecError.unsupportedColorMode(Int(colorMode)) }

        let colorModeLen = Int(try reader.readUInt32())
        try reader.skip(colorModeLen)

        let imageResourcesLen = Int(try reader.readUInt32())
        let dpi = try parseImageResourcesForDpi(reader: &reader, length: imageResourcesLen)

        let layerAndMaskLen = Int(try reader.readUInt32())
        let parsedLayers: [PsdRawLayer]
        if layerAndMaskLen > 0 {
            let sectionData = try reader.readBytes(layerAndMaskLen)
            parsedLayers = try parseLayerAndMaskSection(sectionBytes: [UInt8](sectionData), docWidth: width, docHeight: height)
        } else {
            parsedLayers = []
        }

        let compositeRgba = readMergedImageData(reader: &reader, width: width, height: height, numChannels: numChannels)

        let finalLayers: [PsdRawLayer]
        if parsedLayers.isEmpty, let comp = compositeRgba {
            finalLayers = [
                PsdRawLayer(
                    name: "Background",
                    opacity: 1,
                    blendMode: .normal,
                    isVisible: true,
                    left: 0,
                    top: 0,
                    width: width,
                    height: height,
                    premulRgbaBytes: comp
                )
            ]
        } else {
            finalLayers = parsedLayers
        }

        return PsdRawDocument(
            width: width,
            height: height,
            dpi: dpi,
            layers: finalLayers,
            compositePremulRgba: compositeRgba
        )
    }

    // MARK: - Writer Internals

    private static func buildResolutionResourceBlock(dpi: Int) -> Data {
        var w = BigEndianWriter()
        w.writeAscii(resourceSignature)
        w.writeUInt16(resourceIdResolution)
        w.writeUInt8(0)
        w.writeUInt8(0)
        w.writeInt32(16)
        let fixedDpi = Int32(dpi << 16)
        w.writeInt32(fixedDpi)
        w.writeUInt16(1)
        w.writeUInt16(1)
        w.writeInt32(fixedDpi)
        w.writeUInt16(1)
        w.writeUInt16(1)
        return w.data
    }

    private struct EncodedChannel {
        let id: Int16
        let data: Data
    }

    private static func buildLayerAndMaskSection(layers: [PsdRawLayer]) -> Data {
        let encodedChannelsPerLayer = layers.map { encodeLayerChannelsRle($0) }
        var layerInfo = BigEndianWriter()
        layerInfo.writeInt16(Int16(layers.count))

        for (i, layer) in layers.enumerated() {
            let channels = encodedChannelsPerLayer[i]
            let top = Int32(layer.top)
            let left = Int32(layer.left)
            let bottom = Int32(layer.top + layer.height)
            let right = Int32(layer.left + layer.width)

            layerInfo.writeInt32(top)
            layerInfo.writeInt32(left)
            layerInfo.writeInt32(bottom)
            layerInfo.writeInt32(right)
            layerInfo.writeUInt16(UInt16(channels.count))
            for ch in channels {
                layerInfo.writeInt16(ch.id)
                layerInfo.writeInt32(Int32(ch.data.count))
            }

            layerInfo.writeAscii(resourceSignature)
            let paddedKey = layer.blendMode.psdKey.padding(toLength: 4, withPad: " ", startingAt: 0)
            layerInfo.writeAscii(String(paddedKey.prefix(4)))

            let opacityByte = UInt8(min(max(Int((min(max(layer.opacity, 0), 1) * 255).rounded()), 0), 255))
            layerInfo.writeUInt8(opacityByte)
            layerInfo.writeUInt8(0)
            layerInfo.writeUInt8(layer.isVisible ? 0x00 : 0x02)
            layerInfo.writeUInt8(0)

            let extra = buildLayerExtraData(name: layer.name)
            layerInfo.writeInt32(Int32(extra.count))
            layerInfo.writeData(extra)
        }

        for channels in encodedChannelsPerLayer {
            for ch in channels {
                layerInfo.writeData(ch.data)
            }
        }

        if layerInfo.data.count % 2 != 0 {
            layerInfo.writeUInt8(0)
        }

        var section = BigEndianWriter()
        section.writeInt32(Int32(layerInfo.data.count))
        section.writeData(layerInfo.data)
        section.writeInt32(0)
        return section.data
    }

    private static func buildLayerExtraData(name: String) -> Data {
        var w = BigEndianWriter()
        w.writeInt32(0)
        w.writeInt32(0)

        let asciiBytes: [UInt8] = Array(name.unicodeScalars.prefix(255).map { scalar in
            (scalar.value >= 0x20 && scalar.value <= 0x7E) ? UInt8(scalar.value) : UInt8(ascii: "?")
        })
        w.writeUInt8(UInt8(asciiBytes.count))
        w.writeBytes(asciiBytes)
        let pascalTotal = 1 + asciiBytes.count
        let pad = (4 - (pascalTotal % 4)) % 4
        if pad > 0 { w.writeZeros(pad) }

        let utf16 = Array(name.utf16)
        let luniLen = 4 + utf16.count * 2
        w.writeAscii(resourceSignature)
        w.writeAscii("luni")
        w.writeInt32(Int32(luniLen))
        w.writeInt32(Int32(utf16.count))
        for codeUnit in utf16 {
            w.writeUInt16(codeUnit)
        }
        return w.data
    }

    private static func encodeLayerChannelsRle(_ layer: PsdRawLayer) -> [EncodedChannel] {
        let w = max(layer.width, 0)
        let h = max(layer.height, 0)
        let pixelCount = w * h
        var alphaPlane = [UInt8](repeating: 0, count: pixelCount)
        var redPlane = [UInt8](repeating: 0, count: pixelCount)
        var greenPlane = [UInt8](repeating: 0, count: pixelCount)
        var bluePlane = [UInt8](repeating: 0, count: pixelCount)

        let limit = min(pixelCount, layer.premulRgbaBytes.count / 4)
        for i in 0..<limit {
            let off = i * 4
            let (r, g, b, a) = unpremultiplyPixel(
                pr: layer.premulRgbaBytes[off],
                pg: layer.premulRgbaBytes[off + 1],
                pb: layer.premulRgbaBytes[off + 2],
                a: layer.premulRgbaBytes[off + 3]
            )
            alphaPlane[i] = a
            redPlane[i] = r
            greenPlane[i] = g
            bluePlane[i] = b
        }

        return [
            EncodedChannel(id: channelAlpha, data: encodeSingleChannelRle(alphaPlane, width: w, height: h)),
            EncodedChannel(id: channelRed, data: encodeSingleChannelRle(redPlane, width: w, height: h)),
            EncodedChannel(id: channelGreen, data: encodeSingleChannelRle(greenPlane, width: w, height: h)),
            EncodedChannel(id: channelBlue, data: encodeSingleChannelRle(bluePlane, width: w, height: h)),
        ]
    }

    private static func encodeSingleChannelRle(_ plane: [UInt8], width: Int, height: Int) -> Data {
        var w = BigEndianWriter()
        w.writeUInt16(compressionRle)
        if width > 0 && height > 0 {
            let rows = (0..<height).map { row in
                encodePackBits(plane, offset: row * width, length: width)
            }
            for rowBytes in rows {
                w.writeUInt16(UInt16(rowBytes.count))
            }
            for rowBytes in rows {
                w.writeBytes(rowBytes)
            }
        }
        return w.data
    }

    private static func writeMergedImageDataRle(
        into writer: inout BigEndianWriter,
        width: Int,
        height: Int,
        compositeRgba: [UInt8]
    ) {
        let pixelCount = width * height
        var rPlane = [UInt8](repeating: 0, count: pixelCount)
        var gPlane = [UInt8](repeating: 0, count: pixelCount)
        var bPlane = [UInt8](repeating: 0, count: pixelCount)
        var aPlane = [UInt8](repeating: 0, count: pixelCount)

        let limit = min(pixelCount, compositeRgba.count / 4)
        for i in 0..<limit {
            let off = i * 4
            let (r, g, b, a) = unpremultiplyPixel(
                pr: compositeRgba[off],
                pg: compositeRgba[off + 1],
                pb: compositeRgba[off + 2],
                a: compositeRgba[off + 3]
            )
            rPlane[i] = r; gPlane[i] = g; bPlane[i] = b; aPlane[i] = a
        }

        let planes = [rPlane, gPlane, bPlane, aPlane]
        let encoded = planes.map { plane in
            (0..<height).map { row in encodePackBits(plane, offset: row * width, length: width) }
        }

        writer.writeUInt16(compressionRle)
        for ch in 0..<4 {
            for row in 0..<height {
                writer.writeUInt16(UInt16(encoded[ch][row].count))
            }
        }
        for ch in 0..<4 {
            for row in 0..<height {
                writer.writeBytes(encoded[ch][row])
            }
        }
    }

    // MARK: - Reader Internals

    private static func parseImageResourcesForDpi(reader: inout BigEndianReader, length: Int) throws -> Int {
        var dpi = 300
        var remaining = length
        while remaining >= 12 {
            let sig = try reader.readAscii(4)
            remaining -= 4
            if sig != resourceSignature {
                try reader.skip(remaining)
                return dpi
            }
            let resourceId = try reader.readUInt16()
            remaining -= 2
            let nameLen = Int(try reader.readUInt8())
            remaining -= 1
            let nameBytesToSkip = nameLen + ((1 + nameLen) % 2 != 0 ? 1 : 0)
            if nameBytesToSkip > remaining {
                try reader.skip(remaining)
                return dpi
            }
            try reader.skip(nameBytesToSkip)
            remaining -= nameBytesToSkip
            if remaining < 4 {
                try reader.skip(remaining)
                return dpi
            }
            let dataLen = Int(try reader.readUInt32())
            remaining -= 4
            let paddedDataLen = dataLen % 2 != 0 ? dataLen + 1 : dataLen
            if paddedDataLen > remaining {
                try reader.skip(remaining)
                return dpi
            }
            if resourceId == resourceIdResolution && dataLen >= 16 {
                let hResFixed = try reader.readInt32()
                let hResUnit = try reader.readUInt16()
                let rawDpi = Double(hResFixed) / 65536.0
                let ppi = hResUnit == 2 ? rawDpi * 2.54 : rawDpi
                let rounded = Int(ppi.rounded())
                if (1...2400).contains(rounded) { dpi = rounded }
                try reader.skip(paddedDataLen - 6)
            } else {
                try reader.skip(paddedDataLen)
            }
            remaining -= paddedDataLen
        }
        if remaining > 0 { try reader.skip(remaining) }
        return dpi
    }

    private struct ParsedLayerRecord {
        let top: Int
        let left: Int
        let bottom: Int
        let right: Int
        let channels: [(id: Int16, length: Int)]
        let blendMode: JottixBlendMode
        let opacity: Float
        let isVisible: Bool
        let name: String
    }

    private static func parseLayerAndMaskSection(sectionBytes: [UInt8], docWidth: Int, docHeight: Int) throws -> [PsdRawLayer] {
        var buf = BigEndianReader(data: Data(sectionBytes))
        if buf.remaining < 4 { return [] }
        let layerInfoLen = Int(try buf.readUInt32())
        if layerInfoLen == 0 || buf.remaining < 2 { return [] }

        let layerInfoEnd = min(sectionBytes.count, buf.offset + layerInfoLen)
        let rawLayerCount = Int(try buf.readInt16())
        let layerCount = abs(rawLayerCount)
        if layerCount == 0 { return [] }

        var records: [ParsedLayerRecord] = []
        records.reserveCapacity(layerCount)

        for i in 0..<layerCount {
            if buf.offset + 18 > layerInfoEnd { break }
            let top = Int(try buf.readInt32())
            let left = Int(try buf.readInt32())
            let bottom = Int(try buf.readInt32())
            let right = Int(try buf.readInt32())
            let numChannels = Int(try buf.readUInt16())
            var channels: [(Int16, Int)] = []
            for _ in 0..<numChannels {
                let chId = try buf.readInt16()
                let chLen = Int(try buf.readInt32())
                channels.append((chId, chLen))
            }

            let blendSig = try buf.readAscii(4)
            guard blendSig == resourceSignature else { throw PsdCodecError.invalidSignature(blendSig) }
            let blendKey = try buf.readAscii(4)
            let blendMode = JottixBlendMode.fromPsdKey(blendKey)
            let opacity = Float(try buf.readUInt8()) / 255.0
            _ = try buf.readUInt8()
            let flags = try buf.readUInt8()
            let isVisible = (flags & 0x02) == 0
            _ = try buf.readUInt8()

            let extraLen = Int(try buf.readInt32())
            let extraEnd = min(layerInfoEnd, buf.offset + max(extraLen, 0))

            if buf.offset + 4 <= extraEnd {
                let maskLen = Int(try buf.readInt32())
                buf.seek(min(extraEnd, buf.offset + max(maskLen, 0)))
            }
            if buf.offset + 4 <= extraEnd {
                let rangesLen = Int(try buf.readInt32())
                buf.seek(min(extraEnd, buf.offset + max(rangesLen, 0)))
            }

            var layerName = "Layer \(i + 1)"
            if buf.offset < extraEnd {
                let nameLen = Int(try buf.readUInt8())
                let safeLen = min(nameLen, extraEnd - buf.offset)
                let nameBytes = try buf.readBytes(safeLen)
                if let decoded = String(data: nameBytes, encoding: .isoLatin1) {
                    layerName = decoded
                }
                let pascalTotal = 1 + nameLen
                let pad = (4 - (pascalTotal % 4)) % 4
                buf.seek(min(extraEnd, buf.offset + pad))
            }

            while buf.offset + 12 <= extraEnd {
                let addSig = try buf.readAscii(4)
                if addSig != resourceSignature && addSig != resourceSignature64 { break }
                let addKey = try buf.readAscii(4)
                let addLen = Int(try buf.readInt32())
                if addLen < 0 { break }
                let blockEnd = min(extraEnd, buf.offset + addLen)
                if addKey == "luni" && addLen >= 4 {
                    let charCount = Int(try buf.readInt32())
                    let availChars = min(max(charCount, 0), max((blockEnd - buf.offset) / 2, 0))
                    var units: [UInt16] = []
                    units.reserveCapacity(availChars)
                    for _ in 0..<availChars {
                        units.append(try buf.readUInt16())
                    }
                    layerName = String(utf16CodeUnits: units, count: units.count)
                        .trimmingCharacters(in: CharacterSet(charactersIn: "\u{0000}"))
                }
                let paddedEnd = (addLen % 2 != 0 && blockEnd < extraEnd) ? blockEnd + 1 : blockEnd
                buf.seek(min(extraEnd, paddedEnd))
            }

            buf.seek(extraEnd)
            records.append(ParsedLayerRecord(
                top: top, left: left, bottom: bottom, right: right,
                channels: channels, blendMode: blendMode,
                opacity: opacity, isVisible: isVisible, name: layerName
            ))
        }

        var result: [PsdRawLayer] = []
        result.reserveCapacity(records.count)

        for rec in records {
            let layerW = max(rec.right - rec.left, 0)
            let layerH = max(rec.bottom - rec.top, 0)
            var alphaPlane: [UInt8]? = nil
            var redPlane: [UInt8]? = nil
            var greenPlane: [UInt8]? = nil
            var bluePlane: [UInt8]? = nil

            for ch in rec.channels {
                let chStart = buf.offset
                let chEnd = min(sectionBytes.count, chStart + ch.length)
                if layerW > 0 && layerH > 0 && ch.length >= 2 &&
                    (ch.id == channelAlpha || ch.id == channelRed || ch.id == channelGreen || ch.id == channelBlue) {
                    let decoded = decodeChannelPlane(sectionBytes, offset: chStart, length: chEnd - chStart, width: layerW, height: layerH)
                    switch ch.id {
                    case channelAlpha: alphaPlane = decoded
                    case channelRed: redPlane = decoded
                    case channelGreen: greenPlane = decoded
                    case channelBlue: bluePlane = decoded
                    default: break
                    }
                }
                buf.seek(chEnd)
            }

            var canvasRgba = [UInt8](repeating: 0, count: docWidth * docHeight * 4)
            if layerW > 0 && layerH > 0 {
                for y in 0..<layerH {
                    let dstY = rec.top + y
                    if dstY < 0 || dstY >= docHeight { continue }
                    for x in 0..<layerW {
                        let dstX = rec.left + x
                        if dstX < 0 || dstX >= docWidth { continue }
                        let srcIdx = y * layerW + x
                        let a = alphaPlane?[srcIdx] ?? 255
                        let r = redPlane?[srcIdx] ?? 0
                        let g = greenPlane?[srcIdx] ?? 0
                        let b = bluePlane?[srcIdx] ?? 0
                        let (pr, pg, pb, pa) = premultiplyPixel(r: r, g: g, b: b, a: a)
                        let dstOff = (dstY * docWidth + dstX) * 4
                        canvasRgba[dstOff] = pr
                        canvasRgba[dstOff + 1] = pg
                        canvasRgba[dstOff + 2] = pb
                        canvasRgba[dstOff + 3] = pa
                    }
                }
            }

            result.append(PsdRawLayer(
                name: rec.name,
                opacity: rec.opacity,
                blendMode: rec.blendMode,
                isVisible: rec.isVisible,
                left: rec.left,
                top: rec.top,
                width: docWidth,
                height: docHeight,
                premulRgbaBytes: canvasRgba
            ))
        }
        return result
    }

    private static func decodeChannelPlane(_ data: [UInt8], offset: Int, length: Int, width: Int, height: Int) -> [UInt8] {
        let totalPixels = width * height
        if length < 2 || totalPixels <= 0 { return [UInt8](repeating: 0, count: totalPixels) }
        let compression = (UInt16(data[offset]) << 8) | UInt16(data[offset + 1])
        if compression == compressionRaw {
            var out = [UInt8](repeating: 0, count: totalPixels)
            let avail = min(totalPixels, length - 2)
            for i in 0..<avail { out[i] = data[offset + 2 + i] }
            return out
        } else if compression == compressionRle {
            var out = [UInt8](repeating: 0, count: totalPixels)
            let headerSize = 2 + height * 2
            if length < headerSize { return out }
            var rowLengths = [Int](repeating: 0, count: height)
            for row in 0..<height {
                let idx = offset + 2 + row * 2
                rowLengths[row] = (Int(data[idx]) << 8) | Int(data[idx + 1])
            }
            var cursor = offset + headerSize
            let end = offset + length
            for row in 0..<height {
                if cursor >= end { break }
                let safeLen = min(rowLengths[row], end - cursor)
                let decodedRow = decodePackBits(data, offset: cursor, length: safeLen, expectedSize: width)
                let base = row * width
                for x in 0..<width { out[base + x] = decodedRow[x] }
                cursor += safeLen
            }
            return out
        }
        return [UInt8](repeating: 0, count: totalPixels)
    }

    private static func readMergedImageData(reader: inout BigEndianReader, width: Int, height: Int, numChannels: Int) -> [UInt8]? {
        guard let compression = try? reader.readUInt16() else { return nil }
        let pixelCount = width * height
        var planes = Array(repeating: [UInt8](repeating: 0, count: pixelCount), count: numChannels)

        if compression == compressionRaw {
            for ch in 0..<numChannels {
                guard let chunk = try? reader.readBytes(pixelCount) else { return nil }
                planes[ch] = [UInt8](chunk)
            }
        } else if compression == compressionRle {
            var rowLengths: [Int] = []
            rowLengths.reserveCapacity(numChannels * height)
            for _ in 0..<(numChannels * height) {
                guard let rl = try? reader.readUInt16() else { return nil }
                rowLengths.append(Int(rl))
            }
            var lineIdx = 0
            for ch in 0..<numChannels {
                for row in 0..<height {
                    let rowLen = rowLengths[lineIdx]
                    lineIdx += 1
                    guard let compressed = try? reader.readBytes(rowLen) else { return nil }
                    let decoded = decodePackBits([UInt8](compressed), offset: 0, length: rowLen, expectedSize: width)
                    let base = row * width
                    for x in 0..<width { planes[ch][base + x] = decoded[x] }
                }
            }
        } else {
            return nil
        }

        var out = [UInt8](repeating: 0, count: pixelCount * 4)
        let rPlane = planes[0]
        let gPlane = planes[1]
        let bPlane = planes[2]
        let aPlane: [UInt8]? = numChannels >= 4 ? planes[3] : nil
        for i in 0..<pixelCount {
            let a = aPlane?[i] ?? 255
            let (pr, pg, pb, pa) = premultiplyPixel(r: rPlane[i], g: gPlane[i], b: bPlane[i], a: a)
            let off = i * 4
            out[off] = pr
            out[off + 1] = pg
            out[off + 2] = pb
            out[off + 3] = pa
        }
        return out
    }

    // MARK: - CGImage Bridges

    private static func extractPremulRgba(from cgImage: CGImage, width: Int, height: Int) -> [UInt8] {
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let info = CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
        if let ctx = CGContext(
            data: &bytes,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: width * 4,
            space: colorSpace,
            bitmapInfo: info
        ) {
            ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
        }
        return bytes
    }

    private static func createImage(fromPremulRgba rgba: [UInt8], width: Int, height: Int) -> UIImage? {
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let info = CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
        guard let provider = CGDataProvider(data: Data(rgba) as CFData),
              let cg = CGImage(
                width: width,
                height: height,
                bitsPerComponent: 8,
                bitsPerPixel: 32,
                bytesPerRow: width * 4,
                space: colorSpace,
                bitmapInfo: CGBitmapInfo(rawValue: info),
                provider: provider,
                decode: nil,
                shouldInterpolate: true,
                intent: .defaultIntent
              ) else {
            return nil
        }
        return UIImage(cgImage: cg)
    }
}

// MARK: - Big-Endian Binary Helpers

private struct BigEndianWriter {
    var data = Data()

    mutating func writeAscii(_ str: String) {
        data.append(contentsOf: str.utf8)
    }

    mutating func writeUInt8(_ v: UInt8) {
        data.append(v)
    }

    mutating func writeUInt16(_ v: UInt16) {
        var be = v.bigEndian
        withUnsafeBytes(of: &be) { data.append(contentsOf: $0) }
    }

    mutating func writeInt16(_ v: Int16) {
        var be = v.bigEndian
        withUnsafeBytes(of: &be) { data.append(contentsOf: $0) }
    }

    mutating func writeInt32(_ v: Int32) {
        var be = v.bigEndian
        withUnsafeBytes(of: &be) { data.append(contentsOf: $0) }
    }

    mutating func writeZeros(_ count: Int) {
        if count > 0 { data.append(contentsOf: repeatElement(UInt8(0), count: count)) }
    }

    mutating func writeBytes(_ bytes: [UInt8]) {
        data.append(contentsOf: bytes)
    }

    mutating func writeData(_ other: Data) {
        data.append(other)
    }
}

private struct BigEndianReader {
    let data: Data
    var offset: Int = 0

    var remaining: Int { max(data.count - offset, 0) }

    mutating func seek(_ pos: Int) {
        offset = min(max(pos, 0), data.count)
    }

    mutating func skip(_ count: Int) throws {
        guard count >= 0, offset + count <= data.count else { throw PsdCodecError.truncatedData }
        offset += count
    }

    mutating func readBytes(_ count: Int) throws -> Data {
        guard count >= 0, offset + count <= data.count else { throw PsdCodecError.truncatedData }
        let slice = data.subdata(in: offset..<(offset + count))
        offset += count
        return slice
    }

    mutating func readAscii(_ count: Int) throws -> String {
        let slice = try readBytes(count)
        return String(data: slice, encoding: .ascii) ?? ""
    }

    mutating func readUInt8() throws -> UInt8 {
        guard offset + 1 <= data.count else { throw PsdCodecError.truncatedData }
        let v = data[offset]
        offset += 1
        return v
    }

    mutating func readUInt16() throws -> UInt16 {
        guard offset + 2 <= data.count else { throw PsdCodecError.truncatedData }
        let v = (UInt16(data[offset]) << 8) | UInt16(data[offset + 1])
        offset += 2
        return v
    }

    mutating func readInt16() throws -> Int16 {
        Int16(bitPattern: try readUInt16())
    }

    mutating func readUInt32() throws -> UInt32 {
        guard offset + 4 <= data.count else { throw PsdCodecError.truncatedData }
        let v = (UInt32(data[offset]) << 24)
            | (UInt32(data[offset + 1]) << 16)
            | (UInt32(data[offset + 2]) << 8)
            | UInt32(data[offset + 3])
        offset += 4
        return v
    }

    mutating func readInt32() throws -> Int32 {
        Int32(bitPattern: try readUInt32())
    }
}
