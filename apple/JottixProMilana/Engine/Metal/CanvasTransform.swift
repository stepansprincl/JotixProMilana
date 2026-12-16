import Foundation
import simd

struct CanvasTransform: Equatable {
    var canvasWidth: Int = 1920
    var canvasHeight: Int = 1080
    var viewportWidth: Int = 1920
    var viewportHeight: Int = 1080
    var offsetX: Float = 960
    var offsetY: Float = 540
    var scale: Float = 1
    var rotationRad: Float = 0
    var flipHorizontal: Bool = false
    var flipVertical: Bool = false

    static let minScale: Float = 0.08
    static let maxScale: Float = 32

    var zoomPercent: Int {
        max(Int(scale * 100), 1)
    }

    var rotationDegrees: Float {
        var deg = (rotationRad * 180 / Float.pi).truncatingRemainder(dividingBy: 360)
        if deg > 180 { deg -= 360 }
        if deg < -180 { deg += 360 }
        return deg
    }

    func fitToViewport(paddingPx: Float = 72, resetFlip: Bool = false) -> CanvasTransform {
        guard viewportWidth > 0, viewportHeight > 0, canvasWidth > 0, canvasHeight > 0 else {
            return self
        }
        let availW = max(Float(viewportWidth) - paddingPx * 2, 64)
        let availH = max(Float(viewportHeight) - paddingPx * 2, 64)
        let fitScale = min(max(min(availW / Float(canvasWidth), availH / Float(canvasHeight)), Self.minScale), Self.maxScale)
        var copy = self
        copy.offsetX = Float(viewportWidth) * 0.5
        copy.offsetY = Float(viewportHeight) * 0.5
        copy.scale = fitScale
        copy.rotationRad = 0
        if resetFlip {
            copy.flipHorizontal = false
            copy.flipVertical = false
        }
        return copy
    }

    func applyGesture(
        panDx: Float,
        panDy: Float,
        zoomFactor: Float,
        rotationDeltaRad: Float,
        pivotX: Float,
        pivotY: Float
    ) -> CanvasTransform {
        let newScale = min(max(scale * zoomFactor, Self.minScale), Self.maxScale)
        let actualZoom = newScale / scale
        let newRot = Self.normalizeAngle(rotationRad + rotationDeltaRad)

        let vx = offsetX - pivotX
        let vy = offsetY - pivotY
        let cosD = cos(rotationDeltaRad)
        let sinD = sin(rotationDeltaRad)
        let rx = (vx * cosD - vy * sinD) * actualZoom
        let ry = (vx * sinD + vy * cosD) * actualZoom

        let nextOffsetX = pivotX + rx + panDx
        let nextOffsetY = pivotY + ry + panDy

        let maxSpan = Float(max(canvasWidth, canvasHeight)) * newScale * 0.85 + Float(max(viewportWidth, viewportHeight)) * 0.5
        let clampedX = min(max(nextOffsetX, Float(viewportWidth) * 0.5 - maxSpan), Float(viewportWidth) * 0.5 + maxSpan)
        let clampedY = min(max(nextOffsetY, Float(viewportHeight) * 0.5 - maxSpan), Float(viewportHeight) * 0.5 + maxSpan)

        var copy = self
        copy.offsetX = clampedX
        copy.offsetY = clampedY
        copy.scale = newScale
        copy.rotationRad = newRot
        return copy
    }

    func screenToCanvas(screenX: Float, screenY: Float) -> (Float, Float) {
        let dx = (screenX - offsetX) / scale
        let dy = (screenY - offsetY) / scale
        let cosR = cos(-rotationRad)
        let sinR = sin(-rotationRad)
        let lx = dx * cosR - dy * sinR
        let ly = dx * sinR + dy * cosR
        let fx: Float = flipHorizontal ? -1 : 1
        let fy: Float = flipVertical ? -1 : 1
        let cx = lx * fx + Float(canvasWidth) * 0.5
        let cy = ly * fy + Float(canvasHeight) * 0.5
        return (cx, cy)
    }

    func canvasToScreen(canvasX: Float, canvasY: Float) -> (Float, Float) {
        let fx: Float = flipHorizontal ? -1 : 1
        let fy: Float = flipVertical ? -1 : 1
        let lx = (canvasX - Float(canvasWidth) * 0.5) * fx
        let ly = (canvasY - Float(canvasHeight) * 0.5) * fy
        let cosR = cos(rotationRad)
        let sinR = sin(rotationRad)
        let sx = (lx * cosR - ly * sinR) * scale + offsetX
        let sy = (lx * sinR + ly * cosR) * scale + offsetY
        return (sx, sy)
    }

    func buildCanvasToNdcMatrix() -> simd_float4x4 {
        let vw = Float(max(viewportWidth, 1))
        let vh = Float(max(viewportHeight, 1))
        let halfW = Float(canvasWidth) * 0.5
        let halfH = Float(canvasHeight) * 0.5

        let fx: Float = flipHorizontal ? -1 : 1
        let fy: Float = flipVertical ? -1 : 1
        let cosR = cos(rotationRad) * scale
        let sinR = sin(rotationRad) * scale

        let a = cosR * fx
        let b = -sinR * fy
        let c = sinR * fx
        let d = cosR * fy

        let tx = offsetX - a * halfW - b * halfH
        let ty = offsetY - c * halfW - d * halfH

        let sxToNdc = 2 / vw
        let syToNdc = -2 / vh

        let m00 = a * sxToNdc
        let m01 = b * sxToNdc
        let m03 = tx * sxToNdc - 1

        let m10 = c * syToNdc
        let m11 = d * syToNdc
        let m13 = ty * syToNdc + 1

        return simd_float4x4(columns: (
            SIMD4<Float>(m00, m10, 0, 0),
            SIMD4<Float>(m01, m11, 0, 0),
            SIMD4<Float>(0, 0, 1, 0),
            SIMD4<Float>(m03, m13, 0, 1)
        ))
    }

    private static func normalizeAngle(_ rad: Float) -> Float {
        let twoPi = 2 * Float.pi
        var a = rad.truncatingRemainder(dividingBy: twoPi)
        if a > Float.pi { a -= twoPi }
        if a < -Float.pi { a += twoPi }
        return a
    }
}
