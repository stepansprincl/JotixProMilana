import Foundation

enum QuickShapeType: String, CaseIterable {
    case line
    case circle
    case ellipse
    case rectangle
    case triangle
}

struct QuickShapeResult: Equatable {
    let shapeType: QuickShapeType
    let snappedPoints: [StrokePoint]
}

enum QuickShapeRecognizer {
    private static let twoPi: Float = 2 * Float.pi
    private static let piF: Float = Float.pi
    private static let resampleCount = 96
    private static let minStrokeLengthPx: Float = 20
    private static let minBboxDiagPx: Float = 15

    private struct Vec2 {
        var x: Float
        var y: Float
    }

    private struct CandidateFit {
        let type: QuickShapeType
        let rmsPx: Float
        let maxPx: Float
        let buildPoints: () -> [StrokePoint]
    }

    private struct EllipseFitResult {
        let candidate: CandidateFit
        let aspectRatio: Float
    }

    private struct RectEval {
        let angleRad: Float
        let leftU: Float
        let rightU: Float
        let topV: Float
        let bottomV: Float
        let rmsPx: Float
        let maxPx: Float
        let valid: Bool
    }

    static func recognize(
        rawPoints: [StrokePoint],
        sampleSpacingPx: Float = 3
    ) -> QuickShapeResult? {
        if rawPoints.count < 2 { return nil }

        let spacing = min(max(sampleSpacingPx, 1), 32)
        let filtered = filterNearDuplicates(rawPoints)
        if filtered.count < 2 { return nil }

        let pathLength = computePathLength(filtered)
        if pathLength < minStrokeLengthPx { return nil }

        var minX = Float.infinity
        var maxX = -Float.infinity
        var minY = Float.infinity
        var maxY = -Float.infinity
        var pressureSum = 0.0
        var tiltSum = 0.0
        for p in rawPoints {
            if p.x < minX { minX = p.x }
            if p.x > maxX { maxX = p.x }
            if p.y < minY { minY = p.y }
            if p.y > maxY { maxY = p.y }
            pressureSum += Double(min(max(p.pressure, 0.05), 1))
            tiltSum += Double(p.tilt)
        }
        let bboxDiag = hypot(maxX - minX, maxY - minY)
        if bboxDiag < minBboxDiagPx { return nil }

        let avgPressure = min(max(Float(pressureSum / Double(rawPoints.count)), 0.05), 1)
        let avgTilt = Float(tiltSum / Double(rawPoints.count))
        let baseTimestamp = rawPoints.last?.timestampMs ?? 0

        if let lineResult = tryFitLine(
            pts: filtered,
            pathLength: pathLength,
            spacing: spacing,
            avgPressure: avgPressure,
            avgTilt: avgTilt,
            baseTimestamp: baseTimestamp
        ) {
            return lineResult
        }

        if filtered.count < 6 { return nil }

        guard let closedContour = extractClosedContour(filtered, pathLength: pathLength, bboxDiag: bboxDiag) else {
            return nil
        }
        let closedPerimeter = computeClosedPerimeter(closedContour)
        if closedPerimeter < 40 { return nil }

        let signedArea = computeSignedArea(closedContour)
        let absArea = abs(signedArea)
        let isoperimetric = (4 * piF * absArea) / (closedPerimeter * closedPerimeter)
        if absArea < 120 || isoperimetric < 0.18 { return nil }

        let resampled = resampleClosedLoop(closedContour, targetCount: resampleCount)
        let coarse = resampleClosedLoop(closedContour, targetCount: 24)
        let totalTurn = computeClosedTotalTurningAngle(coarse)
        if totalTurn > 3.7 * piF { return nil }

        let charRadius = max(8, closedPerimeter / twoPi)
        let rmsLimit = max(4.5, charRadius * 0.115)
        let maxLimit = max(11, charRadius * 0.27)
        let isClockwise = signedArea > 0
        let startRef = Vec2(x: rawPoints[0].x, y: rawPoints[0].y)

        let circleCandidate = fitCircle(
            pts: resampled,
            charRadius: charRadius,
            rmsLimit: rmsLimit,
            maxLimit: maxLimit,
            startRef: startRef,
            isClockwise: isClockwise,
            spacing: spacing,
            avgPressure: avgPressure,
            avgTilt: avgTilt,
            baseTimestamp: baseTimestamp
        )

        let ellipseFit = fitEllipse(
            pts: resampled,
            rmsLimit: rmsLimit,
            maxLimit: maxLimit,
            startRef: startRef,
            isClockwise: isClockwise,
            spacing: spacing,
            avgPressure: avgPressure,
            avgTilt: avgTilt,
            baseTimestamp: baseTimestamp
        )

        let triangleCandidate = fitTriangle(
            pts: resampled,
            rmsLimit: rmsLimit,
            maxLimit: maxLimit,
            startRef: startRef,
            spacing: spacing,
            avgPressure: avgPressure,
            avgTilt: avgTilt,
            baseTimestamp: baseTimestamp
        )

        let rectangleCandidate = fitRectangle(
            pts: resampled,
            rmsLimit: rmsLimit,
            maxLimit: maxLimit,
            startRef: startRef,
            isClockwise: isClockwise,
            spacing: spacing,
            avgPressure: avgPressure,
            avgTilt: avgTilt,
            baseTimestamp: baseTimestamp
        )

        let bestConic: CandidateFit?
        if let c = circleCandidate, let e = ellipseFit {
            if e.aspectRatio >= 0.85 && c.rmsPx <= e.candidate.rmsPx * 1.4 + 2.5 {
                bestConic = c
            } else {
                bestConic = e.candidate
            }
        } else {
            bestConic = circleCandidate ?? ellipseFit?.candidate
        }

        let candidates = [bestConic, triangleCandidate, rectangleCandidate].compactMap { $0 }
        guard let winner = candidates.min(by: { $0.rmsPx < $1.rmsPx }) else { return nil }
        return QuickShapeResult(shapeType: winner.type, snappedPoints: winner.buildPoints())
    }

