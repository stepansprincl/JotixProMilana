import Foundation

struct SelectionBounds: Equatable {
    let left: Int
    let top: Int
    let right: Int
    let bottom: Int

    var width: Int { max(right - left, 0) }
    var height: Int { max(bottom - top, 0) }
    var isEmpty: Bool { width <= 0 || height <= 0 }
}

/// Pure-Swift selection mask rasterizer and geometry helper (top-down row order).
enum SelectionEngine {
    static let maskUnselected: UInt8 = 0
    static let maskSelected: UInt8 = 0xFF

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

    static func rasterizeRectangle(
        width: Int,
        height: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ) -> [UInt8] {
        guard width > 0, height > 0 else { return [] }
        var mask = [UInt8](repeating: maskUnselected, count: width * height)
        let minX = min(max(Int(floor(min(left, right))), 0), width)
        let maxX = min(max(Int(ceil(max(left, right))), 0), width)
        let minY = min(max(Int(floor(min(top, bottom))), 0), height)
        let maxY = min(max(Int(ceil(max(top, bottom))), 0), height)
        if minX >= maxX || minY >= maxY { return mask }

        for y in minY..<maxY {
            let rowOffset = y * width
            for x in minX..<maxX {
                mask[rowOffset + x] = maskSelected
            }
        }
        return mask
    }

    static func rasterizeEllipse(
        width: Int,
        height: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ) -> [UInt8] {
        guard width > 0, height > 0 else { return [] }
        var mask = [UInt8](repeating: maskUnselected, count: width * height)
        let x0 = min(left, right)
        let x1 = max(left, right)
        let y0 = min(top, bottom)
        let y1 = max(top, bottom)
        let rx = (x1 - x0) * 0.5
        let ry = (y1 - y0) * 0.5
        if rx <= 0.001 || ry <= 0.001 { return mask }

        let cx = Double(x0 + x1) * 0.5
        let cy = Double(y0 + y1) * 0.5
        let invRx = 1.0 / Double(rx)
        let invRy = 1.0 / Double(ry)

        let minY = min(max(Int(floor(y0)), 0), height - 1)
        let maxY = min(max(Int(ceil(y1)), 0), height)
        let minX = min(max(Int(floor(x0)), 0), width - 1)
        let maxX = min(max(Int(ceil(x1)), 0), width)

        for y in minY..<maxY {
            let dy = (Double(y) + 0.5 - cy) * invRy
            let dy2 = dy * dy
            if dy2 > 1.0 { continue }
            let rowOffset = y * width
            for x in minX..<maxX {
                let dx = (Double(x) + 0.5 - cx) * invRx
                if dx * dx + dy2 <= 1.0 {
                    mask[rowOffset + x] = maskSelected
                }
            }
        }
        return mask
    }

    static func rasterizeLasso(
        width: Int,
        height: Int,
        points: [SelectionPoint]
    ) -> [UInt8] {
        guard width > 0, height > 0 else { return [] }
        var mask = [UInt8](repeating: maskUnselected, count: width * height)
        let n = points.count
        if n < 3 { return mask }

        var polyMinY = Float.infinity
        var polyMaxY = -Float.infinity
        for p in points {
            if p.y < polyMinY { polyMinY = p.y }
            if p.y > polyMaxY { polyMaxY = p.y }
        }

        let startY = min(max(Int(floor(polyMinY)), 0), height - 1)
        let endY = min(max(Int(ceil(polyMaxY)), 0), height)
        if startY >= endY { return mask }

        var intersections = [Float](repeating: 0, count: max(16, n))

        for y in startY..<endY {
            let scanY = Float(y) + 0.5
            var count = 0
            var j = n - 1
            for i in 0..<n {
                let yi = points[i].y
                let yj = points[j].y
                if (yi > scanY) != (yj > scanY) {
                    let xi = points[i].x
                    let xj = points[j].x
                    let ix = xi + (scanY - yi) * (xj - xi) / (yj - yi)
                    if count == intersections.count {
                        intersections.append(contentsOf: repeatElement(0, count: intersections.count))
                    }
                    intersections[count] = ix
                    count += 1
                }
                j = i
            }

            if count < 2 { continue }

            for i in 1..<count {
                let key = intersections[i]
                var k = i - 1
                while k >= 0 && intersections[k] > key {
                    intersections[k + 1] = intersections[k]
                    k -= 1
                }
                intersections[k + 1] = key
            }

            let rowOffset = y * width
            var idx = 0
            while idx + 1 < count {
                let xStart = min(max(Int(ceil(intersections[idx] - 0.5)), 0), width)
                let xEnd = min(max(Int(floor(intersections[idx + 1] - 0.5)), -1), width - 1) + 1
                if xStart < xEnd {
                    for x in xStart..<xEnd {
                        mask[rowOffset + x] = maskSelected
                    }
                }
                idx += 2
            }
        }
        return mask
    }

