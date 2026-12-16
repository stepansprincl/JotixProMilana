import Foundation

struct FloodFillResult: Equatable {
    let x: Int
    let y: Int
    let width: Int
    let height: Int
    let patchedRegionRgba: [UInt8]
    let beforeRegionRgba: [UInt8]
    let filledPixelCount: Int
}

/// Fast non-recursive scanline flood fill operating on top-down premultiplied RGBA8 pixel buffers.
enum FloodFillEngine {
    private static let maskEmpty: UInt8 = 0
    private static let maskCore: UInt8 = 1
    private static let maskAaEdge: UInt8 = 2

    private final class IntPairStack {
        private var data: [Int]
        private var top = 0

        init(initialPairs: Int = 2048) {
            data = [Int](repeating: 0, count: initialPairs * 2)
        }

        var isNotEmpty: Bool { top > 0 }

        func push(_ x: Int, _ y: Int) {
            if top + 2 > data.count {
                data.append(contentsOf: repeatElement(0, count: data.count))
            }
            data[top] = x
            data[top + 1] = y
            top += 2
        }

        func popY() -> Int { top -= 1; return data[top] }
        func popX() -> Int { top -= 1; return data[top] }
    }

    static func floodFill(
        targetRgba: [UInt8],
        referenceRgba: [UInt8]?,
        width: Int,
        height: Int,
        startX: Int,
        startY: Int,
        fillColorArgb: UInt32,
        tolerance: Float,
        expandAntiAliasedEdge: Bool = true
    ) -> FloodFillResult? {
        guard width > 0, height > 0 else { return nil }
        let pixelCount = Int64(width) * Int64(height)
        guard pixelCount <= Int64(Int.max / 4) else { return nil }
        let requiredBytes = Int(pixelCount * 4)
        guard targetRgba.count >= requiredBytes else { return nil }
        if let ref = referenceRgba, ref.count < requiredBytes { return nil }
        guard startX >= 0, startX < width, startY >= 0, startY < height else { return nil }

        let source = referenceRgba ?? targetRgba
        let hasReference = referenceRgba != nil

        let fillA = Int((fillColorArgb >> 24) & 0xFF)
        let fillR = Int((fillColorArgb >> 16) & 0xFF)
        let fillG = Int((fillColorArgb >> 8) & 0xFF)
        let fillB = Int(fillColorArgb & 0xFF)
        let fillPr = (fillR * fillA + 127) / 255
        let fillPg = (fillG * fillA + 127) / 255
        let fillPb = (fillB * fillA + 127) / 255
        let fillPa = fillA

        let seedByteIdx = (startY * width + startX) * 4
        let seedPr = Int(source[seedByteIdx])
        let seedPg = Int(source[seedByteIdx + 1])
        let seedPb = Int(source[seedByteIdx + 2])
        let seedA = Int(source[seedByteIdx + 3])

        let clampedTol = min(max(tolerance, 0), 1)
        let maxDiff = Int(clampedTol * 255 + 0.5)

        if !hasReference && maxDiff == 0 &&
            seedPr == fillPr && seedPg == fillPg && seedPb == fillPb && seedA == fillPa {
            return nil
        }

        var mask = [UInt8](repeating: maskEmpty, count: width * height)
        let stack = IntPairStack()
        stack.push(startX, startY)

        var minX = startX, maxX = startX, minY = startY, maxY = startY
        var coreCount = 0

        while stack.isNotEmpty {
            let sy = stack.popY()
            let sx = stack.popX()
            let maskRow = sy * width
            if mask[maskRow + sx] != maskEmpty { continue }

            let srcRow = sy * width * 4
            if !matchesSeed(source, offset: srcRow + sx * 4, seedPr, seedPg, seedPb, seedA, maxDiff) {
                continue
            }

            var lx = sx
            while lx > 0 && mask[maskRow + lx - 1] == maskEmpty &&
                matchesSeed(source, offset: srcRow + (lx - 1) * 4, seedPr, seedPg, seedPb, seedA, maxDiff) {
                lx -= 1
            }

            var rx = sx
            while rx + 1 < width && mask[maskRow + rx + 1] == maskEmpty &&
                matchesSeed(source, offset: srcRow + (rx + 1) * 4, seedPr, seedPg, seedPb, seedA, maxDiff) {
                rx += 1
            }

            for x in lx...rx {
                mask[maskRow + x] = maskCore
            }
            coreCount += (rx - lx + 1)
            if lx < minX { minX = lx }
            if rx > maxX { maxX = rx }
            if sy < minY { minY = sy }
            if sy > maxY { maxY = sy }

            if sy > 0 {
                enqueueMatchingRuns(
                    ny: sy - 1, lx: lx, rx: rx, width: width,
                    source: source, mask: mask,
                    seedPr: seedPr, seedPg: seedPg, seedPb: seedPb, seedA: seedA,
                    maxDiff: maxDiff, stack: stack
                )
            }
            if sy + 1 < height {
                enqueueMatchingRuns(
                    ny: sy + 1, lx: lx, rx: rx, width: width,
                    source: source, mask: mask,
                    seedPr: seedPr, seedPg: seedPg, seedPb: seedPb, seedA: seedA,
                    maxDiff: maxDiff, stack: stack
                )
            }
        }

        if coreCount == 0 { return nil }

        let softEdgeLimit = Int(min(clampedTol + 0.35, 0.75) * 255 + 0.5)
        if expandAntiAliasedEdge {
            let coreMinX = minX, coreMaxX = maxX, coreMinY = minY, coreMaxY = maxY
            for y in coreMinY...coreMaxY {
                let maskRow = y * width
                for x in coreMinX...coreMaxX {
                    if mask[maskRow + x] != maskCore { continue }
                    if x > 0 && mask[maskRow + x - 1] == maskEmpty {
                        if tryMarkAaEdge(x - 1, y, width, targetRgba, referenceRgba, seedPr, seedPg, seedPb, seedA, clampedTol, softEdgeLimit, &mask) {
                            if x - 1 < minX { minX = x - 1 }
                        }
                    }
                    if x + 1 < width && mask[maskRow + x + 1] == maskEmpty {
                        if tryMarkAaEdge(x + 1, y, width, targetRgba, referenceRgba, seedPr, seedPg, seedPb, seedA, clampedTol, softEdgeLimit, &mask) {
                            if x + 1 > maxX { maxX = x + 1 }
                        }
                    }
                    if y > 0 && mask[(y - 1) * width + x] == maskEmpty {
                        if tryMarkAaEdge(x, y - 1, width, targetRgba, referenceRgba, seedPr, seedPg, seedPb, seedA, clampedTol, softEdgeLimit, &mask) {
                            if y - 1 < minY { minY = y - 1 }
                        }
                    }
                    if y + 1 < height && mask[(y + 1) * width + x] == maskEmpty {
                        if tryMarkAaEdge(x, y + 1, width, targetRgba, referenceRgba, seedPr, seedPg, seedPb, seedA, clampedTol, softEdgeLimit, &mask) {
                            if y + 1 > maxY { maxY = y + 1 }
                        }
                    }
                }
            }
        }

        let dirtyW = maxX - minX + 1
        let dirtyH = maxY - minY + 1
        let regionBytes = dirtyW * dirtyH * 4
        var beforeRegion = [UInt8](repeating: 0, count: regionBytes)
        var patchedRegion = [UInt8](repeating: 0, count: regionBytes)
        var changedPixels = 0
        let softRange = Float(max(1, softEdgeLimit - maxDiff))

        for localY in 0..<dirtyH {
            let canvasY = minY + localY
            let srcRowOff = (canvasY * width + minX) * 4
            let dstRowOff = localY * dirtyW * 4
            let rowBytes = dirtyW * 4

            beforeRegion.replaceSubrange(dstRowOff..<(dstRowOff + rowBytes), with: targetRgba[srcRowOff..<(srcRowOff + rowBytes)])
            patchedRegion.replaceSubrange(dstRowOff..<(dstRowOff + rowBytes), with: beforeRegion[dstRowOff..<(dstRowOff + rowBytes)])

            let maskRow = canvasY * width
            for lx in 0..<dirtyW {
                let cx = minX + lx
                let m = mask[maskRow + cx]
                if m == maskEmpty { continue }

                let pOff = dstRowOff + lx * 4
                let dstPr = Int(beforeRegion[pOff])
                let dstPg = Int(beforeRegion[pOff + 1])
                let dstPb = Int(beforeRegion[pOff + 2])
                let dstA = Int(beforeRegion[pOff + 3])

                let outPr: Int
                let outPg: Int
                let outPb: Int
                let outA: Int

                if m == maskCore {
                    if !hasReference && seedA == 0 && dstA > 0 {
                        let invA = 255 - dstA
                        outA = min(max(dstA + (fillPa * invA + 127) / 255, 0), 255)
                        outPr = min(max(dstPr + (fillPr * invA + 127) / 255, 0), outA)
                        outPg = min(max(dstPg + (fillPg * invA + 127) / 255, 0), outA)
                        outPb = min(max(dstPb + (fillPb * invA + 127) / 255, 0), outA)
                    } else {
                        outPr = fillPr; outPg = fillPg; outPb = fillPb; outA = fillPa
                    }
                } else {
                    if hasReference {
                        outPr = fillPr; outPg = fillPg; outPb = fillPb; outA = fillPa
                    } else if dstA >= 1 && dstA <= 254 {
                        let invA = 255 - dstA
                        outA = min(max(dstA + (fillPa * invA + 127) / 255, 0), 255)
                        outPr = min(max(dstPr + (fillPr * invA + 127) / 255, 0), outA)
                        outPg = min(max(dstPg + (fillPg * invA + 127) / 255, 0), outA)
                        outPb = min(max(dstPb + (fillPb * invA + 127) / 255, 0), outA)
                    } else {
                        let diff = max(max(abs(dstPr - seedPr), abs(dstPg - seedPg)), abs(dstPb - seedPb))
                        let w = min(max(Float(softEdgeLimit - diff) / softRange, 0), 1) * 0.7
                        let invW = 1 - w
                        outA = min(max(Int(Float(dstA) * invW + Float(fillPa) * w + 0.5), 0), 255)
                        outPr = min(max(Int(Float(dstPr) * invW + Float(fillPr) * w + 0.5), 0), outA)
                        outPg = min(max(Int(Float(dstPg) * invW + Float(fillPg) * w + 0.5), 0), outA)
                        outPb = min(max(Int(Float(dstPb) * invW + Float(fillPb) * w + 0.5), 0), outA)
                    }
                }

                if outPr != dstPr || outPg != dstPg || outPb != dstPb || outA != dstA {
                    patchedRegion[pOff] = UInt8(outPr)
                    patchedRegion[pOff + 1] = UInt8(outPg)
                    patchedRegion[pOff + 2] = UInt8(outPb)
                    patchedRegion[pOff + 3] = UInt8(outA)
                    changedPixels += 1
                }
            }
        }

        if changedPixels == 0 { return nil }
        return FloodFillResult(
            x: minX,
            y: minY,
            width: dirtyW,
            height: dirtyH,
            patchedRegionRgba: patchedRegion,
            beforeRegionRgba: beforeRegion,
            filledPixelCount: changedPixels
        )
    }

