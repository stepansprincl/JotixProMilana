import Foundation

enum SymmetryTransform {
    private static let twoPi: Float = 2 * Float.pi
    private static let piF: Float = Float.pi

    static func mirrorPoints(
        _ points: [StrokePoint],
        config: DrawingGuideConfig,
        canvasW: Int,
        canvasH: Int
    ) -> [[StrokePoint]] {
        if points.isEmpty { return [] }
        if !config.isSymmetryMode || canvasW <= 0 || canvasH <= 0 { return [points] }

        let cx = min(max(config.centerXNorm, 0), 1) * Float(canvasW)
        let cy = min(max(config.centerYNorm, 0), 1) * Float(canvasH)

        switch config.mode {
        case .symmetryVertical:
            return [
                points,
                points.map { p in
                    var q = p
                    q.x = 2 * cx - p.x
                    q.orientation = wrapAngle(piF - p.orientation)
                    return q
                },
            ]
        case .symmetryHorizontal:
            return [
                points,
                points.map { p in
                    var q = p
                    q.y = 2 * cy - p.y
                    q.orientation = wrapAngle(-p.orientation)
                    return q
                },
            ]
        case .symmetryQuadrant:
            return [
                points,
                points.map { p in
                    var q = p
                    q.x = 2 * cx - p.x
                    q.orientation = wrapAngle(piF - p.orientation)
                    return q
                },
                points.map { p in
                    var q = p
                    q.y = 2 * cy - p.y
                    q.orientation = wrapAngle(-p.orientation)
                    return q
                },
                points.map { p in
                    var q = p
                    q.x = 2 * cx - p.x
                    q.y = 2 * cy - p.y
                    q.orientation = wrapAngle(p.orientation + piF)
                    return q
                },
            ]
        case .symmetryRadial:
            let n = min(max(config.radialSegments, DrawingGuideConfig.minRadialSegments), DrawingGuideConfig.maxRadialSegments)
            let step = twoPi / Float(n)
            var out: [[StrokePoint]] = []
            out.reserveCapacity(config.radialRotationalOnly ? n : n * 2)
            out.append(points)

            for k in 1..<n {
                let theta = Float(k) * step
                let c = cos(theta)
                let s = sin(theta)
                out.append(points.map { p in
                    let dx = p.x - cx
                    let dy = p.y - cy
                    var q = p
                    q.x = cx + dx * c - dy * s
                    q.y = cy + dx * s + dy * c
                    q.orientation = wrapAngle(p.orientation + theta)
                    return q
                })
            }

            if !config.radialRotationalOnly {
                for k in 0..<n {
                    let theta = Float(k) * step
                    let c = cos(theta)
                    let s = sin(theta)
                    out.append(points.map { p in
                        let rx = -(p.x - cx)
                        let ry = p.y - cy
                        var q = p
                        q.x = cx + rx * c - ry * s
                        q.y = cy + rx * s + ry * c
                        q.orientation = wrapAngle(piF - p.orientation + theta)
                        return q
                    })
                }
            }
            return out
        default:
            return [points]
        }
    }

    static func mirrorStamps(
        _ stamps: [BrushStamp],
        config: DrawingGuideConfig,
        canvasW: Int,
        canvasH: Int
    ) -> [BrushStamp] {
        if stamps.isEmpty || !config.isSymmetryMode || canvasW <= 0 || canvasH <= 0 {
            return stamps
        }

        let cx = min(max(config.centerXNorm, 0), 1) * Float(canvasW)
        let cy = min(max(config.centerYNorm, 0), 1) * Float(canvasH)

        switch config.mode {
        case .symmetryVertical:
            var out: [BrushStamp] = []
            out.reserveCapacity(stamps.count * 2)
            for st in stamps {
                out.append(st)
                var m = st
                m.x = 2 * cx - st.x
                m.angleRad = wrapAngle(piF - st.angleRad)
                out.append(m)
            }
            return out

        case .symmetryHorizontal:
            var out: [BrushStamp] = []
            out.reserveCapacity(stamps.count * 2)
            for st in stamps {
                out.append(st)
                var m = st
                m.y = 2 * cy - st.y
                m.angleRad = wrapAngle(-st.angleRad)
                out.append(m)
            }
            return out

        case .symmetryQuadrant:
            var out: [BrushStamp] = []
            out.reserveCapacity(stamps.count * 4)
            for st in stamps {
                let mx = 2 * cx - st.x
                let my = 2 * cy - st.y
                out.append(st)
                var s1 = st; s1.x = mx; s1.angleRad = wrapAngle(piF - st.angleRad)
                var s2 = st; s2.y = my; s2.angleRad = wrapAngle(-st.angleRad)
                var s3 = st; s3.x = mx; s3.y = my; s3.angleRad = wrapAngle(st.angleRad + piF)
                out.append(s1)
                out.append(s2)
                out.append(s3)
            }
            return out

        case .symmetryRadial:
            let n = min(max(config.radialSegments, DrawingGuideConfig.minRadialSegments), DrawingGuideConfig.maxRadialSegments)
            let step = twoPi / Float(n)
            let cosTable = (0..<n).map { cos(Float($0) * step) }
            let sinTable = (0..<n).map { sin(Float($0) * step) }
            let angleTable = (0..<n).map { Float($0) * step }
            let copies = config.radialRotationalOnly ? n : n * 2
            var out: [BrushStamp] = []
            out.reserveCapacity(stamps.count * copies)

            for st in stamps {
                let dx = st.x - cx
                let dy = st.y - cy
                out.append(st)
                for k in 1..<n {
                    let c = cosTable[k]
                    let s = sinTable[k]
                    var r = st
                    r.x = cx + dx * c - dy * s
                    r.y = cy + dx * s + dy * c
                    r.angleRad = wrapAngle(st.angleRad + angleTable[k])
                    out.append(r)
                }
                if !config.radialRotationalOnly {
                    let rx = -dx
                    let ry = dy
                    let reflectedBase = piF - st.angleRad
                    for k in 0..<n {
                        let c = cosTable[k]
                        let s = sinTable[k]
                        var r = st
                        r.x = cx + rx * c - ry * s
                        r.y = cy + rx * s + ry * c
                        r.angleRad = wrapAngle(reflectedBase + angleTable[k])
                        out.append(r)
                    }
                }
            }
            return out

        default:
            return stamps
        }
    }