    private static func tryFitLine(
        pts: [Vec2],
        pathLength: Float,
        spacing: Float,
        avgPressure: Float,
        avgTilt: Float,
        baseTimestamp: Int64
    ) -> QuickShapeResult? {
        let start = pts[0]
        let end = pts[pts.count - 1]
        let chordLen = hypot(end.x - start.x, end.y - start.y)
        if chordLen < minStrokeLengthPx { return nil }
        if chordLen / pathLength < 0.90 { return nil }

        let resampled = resampleOpenPolyline(pts, targetCount: 48)
        var maxDev: Float = 0
        var sqSum = 0.0
        for p in resampled {
            let d = pointToSegmentDistance(p, start, end)
            if d > maxDev { maxDev = d }
            sqSum += Double(d * d)
        }
        let rmsDev = Float(sqrt(sqSum / Double(resampled.count)))
        let maxAllowed = max(10, chordLen * 0.085)
        let rmsAllowed = max(5, chordLen * 0.045)
        if maxDev > maxAllowed || rmsDev > rmsAllowed { return nil }

        let snapped = sampleSegmentPoints(
            a: start,
            b: end,
            spacing: spacing,
            pressure: avgPressure,
            tilt: avgTilt,
            baseTimestamp: baseTimestamp,
            includeEnd: true
        )
        return QuickShapeResult(shapeType: .line, snappedPoints: snapped)
    }

    private static func extractClosedContour(
        _ pts: [Vec2],
        pathLength: Float,
        bboxDiag: Float
    ) -> [Vec2]? {
        let n = pts.count
        var cumLen = [Float](repeating: 0, count: n)
        for i in 1..<n {
            cumLen[i] = cumLen[i - 1] + hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        }

        let endGap = hypot(pts[0].x - pts[n - 1].x, pts[0].y - pts[n - 1].y)
        let maxClosureGap = max(35, min(bboxDiag * 0.36, pathLength * 0.24))

        var bestI = 0
        var bestJ = n - 1
        var bestDist = endGap

        let startLimitLen = pathLength * 0.18
        let endMinLen = pathLength * 0.82
        let overshootDistThreshold = min(endGap * 0.6, bboxDiag * 0.14)

        for i in 0..<n {
            if cumLen[i] > startLimitLen { break }
            if n - 1 < i + 5 { continue }
            for j in stride(from: n - 1, through: i + 5, by: -1) {
                if cumLen[j] < endMinLen { break }
                let loopLen = cumLen[j] - cumLen[i]
                if loopLen < pathLength * 0.72 { continue }
                let d = hypot(pts[i].x - pts[j].x, pts[i].y - pts[j].y)
                if d < bestDist && d <= overshootDistThreshold {
                    bestDist = d
                    bestI = i
                    bestJ = j
                }
            }
        }

        if bestDist > maxClosureGap { return nil }
        return Array(pts[bestI...bestJ])
    }