    private static func enqueueMatchingRuns(
        ny: Int, lx: Int, rx: Int, width: Int,
        source: [UInt8], mask: [UInt8],
        seedPr: Int, seedPg: Int, seedPb: Int, seedA: Int,
        maxDiff: Int, stack: IntPairStack
    ) {
        let nMaskRow = ny * width
        let nSrcRow = ny * width * 4
        var inSpan = false
        for x in lx...rx {
            let canFill = mask[nMaskRow + x] == maskEmpty &&
                matchesSeed(source, offset: nSrcRow + x * 4, seedPr, seedPg, seedPb, seedA, maxDiff)
            if canFill && !inSpan {
                stack.push(x, ny)
                inSpan = true
            } else if !canFill {
                inSpan = false
            }
        }
    }

    private static func tryMarkAaEdge(
        _ nx: Int, _ ny: Int, _ width: Int,
        _ targetRgba: [UInt8], _ referenceRgba: [UInt8]?,
        _ seedPr: Int, _ seedPg: Int, _ seedPb: Int, _ seedA: Int,
        _ clampedTol: Float, _ softEdgeLimit: Int,
        _ mask: inout [UInt8]
    ) -> Bool {
        let off = (ny * width + nx) * 4
        let qualify: Bool
        if let ref = referenceRgba {
            let refA = Int(ref[off + 3])
            if refA >= 1 && refA <= 249 {
                qualify = true
            } else if refA == 255 && seedA == 255 && clampedTol > 0 {
                let diff = max(max(abs(Int(ref[off]) - seedPr), abs(Int(ref[off + 1]) - seedPg)), abs(Int(ref[off + 2]) - seedPb))
                qualify = diff <= softEdgeLimit
            } else {
                qualify = false
            }
        } else {
            let dstA = Int(targetRgba[off + 3])
            if dstA >= 1 && dstA <= 254 {
                qualify = true
            } else if dstA == 255 && seedA == 255 && clampedTol > 0 {
                let diff = max(max(abs(Int(targetRgba[off]) - seedPr), abs(Int(targetRgba[off + 1]) - seedPg)), abs(Int(targetRgba[off + 2]) - seedPb))
                qualify = diff <= softEdgeLimit
            } else {
                qualify = false
            }
        }
        if qualify {
            mask[ny * width + nx] = maskAaEdge
            return true
        }
        return false
    }

    @inline(__always)
    private static func matchesSeed(
        _ rgba: [UInt8], offset: Int,
        _ seedPr: Int, _ seedPg: Int, _ seedPb: Int, _ seedA: Int,
        _ maxDiff: Int
    ) -> Bool {
        abs(Int(rgba[offset]) - seedPr) <= maxDiff &&
            abs(Int(rgba[offset + 1]) - seedPg) <= maxDiff &&
            abs(Int(rgba[offset + 2]) - seedPb) <= maxDiff &&
            abs(Int(rgba[offset + 3]) - seedA) <= maxDiff
    }
}
