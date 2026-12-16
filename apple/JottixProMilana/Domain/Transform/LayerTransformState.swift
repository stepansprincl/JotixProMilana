import Foundation

enum TransformMode: String, CaseIterable {
    case uniform
    case free
    case distort
}

struct LayerTransformState: Equatable {
    var isActive: Bool = false
    var mode: TransformMode = .uniform
    var srcLeft: Float = 0
    var srcTop: Float = 0
    var srcRight: Float = 0
    var srcBottom: Float = 0
    var tx: Float = 0
    var ty: Float = 0
    var scaleX: Float = 1
    var scaleY: Float = 1
    var rotationRad: Float = 0
    var flipH: Bool = false
    var flipV: Bool = false
    var distortCorners: [SelectionPoint] = []

    var srcWidth: Float { max(srcRight - srcLeft, 0) }
    var srcHeight: Float { max(srcBottom - srcTop, 0) }
    var pivotX: Float { (srcLeft + srcRight) * 0.5 }
    var pivotY: Float { (srcTop + srcBottom) * 0.5 }

    static let inactive = LayerTransformState()

    static func forBounds(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        mode: TransformMode = .uniform
    ) -> LayerTransformState {
        LayerTransformState(
            isActive: true,
            mode: mode,
            srcLeft: left,
            srcTop: top,
            srcRight: right,
            srcBottom: bottom,
            distortCorners: [
                SelectionPoint(x: left, y: top),
                SelectionPoint(x: right, y: top),
                SelectionPoint(x: right, y: bottom),
                SelectionPoint(x: left, y: bottom),
            ]
        )
    }

    func computeQuadCorners() -> [Float] {
        if mode == .distort && distortCorners.count == 4 {
            return [
                distortCorners[0].x, distortCorners[0].y,
                distortCorners[1].x, distortCorners[1].y,
                distortCorners[2].x, distortCorners[2].y,
                distortCorners[3].x, distortCorners[3].y,
            ]
        }

        let cx = pivotX
        let cy = pivotY
        let sx = scaleX * (flipH ? -1 : 1)
        let sy = scaleY * (flipV ? -1 : 1)
        let cosR = cos(rotationRad)
        let sinR = sin(rotationRad)
        let dstCx = cx + tx
        let dstCy = cy + ty

        func mapX(_ srcX: Float, _ srcY: Float) -> Float {
            let lx = (srcX - cx) * sx
            let ly = (srcY - cy) * sy
            return dstCx + (lx * cosR - ly * sinR)
        }

        func mapY(_ srcX: Float, _ srcY: Float) -> Float {
            let lx = (srcX - cx) * sx
            let ly = (srcY - cy) * sy
            return dstCy + (lx * sinR + ly * cosR)
        }

        return [
            mapX(srcLeft, srcTop), mapY(srcLeft, srcTop),
            mapX(srcRight, srcTop), mapY(srcRight, srcTop),
            mapX(srcRight, srcBottom), mapY(srcRight, srcBottom),
            mapX(srcLeft, srcBottom), mapY(srcLeft, srcBottom),
        ]
    }

    func computeCornerPairs() -> [SelectionPoint] {
        let q = computeQuadCorners()
        return [
            SelectionPoint(x: q[0], y: q[1]),
            SelectionPoint(x: q[2], y: q[3]),
            SelectionPoint(x: q[4], y: q[5]),
            SelectionPoint(x: q[6], y: q[7]),
        ]
    }

    func withMode(_ newMode: TransformMode) -> LayerTransformState {
        if newMode == mode { return self }
        var copy = self
        copy.mode = newMode
        if newMode == .distort {
            copy.distortCorners = computeCornerPairs()
        }
        return copy
    }

    func reset() -> LayerTransformState {
        var copy = self
        copy.tx = 0
        copy.ty = 0
        copy.scaleX = 1
        copy.scaleY = 1
        copy.rotationRad = 0
        copy.flipH = false
        copy.flipV = false
        copy.distortCorners = [
            SelectionPoint(x: srcLeft, y: srcTop),
            SelectionPoint(x: srcRight, y: srcTop),
            SelectionPoint(x: srcRight, y: srcBottom),
            SelectionPoint(x: srcLeft, y: srcBottom),
        ]
        return copy
    }

    func applyFlipH() -> LayerTransformState {
        var copy = self
        copy.flipH = !flipH
        if mode == .distort && distortCorners.count == 4 {
            let centerX = distortCorners.reduce(Float(0)) { $0 + $1.x } * 0.25
            copy.distortCorners = distortCorners.map { SelectionPoint(x: 2 * centerX - $0.x, y: $0.y) }
        }
        return copy
    }

    func applyFlipV() -> LayerTransformState {
        var copy = self
        copy.flipV = !flipV
        if mode == .distort && distortCorners.count == 4 {
            let centerY = distortCorners.reduce(Float(0)) { $0 + $1.y } * 0.25
            copy.distortCorners = distortCorners.map { SelectionPoint(x: $0.x, y: 2 * centerY - $0.y) }
        }
        return copy
    }

    func applyRotate90() -> LayerTransformState {
        let quarterTurn = Float.pi * 0.5
        var copy = self
        copy.rotationRad = Self.normalizeAngle(rotationRad + quarterTurn)
        if mode == .distort && distortCorners.count == 4 {
            let cx = distortCorners.reduce(Float(0)) { $0 + $1.x } * 0.25
            let cy = distortCorners.reduce(Float(0)) { $0 + $1.y } * 0.25
            copy.distortCorners = distortCorners.map { pt in
                let dx = pt.x - cx
                let dy = pt.y - cy
                return SelectionPoint(x: cx - dy, y: cy + dx)
            }
        }
        return copy
    }

    private static func normalizeAngle(_ rad: Float) -> Float {
        let twoPi = 2 * Float.pi
        var a = rad.truncatingRemainder(dividingBy: twoPi)
        if a > Float.pi { a -= twoPi }
        if a <= -Float.pi { a += twoPi }
        return a
    }
}