    private static func fitCircle(
        pts: [Vec2],
        charRadius: Float,
        rmsLimit: Float,
        maxLimit: Float,
        startRef: Vec2,
        isClockwise: Bool,
        spacing: Float,
        avgPressure: Float,
        avgTilt: Float,
        baseTimestamp: Int64
    ) -> CandidateFit? {
        var cx: Float = 0
        var cy: Float = 0
        for p in pts { cx += p.x; cy += p.y }
        cx /= Float(pts.count)
        cy /= Float(pts.count)

        var radius = charRadius
        for _ in 0..<8 {
            var rSum = 0.0
            var nx = 0.0
            var ny = 0.0
            for p in pts {
                let dx = p.x - cx
                let dy = p.y - cy
                let d = max(hypot(dx, dy), 1e-4)
                rSum += Double(d)
                nx += Double(p.x - radius * (dx / d))
                ny += Double(p.y - radius * (dy / d))
            }
            radius = Float(rSum / Double(pts.count))
            cx = Float(nx / Double(pts.count))
            cy = Float(ny / Double(pts.count))
        }

        if radius < 8 { return nil }

        var buckets = [Bool](repeating: false, count: 12)
        var sqSum = 0.0
        var maxErr: Float = 0
        for p in pts {
            let dx = p.x - cx
            let dy = p.y - cy
            let d = hypot(dx, dy)
            let err = abs(d - radius)
            sqSum += Double(err * err)
            if err > maxErr { maxErr = err }
            let angle = atan2(dy, dx)
            let norm = min(max(Int((angle + piF) / twoPi * 12), 0), 11)
            buckets[norm] = true
        }
        if buckets.filter({ $0 }).count < 10 { return nil }

        let rms = Float(sqrt(sqSum / Double(pts.count)))
        if rms > rmsLimit || maxErr > maxLimit { return nil }

        let finalCx = cx
        let finalCy = cy
        let finalR = radius
        return CandidateFit(type: .circle, rmsPx: rms, maxPx: maxErr) {
            sampleCirclePoints(
                cx: finalCx,
                cy: finalCy,
                radius: finalR,
                startAngle: atan2(startRef.y - finalCy, startRef.x - finalCx),
                clockwise: isClockwise,
                spacing: spacing,
                pressure: avgPressure,
                tilt: avgTilt,
                baseTimestamp: baseTimestamp
            )
        }
    }

    private static func fitEllipse(
        pts: [Vec2],
        rmsLimit: Float,
        maxLimit: Float,
        startRef: Vec2,
        isClockwise: Bool,
        spacing: Float,
        avgPressure: Float,
        avgTilt: Float,
        baseTimestamp: Int64
    ) -> EllipseFitResult? {
        var cx: Float = 0
        var cy: Float = 0
        for p in pts { cx += p.x; cy += p.y }
        cx /= Float(pts.count)
        cy /= Float(pts.count)

        var cxx = 0.0
        var cyy = 0.0
        var cxy = 0.0
        for p in pts {
            let dx = Double(p.x - cx)
            let dy = Double(p.y - cy)
            cxx += dx * dx
            cyy += dy * dy
            cxy += dx * dy
        }
        cxx /= Double(pts.count)
        cyy /= Double(pts.count)
        cxy /= Double(pts.count)

        let theta = Float(0.5 * atan2(2.0 * cxy, cxx - cyy))
        let cosT = cos(theta)
        let sinT = sin(theta)

        var uSq = 0.0
        var vSq = 0.0
        for p in pts {
            let dx = p.x - cx
            let dy = p.y - cy
            let u = dx * cosT + dy * sinT
            let v = -dx * sinT + dy * cosT
            uSq += Double(u * u)
            vSq += Double(v * v)
        }
        var a = max(Float(sqrt(2.0 * uSq / Double(pts.count))), 4)
        var b = max(Float(sqrt(2.0 * vSq / Double(pts.count))), 4)

        for _ in 0..<8 {
            var sumUCos = 0.0
            var sumCos2 = 0.0
            var sumVSin = 0.0
            var sumSin2 = 0.0
            var duSum = 0.0
            var dvSum = 0.0

            for p in pts {
                let dx = p.x - cx
                let dy = p.y - cy
                let u = dx * cosT + dy * sinT
                let v = -dx * sinT + dy * cosT
                let phi = atan2(v / b, u / a)
                let cp = cos(phi)
                let sp = sin(phi)
                sumUCos += Double(u * cp)
                sumCos2 += Double(cp * cp)
                sumVSin += Double(v * sp)
                sumSin2 += Double(sp * sp)
                duSum += Double(u - a * cp)
                dvSum += Double(v - b * sp)
            }

            if sumCos2 > 1e-4 { a = max(Float(sumUCos / sumCos2), 4) }
            if sumSin2 > 1e-4 { b = max(Float(sumVSin / sumSin2), 4) }

            let du = Float(duSum / Double(pts.count))
            let dv = Float(dvSum / Double(pts.count))
            cx += du * cosT - dv * sinT
            cy += du * sinT + dv * cosT
        }

        let minAxis = min(a, b)
        let maxAxis = max(a, b)
        if minAxis < 8 || maxAxis < 10 { return nil }

        var buckets = [Bool](repeating: false, count: 12)
        var sqSum = 0.0
        var maxErr: Float = 0
        for p in pts {
            let dx = p.x - cx
            let dy = p.y - cy
            let u = dx * cosT + dy * sinT
            let v = -dx * sinT + dy * cosT
            let err = pointToEllipseDistance(u: u, v: v, a: a, b: b)
            sqSum += Double(err * err)
            if err > maxErr { maxErr = err }
            let phi = atan2(v / b, u / a)
            let norm = min(max(Int((phi + piF) / twoPi * 12), 0), 11)
            buckets[norm] = true
        }
        if buckets.filter({ $0 }).count < 10 { return nil }

        let rms = Float(sqrt(sqSum / Double(pts.count)))
        if rms > rmsLimit || maxErr > maxLimit { return nil }

        let finalCx = cx
        let finalCy = cy
        let finalA = a
        let finalB = b
        let candidate = CandidateFit(type: .ellipse, rmsPx: rms, maxPx: maxErr) {
            let sdx = startRef.x - finalCx
            let sdy = startRef.y - finalCy
            let su = sdx * cosT + sdy * sinT
            let sv = -sdx * sinT + sdy * cosT
            let startPhi = atan2(sv / finalB, su / finalA)
            return sampleEllipsePoints(
                cx: finalCx,
                cy: finalCy,
                rx: finalA,
                ry: finalB,
                angleRad: theta,
                startPhi: startPhi,
                clockwise: isClockwise,
                spacing: spacing,
                pressure: avgPressure,
                tilt: avgTilt,
                baseTimestamp: baseTimestamp
            )
        }
        return EllipseFitResult(candidate: candidate, aspectRatio: minAxis / maxAxis)
    }

