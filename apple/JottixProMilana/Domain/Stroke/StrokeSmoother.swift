import Foundation

/// Converts raw input samples into smoothly interpolated, spacing-normalized `BrushStamp`s.
final class StrokeSmoother {
    private let brush: BrushConfig
    private var hasStarted = false
    private var smoothedX: Float = 0
    private var smoothedY: Float = 0
    private var smoothedPressure: Float = 0.5
    private var smoothedTilt: Float = 0

    private var lastMidX: Float = 0
    private var lastMidY: Float = 0
    private var lastMidPressure: Float = 0.5
    private var lastMidTilt: Float = 0

    private var prevCtrlX: Float = 0
    private var prevCtrlY: Float = 0
    private var prevCtrlPressure: Float = 0.5
    private var prevCtrlTilt: Float = 0

    private var residualDistance: Float = 0
    private var traveledDistance: Float = 0
    private var stampCounter: Int = 0

    init(brush: BrushConfig) {
        self.brush = brush
    }

    func begin(_ point: StrokePoint) -> [BrushStamp] {
        hasStarted = true
        smoothedX = point.x
        smoothedY = point.y
        smoothedPressure = min(max(point.pressure, 0.02), 1)
        smoothedTilt = min(max(point.tilt, 0), Float.pi * 0.5)

        lastMidX = smoothedX
        lastMidY = smoothedY
        lastMidPressure = smoothedPressure
        lastMidTilt = smoothedTilt

        prevCtrlX = smoothedX
        prevCtrlY = smoothedY
        prevCtrlPressure = smoothedPressure
        prevCtrlTilt = smoothedTilt

        residualDistance = 0
        traveledDistance = 0
        stampCounter = 0

        let initialAngle = brush.followStrokeAngle
            ? point.orientation
            : (brush.angleDegrees * Float.pi / 180)
        return [
            createStamp(
                x: smoothedX,
                y: smoothedY,
                pressure: smoothedPressure,
                tilt: smoothedTilt,
                strokeAngleRad: initialAngle,
                distanceAlongStroke: 0
            )
        ]
    }

    func addPoint(_ point: StrokePoint) -> [BrushStamp] {
        if !hasStarted { return begin(point) }

        let alpha = min(max(1 - min(max(brush.streamLine, 0), 0.92), 0.08), 1)
        smoothedX += (point.x - smoothedX) * alpha
        smoothedY += (point.y - smoothedY) * alpha
        let pAlpha = max(alpha, 0.35)
        smoothedPressure += (min(max(point.pressure, 0.02), 1) - smoothedPressure) * pAlpha
        smoothedTilt += (min(max(point.tilt, 0), Float.pi * 0.5) - smoothedTilt) * pAlpha

        let newMidX = (prevCtrlX + smoothedX) * 0.5
        let newMidY = (prevCtrlY + smoothedY) * 0.5
        let newMidPressure = (prevCtrlPressure + smoothedPressure) * 0.5
        let newMidTilt = (prevCtrlTilt + smoothedTilt) * 0.5

        let stamps = sampleQuadraticSegment(
            p0x: lastMidX, p0y: lastMidY, p0p: lastMidPressure, p0t: lastMidTilt,
            cx: prevCtrlX, cy: prevCtrlY, cp: prevCtrlPressure, ct: prevCtrlTilt,
            p1x: newMidX, p1y: newMidY, p1p: newMidPressure, p1t: newMidTilt
        )

        lastMidX = newMidX
        lastMidY = newMidY
        lastMidPressure = newMidPressure
        lastMidTilt = newMidTilt

        prevCtrlX = smoothedX
        prevCtrlY = smoothedY
        prevCtrlPressure = smoothedPressure
        prevCtrlTilt = smoothedTilt

        return stamps
    }

    func end(_ point: StrokePoint? = nil) -> [BrushStamp] {
        if !hasStarted { return [] }
        var stamps: [BrushStamp] = []
        if let point {
            stamps.append(contentsOf: addPoint(point))
        }
        stamps.append(contentsOf: sampleQuadraticSegment(
            p0x: lastMidX, p0y: lastMidY, p0p: lastMidPressure, p0t: lastMidTilt,
            cx: (lastMidX + smoothedX) * 0.5, cy: (lastMidY + smoothedY) * 0.5,
            cp: (lastMidPressure + smoothedPressure) * 0.5, ct: (lastMidTilt + smoothedTilt) * 0.5,
            p1x: smoothedX, p1y: smoothedY, p1p: smoothedPressure, p1t: smoothedTilt
        ))
        if brush.taperEnd > 0.001 && !stamps.isEmpty {
            applyEndTaper(&stamps)
        }
        hasStarted = false
        return stamps
    }