    static func rasterizeMagicWand(
        rgba: [UInt8],
        width: Int,
        height: Int,
        startX: Int,
        startY: Int,
        tolerance: Float = 0.15
    ) -> [UInt8] {
        guard width > 0, height > 0 else { return [] }
        var mask = [UInt8](repeating: maskUnselected, count: width * height)
        guard startX >= 0, startX < width, startY >= 0, startY < height else { return mask }
        guard rgba.count >= width * height * 4 else { return mask }

        let tol = Int((min(max(tolerance, 0), 1) * 255).rounded())
        let seedIdx = (startY * width + startX) * 4
        let seedR = Int(rgba[seedIdx])
        let seedG = Int(rgba[seedIdx + 1])
        let seedB = Int(rgba[seedIdx + 2])
        let seedA = Int(rgba[seedIdx + 3])

        @inline(__always)
        func matches(_ x: Int, _ y: Int) -> Bool {
            let idx = (y * width + x) * 4
            return abs(Int(rgba[idx]) - seedR) <= tol &&
                abs(Int(rgba[idx + 1]) - seedG) <= tol &&
                abs(Int(rgba[idx + 2]) - seedB) <= tol &&
                abs(Int(rgba[idx + 3]) - seedA) <= tol
        }

        var visited = [Bool](repeating: false, count: width * height)
        let stack = IntPairStack()
        stack.push(startX, startY)

        while stack.isNotEmpty {
            let y = stack.popY()
            let x = stack.popX()
            let rowOffset = y * width
            if visited[rowOffset + x] || !matches(x, y) { continue }

            var lx = x
            while lx > 0 && !visited[rowOffset + lx - 1] && matches(lx - 1, y) {
                lx -= 1
            }
            var rx = x
            while rx + 1 < width && !visited[rowOffset + rx + 1] && matches(rx + 1, y) {
                rx += 1
            }

            var aboveSpan = false
            var belowSpan = false
            for cx in lx...rx {
                visited[rowOffset + cx] = true
                mask[rowOffset + cx] = maskSelected

                if y > 0 {
                    let aboveIdx = (y - 1) * width + cx
                    let aboveMatch = !visited[aboveIdx] && matches(cx, y - 1)
                    if aboveMatch && !aboveSpan {
                        stack.push(cx, y - 1)
                        aboveSpan = true
                    } else if !aboveMatch {
                        aboveSpan = false
                    }
                }
                if y + 1 < height {
                    let belowIdx = (y + 1) * width + cx
                    let belowMatch = !visited[belowIdx] && matches(cx, y + 1)
                    if belowMatch && !belowSpan {
                        stack.push(cx, y + 1)
                        belowSpan = true
                    } else if !belowMatch {
                        belowSpan = false
                    }
                }
            }
        }
        return mask
    }

    static func invertMask(_ mask: [UInt8]) -> [UInt8] {
        mask.map { $0 == maskUnselected ? maskSelected : maskUnselected }
    }

    static func computeBounds(mask: [UInt8], width: Int, height: Int) -> SelectionBounds? {
        guard width > 0, height > 0, mask.count >= width * height else { return nil }
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for y in 0..<height {
            let rowOffset = y * width
            for x in 0..<width {
                if mask[rowOffset + x] != maskUnselected {
                    if x < minX { minX = x }
                    if x > maxX { maxX = x }
                    if y < minY { minY = y }
                    if y > maxY { maxY = y }
                }
            }
        }
        if maxX < minX || maxY < minY { return nil }
        return SelectionBounds(left: minX, top: minY, right: maxX + 1, bottom: maxY + 1)
    }