    private static func pointToEllipseDistance(u: Float, v: Float, a: Float, b: Float) -> Float {
        var t = atan2(v / b, u / a)
        for _ in 0..<4 {
            let ct = cos(t)
            let st = sin(t)
            let ex = a * ct
            let ey = b * st
            let g = -a * (ex - u) * st + b * (ey - v) * ct
            let gp = (a * a - b * b) * (st * st - ct * ct) + a * u * ct + b * v * st
            if gp > 1e-4 {
                t -= min(max(g / gp, -0.5), 0.5)
            }
        }
        return hypot(u - a * cos(t), v - b * sin(t))
    }

    private static func fitTriangle(
        pts: [Vec2],
        rmsLimit: Float,
        maxLimit: Float,
        startRef: Vec2,
        spacing: Float,
        avgPressure: Float,
        avgTilt: Float,
        baseTimestamp: Int64
    ) -> CandidateFit? {
        let n = pts.count
        var cx: Float = 0
        var cy: Float = 0
        for p in pts { cx += p.x; cy += p.y }
        cx /= Float(n)
        cy /= Float(n)

        var i0 = 0
        var maxD0: Float = -1
        for i in 0..<n {
            let d = (pts[i].x - cx) * (pts[i].x - cx) + (pts[i].y - cy) * (pts[i].y - cy)
            if d > maxD0 { maxD0 = d; i0 = i }
        }

        var i1 = (i0 + n / 3) % n
        var maxD1: Float = -1
        for i in 0..<n {
            let d = (pts[i].x - pts[i0].x) * (pts[i].x - pts[i0].x) + (pts[i].y - pts[i0].y) * (pts[i].y - pts[i0].y)
            if d > maxD1 { maxD1 = d; i1 = i }
        }

        var i2 = (i1 + n / 3) % n
        var maxArea: Float = -1
        for i in 0..<n {
            let area = triangleArea2(pts[i0], pts[i1], pts[i])
            if area > maxArea { maxArea = area; i2 = i }
        }

        let sorted = [i0, i1, i2].sorted()
        i0 = sorted[0]; i1 = sorted[1]; i2 = sorted[2]

        for _ in 0..<3 {
            i0 = findBestCornerInArc(pts: pts, fromExclusive: i2, toExclusive: i1, otherA: pts[i1], otherB: pts[i2])
            i1 = findBestCornerInArc(pts: pts, fromExclusive: i0, toExclusive: i2, otherA: pts[i0], otherB: pts[i2])
            i2 = findBestCornerInArc(pts: pts, fromExclusive: i1, toExclusive: i0, otherA: pts[i0], otherB: pts[i1])
        }

        let v0 = pts[i0], v1 = pts[i1], v2 = pts[i2]
        let e01 = hypot(v1.x - v0.x, v1.y - v0.y)
        let e12 = hypot(v2.x - v1.x, v2.y - v1.y)
        let e20 = hypot(v0.x - v2.x, v0.y - v2.y)
        let triPerim = e01 + e12 + e20
        let minEdge = min(e01, min(e12, e20))
        if minEdge < max(12, triPerim * 0.12) { return nil }

        let ang0 = interiorAngleRad(v2, v0, v1)
        let ang1 = interiorAngleRad(v0, v1, v2)
        let ang2 = interiorAngleRad(v1, v2, v0)
        let minAng = 15 * piF / 180
        let maxAng = 155 * piF / 180
        if !(minAng...maxAng).contains(ang0) || !(minAng...maxAng).contains(ang1) || !(minAng...maxAng).contains(ang2) {
            return nil
        }

        var edgeCounts = [0, 0, 0]
        var sqSum = 0.0
        var maxErr: Float = 0
        for p in pts {
            let d0 = pointToSegmentDistance(p, v0, v1)
            let d1 = pointToSegmentDistance(p, v1, v2)
            let d2 = pointToSegmentDistance(p, v2, v0)
            let bestD: Float
            if d0 <= d1 && d0 <= d2 { bestD = d0; edgeCounts[0] += 1 }
            else if d1 <= d2 { bestD = d1; edgeCounts[1] += 1 }
            else { bestD = d2; edgeCounts[2] += 1 }
            sqSum += Double(bestD * bestD)
            if bestD > maxErr { maxErr = bestD }
        }
        if edgeCounts[0] < 4 || edgeCounts[1] < 4 || edgeCounts[2] < 4 { return nil }

        let rms = Float(sqrt(sqSum / Double(n)))
        if rms > rmsLimit || maxErr > maxLimit { return nil }

        let vertices = [v0, v1, v2]
        return CandidateFit(type: .triangle, rmsPx: rms, maxPx: maxErr) {
            let ordered = rotatePolygonToClosestVertex(vertices, ref: startRef)
            return sampleClosedPolygonPoints(
                vertices: ordered,
                spacing: spacing,
                pressure: avgPressure,
                tilt: avgTilt,
                baseTimestamp: baseTimestamp
            )
        }
    }