    static func snapPointToGuide(
        _ point: StrokePoint,
        anchorPoint: StrokePoint?,
        config: DrawingGuideConfig,
        canvasW: Int,
        canvasH: Int
    ) -> StrokePoint {
        guard config.assistedDrawing, let anchorPoint, canvasW > 0, canvasH > 0 else {
            return point
        }

        let vx = point.x - anchorPoint.x
        let vy = point.y - anchorPoint.y
        if vx * vx + vy * vy < 1e-6 { return point }

        switch config.mode {
        case .grid2D:
            var p = point
            if abs(vx) >= abs(vy) {
                p.y = anchorPoint.y
            } else {
                p.x = anchorPoint.x
            }
            return p

        case .perspective1Pt:
            let vp1X = config.vanishingPoint1Norm.toCanvasX(canvasW)
            let vp1Y = config.vanishingPoint1Norm.toCanvasY(canvasH)

            var bestDist = Float.infinity
            var bestX = point.x
            var bestY = point.y

            let horizDist = abs(vy)
            if horizDist < bestDist {
                bestDist = horizDist
                bestX = point.x
                bestY = anchorPoint.y
            }

            let vertDist = abs(vx)
            if vertDist < bestDist {
                bestDist = vertDist
                bestX = anchorPoint.x
                bestY = point.y
            }

            let rx = anchorPoint.x - vp1X
            let ry = anchorPoint.y - vp1Y
            let rLen = hypot(rx, ry)
            if rLen >= 1 {
                let ux = rx / rLen
                let uy = ry / rLen
                let perpDist = abs(vx * (-uy) + vy * ux)
                if perpDist < bestDist {
                    let proj = vx * ux + vy * uy
                    bestX = anchorPoint.x + proj * ux
                    bestY = anchorPoint.y + proj * uy
                }
            } else {
                return point
            }

            var out = point
            out.x = bestX
            out.y = bestY
            return out

        case .perspective2Pt:
            let vp1X = config.vanishingPoint1Norm.toCanvasX(canvasW)
            let vp1Y = config.vanishingPoint1Norm.toCanvasY(canvasH)
            let vp2X = config.vanishingPoint2Norm.toCanvasX(canvasW)
            let vp2Y = config.vanishingPoint2Norm.toCanvasY(canvasH)

            let hx = vp2X - vp1X
            let hy = vp2Y - vp1Y
            let hLen = hypot(hx, hy)
            let vertUx: Float = hLen >= 1 ? (-hy / hLen) : 0
            let vertUy: Float = hLen >= 1 ? (hx / hLen) : 1

            var bestDist = abs(vx * (-vertUy) + vy * vertUx)
            let vertProj = vx * vertUx + vy * vertUy
            var bestX = anchorPoint.x + vertProj * vertUx
            var bestY = anchorPoint.y + vertProj * vertUy

            let r1x = anchorPoint.x - vp1X
            let r1y = anchorPoint.y - vp1Y
            let r1Len = hypot(r1x, r1y)
            if r1Len >= 1 {
                let ux = r1x / r1Len
                let uy = r1y / r1Len
                let perpDist = abs(vx * (-uy) + vy * ux)
                if perpDist < bestDist {
                    bestDist = perpDist
                    let proj = vx * ux + vy * uy
                    bestX = anchorPoint.x + proj * ux
                    bestY = anchorPoint.y + proj * uy
                }
            } else {
                return point
            }

            let r2x = anchorPoint.x - vp2X
            let r2y = anchorPoint.y - vp2Y
            let r2Len = hypot(r2x, r2y)
            if r2Len >= 1 {
                let ux = r2x / r2Len
                let uy = r2y / r2Len
                let perpDist = abs(vx * (-uy) + vy * ux)
                if perpDist < bestDist {
                    let proj = vx * ux + vy * uy
                    bestX = anchorPoint.x + proj * ux
                    bestY = anchorPoint.y + proj * uy
                }
            } else {
                return point
            }

            var out = point
            out.x = bestX
            out.y = bestY
            return out

        default:
            return point
        }
    }

    private static func wrapAngle(_ rad: Float) -> Float {
        var a = rad.truncatingRemainder(dividingBy: twoPi)
        if a > piF { a -= twoPi }
        if a <= -piF { a += twoPi }
        return a
    }
}