    private func sampleQuadraticSegment(
        p0x: Float, p0y: Float, p0p: Float, p0t: Float,
        cx: Float, cy: Float, cp: Float, ct: Float,
        p1x: Float, p1y: Float, p1p: Float, p1t: Float
    ) -> [BrushStamp] {
        let chordApprox = hypot(cx - p0x, cy - p0y) + hypot(p1x - cx, p1y - cy)
        if chordApprox < 0.05 { return [] }

        let subdivisions = min(max(4, Int(chordApprox / 2)), 96)
        var out: [BrushStamp] = []

        var prevX = p0x
        var prevY = p0y
        var prevP = p0p
        var prevT = p0t

        for i in 1...subdivisions {
            let t = Float(i) / Float(subdivisions)
            let inv = 1 - t
            let w0 = inv * inv
            let w1 = 2 * inv * t
            let w2 = t * t

            let curX = w0 * p0x + w1 * cx + w2 * p1x
            let curY = w0 * p0y + w1 * cy + w2 * p1y
            let curP = w0 * p0p + w1 * cp + w2 * p1p
            let curT = w0 * p0t + w1 * ct + w2 * p1t

            let dx = curX - prevX
            let dy = curY - prevY
            let segLen = hypot(dx, dy)
            if segLen < 1e-4 { continue }

            let strokeAngle = atan2(dy, dx)
            let segStartDist = traveledDistance
            var walked: Float = 0

            while true {
                let radiusAtCurrent = computeRadiusPx(pressure: curP, tilt: curT, distanceAlongStroke: segStartDist + walked)
                let step = max(0.75, radiusAtCurrent * 2 * min(max(brush.spacing, 0.03), 1.5))
                let needed = step - residualDistance
                if walked + needed <= segLen {
                    walked += needed
                    let frac = min(max(walked / segLen, 0), 1)
                    let sx = prevX + dx * frac
                    let sy = prevY + dy * frac
                    let sp = prevP + (curP - prevP) * frac
                    let st = prevT + (curT - prevT) * frac
                    out.append(createStamp(
                        x: sx, y: sy, pressure: sp, tilt: st,
                        strokeAngleRad: strokeAngle,
                        distanceAlongStroke: segStartDist + walked
                    ))
                    residualDistance = 0
                } else {
                    residualDistance += (segLen - walked)
                    break
                }
            }

            traveledDistance += segLen
            prevX = curX
            prevY = curY
            prevP = curP
            prevT = curT
        }

        return out
    }

    private func computeStartTaperFactor(distanceAlongStroke: Float) -> Float {
        let taper = min(max(brush.taperStart, 0), 1)
        if taper <= 0.001 { return 1 }
        let taperLength = max(brush.sizePx * 4.0, 32) * taper
        if taperLength <= 0.01 { return 1 }
        let t = min(max(distanceAlongStroke / taperLength, 0), 1)
        let smooth = t * (2 - t)
        let minScale = 1 - 0.82 * min(max(taper * 4, 0), 1)
        return minScale + (1 - minScale) * smooth
    }