    private static func findBestCornerInArc(
        pts: [Vec2],
        fromExclusive: Int,
        toExclusive: Int,
        otherA: Vec2,
        otherB: Vec2
    ) -> Int {
        let n = pts.count
        var idx = (fromExclusive + 1) % n
        var bestIdx = idx
        var bestArea: Float = -1
        while idx != toExclusive {
            let area = triangleArea2(otherA, otherB, pts[idx])
            if area > bestArea {
                bestArea = area
                bestIdx = idx
            }
            idx = (idx + 1) % n
        }
        return bestIdx
    }

    private static func fitRectangle(
        pts: [Vec2],
        rmsLimit: Float,
        maxLimit: Float,
        startRef: Vec2,
        isClockwise: Bool,
        spacing: Float,
        avgPressure: Float,
        avgTilt: Float,
        baseTimestamp: Int64
    ) -> CandidateFit? {
        var best: RectEval? = nil
        let coarseStep = 3 * piF / 180
        for stepIdx in 0..<30 {
            let angle = Float(stepIdx) * coarseStep
            let eval = evaluateRectangleAtAngle(pts: pts, angleRad: angle)
            if eval.valid && (best == nil || eval.rmsPx < best!.rmsPx) {
                best = eval
            }
        }
        guard var bestRect = best else { return nil }

        let fineStep = 0.5 * piF / 180
        let centerAngle = bestRect.angleRad
        for k in -6...6 {
            var angle = centerAngle + Float(k) * fineStep
            while angle < 0 { angle += piF * 0.5 }
            while angle >= piF * 0.5 { angle -= piF * 0.5 }
            let eval = evaluateRectangleAtAngle(pts: pts, angleRad: angle)
            if eval.valid && eval.rmsPx < bestRect.rmsPx {
                bestRect = eval
            }
        }

        let snapThreshold = 3.5 * piF / 180
        if bestRect.angleRad < snapThreshold || bestRect.angleRad > (piF * 0.5 - snapThreshold) {
            let axisEval = evaluateRectangleAtAngle(pts: pts, angleRad: 0)
            if axisEval.valid && axisEval.rmsPx <= bestRect.rmsPx * 1.15 + 1.5 {
                bestRect = axisEval
            }
        }

        let finalRect = bestRect
        if finalRect.rmsPx > rmsLimit || finalRect.maxPx > maxLimit { return nil }

        return CandidateFit(type: .rectangle, rmsPx: finalRect.rmsPx, maxPx: finalRect.maxPx) {
            let c = cos(finalRect.angleRad)
            let s = sin(finalRect.angleRad)
            func toWorld(_ u: Float, _ v: Float) -> Vec2 { Vec2(x: u * c - v * s, y: u * s + v * c) }
            let cwCorners = [
                toWorld(finalRect.leftU, finalRect.topV),
                toWorld(finalRect.rightU, finalRect.topV),
                toWorld(finalRect.rightU, finalRect.bottomV),
                toWorld(finalRect.leftU, finalRect.bottomV),
            ]
            let oriented = isClockwise ? cwCorners : cwCorners.reversed()
            let ordered = rotatePolygonToClosestVertex(oriented, ref: startRef)
            return sampleClosedPolygonPoints(
                vertices: ordered,
                spacing: spacing,
                pressure: avgPressure,
                tilt: avgTilt,
                baseTimestamp: baseTimestamp
            )
        }
    }