    static func extractOutlinePoints(
        mask: [UInt8],
        width: Int,
        height: Int,
        maxPoints: Int = 360
    ) -> [SelectionPoint] {
        guard width > 0, height > 0, mask.count >= width * height else { return [] }

        var startX = -1
        var startY = -1
        outer: for y in 0..<height {
            let rowOffset = y * width
            for x in 0..<width {
                if mask[rowOffset + x] != maskUnselected {
                    startX = x
                    startY = y
                    break outer
                }
            }
        }
        if startX < 0 { return [] }

        @inline(__always)
        func isSelected(_ x: Int, _ y: Int) -> Bool {
            guard x >= 0, x < width, y >= 0, y < height else { return false }
            return mask[y * width + x] != maskUnselected
        }

        let dx = [-1, -1, 0, 1, 1, 1, 0, -1]
        let dy = [0, -1, -1, -1, 0, 1, 1, 1]

        var rawPoints: [SelectionPoint] = []
        rawPoints.reserveCapacity(256)
        rawPoints.append(SelectionPoint(x: Float(startX) + 0.5, y: Float(startY) + 0.5))

        var hasNeighbor = false
        for dir in 0..<8 {
            if isSelected(startX + dx[dir], startY + dy[dir]) {
                hasNeighbor = true
                break
            }
        }
        if !hasNeighbor {
            return [
                SelectionPoint(x: Float(startX), y: Float(startY)),
                SelectionPoint(x: Float(startX + 1), y: Float(startY)),
                SelectionPoint(x: Float(startX + 1), y: Float(startY + 1)),
                SelectionPoint(x: Float(startX), y: Float(startY + 1)),
            ]
        }

        var cx = startX
        var cy = startY
        var backDir = 0
        let maxSteps = min(width * height * 2 + 8, 250_000)

        for _ in 0..<maxSteps {
            var foundDir = -1
            for offset in 1...8 {
                let dir = (backDir + offset) & 7
                if isSelected(cx + dx[dir], cy + dy[dir]) {
                    foundDir = dir
                    break
                }
            }
            if foundDir < 0 { break }

            let nx = cx + dx[foundDir]
            let ny = cy + dy[foundDir]
            backDir = (foundDir + 4) & 7
            cx = nx
            cy = ny
            if cx == startX && cy == startY { break }
            rawPoints.append(SelectionPoint(x: Float(cx) + 0.5, y: Float(cy) + 0.5))
        }

        if rawPoints.count <= maxPoints || maxPoints < 4 {
            return rawPoints
        }

        let stride = Float(rawPoints.count) / Float(maxPoints)
        var sampled: [SelectionPoint] = []
        sampled.reserveCapacity(maxPoints)
        for i in 0..<maxPoints {
            let idx = min(max(Int(Float(i) * stride), 0), rawPoints.count - 1)
            sampled.append(rawPoints[idx])
        }
        return sampled
    }

    static func buildSelectionState(
        mask: [UInt8],
        width: Int,
        height: Int,
        mode: SelectionMode,
        isInverted: Bool = false,
        magicWandTolerance: Float = 0.15
    ) -> SelectionState {
        guard let bounds = computeBounds(mask: mask, width: width, height: height) else {
            return SelectionState(
                isActive: false,
                mode: mode,
                isInverted: false,
                magicWandTolerance: magicWandTolerance
            )
        }
        let outline = extractOutlinePoints(mask: mask, width: width, height: height)
        return SelectionState(
            isActive: true,
            mode: mode,
            isInverted: isInverted,
            boundsLeft: bounds.left,
            boundsTop: bounds.top,
            boundsRight: bounds.right,
            boundsBottom: bounds.bottom,
            outlinePoints: outline,
            magicWandTolerance: magicWandTolerance
        )
    }
}