    private func applyEndTaper(_ stamps: inout [BrushStamp]) {
        let taper = min(max(brush.taperEnd, 0), 1)
        if taper <= 0.001 || stamps.isEmpty { return }

        let minScale = 1 - 0.82 * min(max(taper * 4, 0), 1)
        if stamps.count == 1 {
            let only = stamps[0]
            let midFactor = (1 + minScale) * 0.5
            stamps[0].radiusPx = max(only.radiusPx * midFactor, 0.5)
            stamps[0].alpha = min(max(only.alpha * (0.6 + 0.4 * midFactor), 0.01), 1)
            return
        }

        var distToTip = [Float](repeating: 0, count: stamps.count)
        for i in stride(from: stamps.count - 2, through: 0, by: -1) {
            let a = stamps[i]
            let b = stamps[i + 1]
            distToTip[i] = distToTip[i + 1] + hypot(b.x - a.x, b.y - a.y)
        }

        let tailLen = distToTip[0]
        let useIndexFraction = tailLen <= 1
        let targetTaperLen = max(brush.sizePx * 3.5, 24) * taper
        let effectiveLen = max(min(targetTaperLen, tailLen), 1)

        for i in stamps.indices {
            let u: Float
            if useIndexFraction {
                u = Float(stamps.count - 1 - i) / Float(max(stamps.count - 1, 1))
            } else {
                let d = distToTip[i]
                if d >= effectiveLen { continue }
                u = min(max(d / effectiveLen, 0), 1)
            }
            let smooth = u * (2 - u)
            let factor = minScale + (1 - minScale) * smooth
            stamps[i].radiusPx = max(stamps[i].radiusPx * factor, 0.5)
            stamps[i].alpha = min(max(stamps[i].alpha * (0.6 + 0.4 * factor), 0.01), 1)
        }
    }

    private func computeRadiusPx(pressure: Float, tilt: Float, distanceAlongStroke: Float) -> Float {
        let baseRadius = max(brush.sizePx * 0.5, 0.5)
        let curvedPressure = brush.pressureSizeCurve.evaluate(pressure)
        let pFactor = (1 - brush.pressureSizeSensitivity) + brush.pressureSizeSensitivity * curvedPressure
        let normalizedTilt = min(max(tilt / (Float.pi * 0.5), 0), 1)
        let tiltBoost = 1 + brush.tiltSizeSensitivity * normalizedTilt * 1.8
        let startTaper = computeStartTaperFactor(distanceAlongStroke: distanceAlongStroke)
        return max(baseRadius * pFactor * tiltBoost * startTaper, 0.5)
    }

    private func createStamp(
        x: Float,
        y: Float,
        pressure: Float,
        tilt: Float,
        strokeAngleRad: Float,
        distanceAlongStroke: Float
    ) -> BrushStamp {
        stampCounter += 1
        let radius = computeRadiusPx(pressure: pressure, tilt: tilt, distanceAlongStroke: distanceAlongStroke)
        let curvedOpacityPressure = brush.pressureOpacityCurve.evaluate(pressure)
        let pOpacity = (1 - brush.pressureOpacitySensitivity) + brush.pressureOpacitySensitivity * curvedOpacityPressure
        let startTaper = computeStartTaperFactor(distanceAlongStroke: distanceAlongStroke)
        let startAlphaFactor: Float = brush.taperStart > 0.001 ? (0.55 + 0.45 * startTaper) : 1
        let effectiveAlpha = min(max(brush.flow * pOpacity * startAlphaFactor, 0.01), 1)

        let baseAngle = brush.angleDegrees * Float.pi / 180
        let angle = brush.followStrokeAngle ? strokeAngleRad + baseAngle : baseAngle

        let hash1 = fract(sin(Float(stampCounter) * 12.9898) * 43758.547)
        let hash2 = fract(sin(Float(stampCounter) * 78.233) * 24634.635)

        var scatterX: Float = 0
        var scatterY: Float = 0
        if brush.scatter > 0.001 {
            let jitterDist = (hash1 * 2 - 1) * brush.scatter * radius * 2.5
            let perpAngle = strokeAngleRad + Float.pi * 0.5
            scatterX = cos(perpAngle) * jitterDist
            scatterY = sin(perpAngle) * jitterDist
        }

        let normalizedTilt = min(max(tilt / (Float.pi * 0.5), 0), 1)
        let dynamicAspect: Float = brush.tiltSizeSensitivity > 0.01
            ? min(max(brush.aspectRatio * (1 - 0.55 * brush.tiltSizeSensitivity * normalizedTilt), 0.18), 1)
            : brush.aspectRatio

        return BrushStamp(
            x: x + scatterX,
            y: y + scatterY,
            radiusPx: radius,
            alpha: effectiveAlpha,
            angleRad: angle,
            aspectRatio: dynamicAspect,
            seed: hash2
        )
    }

    private func fract(_ value: Float) -> Float {
        value - floor(value)
    }
}