    private static func evaluateRectangleAtAngle(pts: [Vec2], angleRad: Float) -> RectEval {
        let c = cos(angleRad)
        let s = sin(angleRad)
        let n = pts.count
        var us = [Float](repeating: 0, count: n)
        var vs = [Float](repeating: 0, count: n)
        var minU = Float.infinity, maxU = -Float.infinity
        var minV = Float.infinity, maxV = -Float.infinity

        for i in 0..<n {
            let u = pts[i].x * c + pts[i].y * s
            let v = -pts[i].x * s + pts[i].y * c
            us[i] = u; vs[i] = v
            if u < minU { minU = u }
            if u > maxU { maxU = u }
            if v < minV { minV = v }
            if v > maxV { maxV = v }
        }

        var leftU = minU, rightU = maxU, topV = minV, bottomV = maxV

        for _ in 0..<2 {
            var sumL = 0.0, sumR = 0.0, sumT = 0.0, sumB = 0.0
            var cntL = 0, cntR = 0, cntT = 0, cntB = 0
            for i in 0..<n {
                let u = us[i], v = vs[i]
                let dL = pointToAxisAlignedSegmentDist(u, v, leftU, topV, leftU, bottomV)
                let dR = pointToAxisAlignedSegmentDist(u, v, rightU, topV, rightU, bottomV)
                let dT = pointToAxisAlignedSegmentDist(u, v, leftU, topV, rightU, topV)
                let dB = pointToAxisAlignedSegmentDist(u, v, leftU, bottomV, rightU, bottomV)
                let m = min(min(dL, dR), min(dT, dB))
                if m == dL { sumL += Double(u); cntL += 1 }
                else if m == dR { sumR += Double(u); cntR += 1 }
                else if m == dT { sumT += Double(v); cntT += 1 }
                else { sumB += Double(v); cntB += 1 }
            }
            if cntL >= 3 { leftU = Float(sumL / Double(cntL)) }
            if cntR >= 3 { rightU = Float(sumR / Double(cntR)) }
            if cntT >= 3 { topV = Float(sumT / Double(cntT)) }
            if cntB >= 3 { bottomV = Float(sumB / Double(cntB)) }
        }

        let w = rightU - leftU
        let h = bottomV - topV
        if w < 10 || h < 10 {
            return RectEval(angleRad: angleRad, leftU: leftU, rightU: rightU, topV: topV, bottomV: bottomV, rmsPx: .infinity, maxPx: .infinity, valid: false)
        }

        var cntL = 0, cntR = 0, cntT = 0, cntB = 0
        var c0Min = Float.infinity, c1Min = Float.infinity, c2Min = Float.infinity, c3Min = Float.infinity
        var sqSum = 0.0
        var maxErr: Float = 0

        for i in 0..<n {
            let u = us[i], v = vs[i]
            let dL = pointToAxisAlignedSegmentDist(u, v, leftU, topV, leftU, bottomV)
            let dR = pointToAxisAlignedSegmentDist(u, v, rightU, topV, rightU, bottomV)
            let dT = pointToAxisAlignedSegmentDist(u, v, leftU, topV, rightU, topV)
            let dB = pointToAxisAlignedSegmentDist(u, v, leftU, bottomV, rightU, bottomV)
            let m = min(min(dL, dR), min(dT, dB))
            if m == dL { cntL += 1 }
            else if m == dR { cntR += 1 }
            else if m == dT { cntT += 1 }
            else { cntB += 1 }
            sqSum += Double(m * m)
            if m > maxErr { maxErr = m }

            c0Min = min(c0Min, hypot(u - leftU, v - topV))
            c1Min = min(c1Min, hypot(u - rightU, v - topV))
            c2Min = min(c2Min, hypot(u - rightU, v - bottomV))
            c3Min = min(c3Min, hypot(u - leftU, v - bottomV))
        }

        let cornerLimit = max(20, min(w, h) * 0.34)
        let sidesCovered = cntL >= 3 && cntR >= 3 && cntT >= 3 && cntB >= 3
        let cornersCovered = c0Min <= cornerLimit && c1Min <= cornerLimit && c2Min <= cornerLimit && c3Min <= cornerLimit
        let rms = Float(sqrt(sqSum / Double(n)))

        return RectEval(
            angleRad: angleRad,
            leftU: leftU,
            rightU: rightU,
            topV: topV,
            bottomV: bottomV,
            rmsPx: rms,
            maxPx: maxErr,
            valid: sidesCovered && cornersCovered
        )
    }

    private static func sampleSegmentPoints(
        a: Vec2,
        b: Vec2,
        spacing: Float,
        pressure: Float,
        tilt: Float,
        baseTimestamp: Int64,
        includeEnd: Bool
    ) -> [StrokePoint] {
        let dx = b.x - a.x
        let dy = b.y - a.y
        let len = hypot(dx, dy)
        let steps = max(1, Int(ceil(len / spacing)))
        let orientation = atan2(dy, dx)
        let count = includeEnd ? steps + 1 : steps
        var out: [StrokePoint] = []
        out.reserveCapacity(count)
        for i in 0..<count {
            let t = Float(i) / Float(steps)
            out.append(StrokePoint(
                x: a.x + dx * t,
                y: a.y + dy * t,
                pressure: pressure,
                tilt: tilt,
                orientation: orientation,
                timestampMs: baseTimestamp + Int64(i)
            ))
        }
        return out
    }

    private static func sampleClosedPolygonPoints(
        vertices: [Vec2],
        spacing: Float,
        pressure: Float,
        tilt: Float,
        baseTimestamp: Int64
    ) -> [StrokePoint] {
        var out: [StrokePoint] = []
        var time = baseTimestamp
        for i in vertices.indices {
            let a = vertices[i]
            let b = vertices[(i + 1) % vertices.count]
            let isLastEdge = i == vertices.count - 1
            let segPts = sampleSegmentPoints(
                a: a, b: b, spacing: spacing, pressure: pressure,
                tilt: tilt, baseTimestamp: time, includeEnd: isLastEdge
            )
            out.append(contentsOf: segPts)
            time += Int64(segPts.count)
        }
        return out
    }

    private static func sampleCirclePoints(
        cx: Float,
        cy: Float,
        radius: Float,
        startAngle: Float,
        clockwise: Bool,
        spacing: Float,
        pressure: Float,
        tilt: Float,
        baseTimestamp: Int64
    ) -> [StrokePoint] {
        let circumference = twoPi * radius
        let steps = max(24, Int(ceil(circumference / spacing)))
        let dir: Float = clockwise ? 1 : -1
        var out: [StrokePoint] = []
        out.reserveCapacity(steps + 1)
        for i in 0...steps {
            let t = Float(i) / Float(steps)
            let theta = startAngle + dir * twoPi * t
            let x = cx + radius * cos(theta)
            let y = cy + radius * sin(theta)
            let tangentAngle = theta + dir * (piF * 0.5)
            out.append(StrokePoint(
                x: x, y: y, pressure: pressure, tilt: tilt,
                orientation: tangentAngle, timestampMs: baseTimestamp + Int64(i)
            ))
        }
        return out
    }

    private static func sampleEllipsePoints(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        angleRad: Float,
        startPhi: Float,
        clockwise: Bool,
        spacing: Float,
        pressure: Float,
        tilt: Float,
        baseTimestamp: Int64
    ) -> [StrokePoint] {
        let cosT = cos(angleRad)
        let sinT = sin(angleRad)
        let dir: Float = clockwise ? 1 : -1
        let denseN = 256
        var dense: [Vec2] = []
        dense.reserveCapacity(denseN + 1)
        for i in 0...denseN {
            let phi = startPhi + dir * twoPi * (Float(i) / Float(denseN))
            let u = rx * cos(phi)
            let v = ry * sin(phi)
            dense.append(Vec2(x: cx + u * cosT - v * sinT, y: cy + u * sinT + v * cosT))
        }
        let perimeter = computePathLength(dense)
        let steps = max(24, Int(ceil(perimeter / spacing)))
        let uniform = resampleOpenPolyline(dense, targetCount: steps + 1)
        return uniform.enumerated().map { i, cur in
            let next = uniform[min(i + 1, uniform.count - 1)]
            let prev = uniform[max(i - 1, 0)]
            let orientation = atan2(next.y - prev.y, next.x - prev.x)
            return StrokePoint(
                x: cur.x, y: cur.y, pressure: pressure, tilt: tilt,
                orientation: orientation, timestampMs: baseTimestamp + Int64(i)
            )
        }
    }

    private static func filterNearDuplicates(_ raw: [StrokePoint]) -> [Vec2] {
        var out: [Vec2] = []
        out.reserveCapacity(raw.count)
        let first = raw[0]
        out.append(Vec2(x: first.x, y: first.y))
        var lastX = first.x
        var lastY = first.y
        for i in 1..<raw.count {
            let p = raw[i]
            if hypot(p.x - lastX, p.y - lastY) >= 0.5 || i == raw.count - 1 {
                out.append(Vec2(x: p.x, y: p.y))
                lastX = p.x
                lastY = p.y
            }
        }
        return out
    }

    private static func computePathLength(_ pts: [Vec2]) -> Float {
        var total: Float = 0
        for i in 1..<pts.count {
            total += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        }
        return total
    }

    private static func computeClosedPerimeter(_ pts: [Vec2]) -> Float {
        if pts.count < 2 { return 0 }
        return computePathLength(pts) + hypot(pts[0].x - pts[pts.count - 1].x, pts[0].y - pts[pts.count - 1].y)
    }

    private static func computeSignedArea(_ pts: [Vec2]) -> Float {
        var sum = 0.0
        let n = pts.count
        for i in 0..<n {
            let a = pts[i]
            let b = pts[(i + 1) % n]
            sum += Double(a.x) * Double(b.y) - Double(b.x) * Double(a.y)
        }
        return Float(sum * 0.5)
    }

    private static func computeClosedTotalTurningAngle(_ pts: [Vec2]) -> Float {
        let n = pts.count
        if n < 3 { return 0 }
        var total: Float = 0
        for i in 0..<n {
            let prev = pts[(i - 1 + n) % n]
            let cur = pts[i]
            let next = pts[(i + 1) % n]
            let a1 = atan2(cur.y - prev.y, cur.x - prev.x)
            let a2 = atan2(next.y - cur.y, next.x - cur.x)
            var diff = a2 - a1
            while diff > piF { diff -= twoPi }
            while diff < -piF { diff += twoPi }
            total += abs(diff)
        }
        return total
    }

    private static func resampleOpenPolyline(_ pts: [Vec2], targetCount: Int) -> [Vec2] {
        if pts.count < 2 || targetCount < 2 { return pts }
        let totalLen = computePathLength(pts)
        if totalLen < 1e-4 { return Array(repeating: pts[0], count: targetCount) }

        let step = totalLen / Float(targetCount - 1)
        var out: [Vec2] = [pts[0]]
        out.reserveCapacity(targetCount)

        var segIdx = 0
        var segStart = pts[0]
        var segEnd = pts[1]
        var segLen = hypot(segEnd.x - segStart.x, segEnd.y - segStart.y)
        var walkedInSeg: Float = 0

        for k in 1..<(targetCount - 1) {
            var remaining = step
            while remaining > 0 && segIdx < pts.count - 1 {
                let avail = segLen - walkedInSeg
                if avail >= remaining && segLen > 1e-6 {
                    walkedInSeg += remaining
                    let frac = walkedInSeg / segLen
                    out.append(Vec2(
                        x: segStart.x + (segEnd.x - segStart.x) * frac,
                        y: segStart.y + (segEnd.y - segStart.y) * frac
                    ))
                    remaining = 0
                } else {
                    remaining -= avail
                    segIdx += 1
                    if segIdx < pts.count - 1 {
                        segStart = pts[segIdx]
                        segEnd = pts[segIdx + 1]
                        segLen = hypot(segEnd.x - segStart.x, segEnd.y - segStart.y)
                        walkedInSeg = 0
                    }
                }
            }
            if out.count <= k { out.append(pts[pts.count - 1]) }
        }
        out.append(pts[pts.count - 1])
        return out
    }

    private static func resampleClosedLoop(_ pts: [Vec2], targetCount: Int) -> [Vec2] {
        var closed = pts
        closed.append(pts[0])
        let openSampled = resampleOpenPolyline(closed, targetCount: targetCount + 1)
        return Array(openSampled.prefix(targetCount))
    }

    private static func pointToSegmentDistance(_ p: Vec2, _ a: Vec2, _ b: Vec2) -> Float {
        let dx = b.x - a.x
        let dy = b.y - a.y
        let lenSq = dx * dx + dy * dy
        if lenSq < 1e-6 { return hypot(p.x - a.x, p.y - a.y) }
        let t = min(max(((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq, 0), 1)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    private static func pointToAxisAlignedSegmentDist(
        _ px: Float, _ py: Float,
        _ ax: Float, _ ay: Float,
        _ bx: Float, _ by: Float
    ) -> Float {
        if ax == bx {
            let cy = min(max(py, min(ay, by)), max(ay, by))
            return hypot(px - ax, py - cy)
        } else {
            let cx = min(max(px, min(ax, bx)), max(ax, bx))
            return hypot(px - cx, py - ay)
        }
    }

    private static func triangleArea2(_ a: Vec2, _ b: Vec2, _ c: Vec2) -> Float {
        abs((b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x))
    }

    private static func interiorAngleRad(_ prev: Vec2, _ vertex: Vec2, _ next: Vec2) -> Float {
        let ax = prev.x - vertex.x
        let ay = prev.y - vertex.y
        let bx = next.x - vertex.x
        let by = next.y - vertex.y
        let denom = hypot(ax, ay) * hypot(bx, by)
        if denom < 1e-5 { return 0 }
        let cosA = min(max((ax * bx + ay * by) / denom, -1), 1)
        return acos(cosA)
    }

    private static func rotatePolygonToClosestVertex(_ vertices: [Vec2], ref: Vec2) -> [Vec2] {
        var bestIdx = 0
        var bestDist = Float.infinity
        for i in vertices.indices {
            let d = hypot(vertices[i].x - ref.x, vertices[i].y - ref.y)
            if d < bestDist { bestDist = d; bestIdx = i }
        }
        return (0..<vertices.count).map { k in vertices[(bestIdx + k) % vertices.count] }
    }
}
