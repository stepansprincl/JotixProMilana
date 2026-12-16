import Foundation

struct CurvePoint: Codable, Equatable, Hashable {
    var x: Float
    var y: Float
}

/// Smooth piecewise linear / monotone cubic Hermite (Fritsch-Carlson) pressure transfer curve.
struct PressureCurve: Codable, Equatable, Hashable {
    var points: [CurvePoint]

    init(points: [CurvePoint] = PressureCurve.defaultPoints) {
        self.points = points
    }

    func evaluate(_ t: Float) -> Float {
        let clampedT = min(max(t, 0), 1)
        if points.isEmpty { return clampedT }
        if points.count == 1 { return min(max(points[0].y, 0), 1) }

        if points.count == 2 {
            let p0 = points[0]
            let p1 = points[1]
            if p0.x == 0 && p0.y == 0 && p1.x == 1 && p1.y == 1 {
                return clampedT
            }
            let a = p0.x <= p1.x ? p0 : p1
            let b = p0.x <= p1.x ? p1 : p0
            let ax = min(max(a.x, 0), 1)
            let ay = min(max(a.y, 0), 1)
            let bx = min(max(b.x, 0), 1)
            let by = min(max(b.y, 0), 1)
            if clampedT <= ax { return ay }
            if clampedT >= bx { return by }
            let dx = bx - ax
            if dx < PressureCurve.epsilon { return min(max((ay + by) * 0.5, 0), 1) }
            let u = (clampedT - ax) / dx
            return min(max(ay + (by - ay) * u, 0), 1)
        }

        let sorted = PressureCurve.prepareControlPoints(points)
        let n = sorted.count
        if n == 1 { return sorted[0].y }
        if clampedT <= sorted[0].x { return sorted[0].y }
        if clampedT >= sorted[n - 1].x { return sorted[n - 1].y }
        if n == 2 {
            let dx = sorted[1].x - sorted[0].x
            if dx < PressureCurve.epsilon { return sorted[0].y }
            let u = (clampedT - sorted[0].x) / dx
            return min(max(sorted[0].y + (sorted[1].y - sorted[0].y) * u, 0), 1)
        }

        var dx = [Float](repeating: 0, count: n - 1)
        var delta = [Float](repeating: 0, count: n - 1)
        for i in 0..<(n - 1) {
            dx[i] = max(sorted[i + 1].x - sorted[i].x, PressureCurve.epsilon)
            delta[i] = (sorted[i + 1].y - sorted[i].y) / dx[i]
        }

        var m = [Float](repeating: 0, count: n)
        m[0] = delta[0]
        m[n - 1] = delta[n - 2]
        for i in 1..<(n - 1) {
            if delta[i - 1] * delta[i] <= 0 {
                m[i] = 0
            } else {
                m[i] = (delta[i - 1] + delta[i]) * 0.5
            }
        }

        for i in 0..<(n - 1) {
            if abs(delta[i]) < PressureCurve.epsilon {
                m[i] = 0
                m[i + 1] = 0
            } else {
                var alpha = m[i] / delta[i]
                var beta = m[i + 1] / delta[i]
                if alpha < 0 { m[i] = 0; alpha = 0 }
                if beta < 0 { m[i + 1] = 0; beta = 0 }
                let magSq = alpha * alpha + beta * beta
                if magSq > 9 {
                    let tau = 3.0 / sqrt(magSq)
                    m[i] = tau * alpha * delta[i]
                    m[i + 1] = tau * beta * delta[i]
                }
            }
        }

        var seg = n - 2
        for i in 0..<(n - 1) {
            if clampedT <= sorted[i + 1].x {
                seg = i
                break
            }
        }

        let h = dx[seg]
        let s = min(max((clampedT - sorted[seg].x) / h, 0), 1)
        let s2 = s * s
        let s3 = s2 * s

        let h00 = 2 * s3 - 3 * s2 + 1
        let h10 = s3 - 2 * s2 + s
        let h01 = -2 * s3 + 3 * s2
        let h11 = s3 - s2

        let y = h00 * sorted[seg].y +
            h10 * h * m[seg] +
            h01 * sorted[seg + 1].y +
            h11 * h * m[seg + 1]

        return min(max(y, 0), 1)
    }

    func normalized() -> PressureCurve {
        if points.isEmpty { return .linear }
        let cleaned = PressureCurve.prepareControlPoints(points)
        if cleaned.count < 2 { return .linear }
        return PressureCurve(points: cleaned)
    }

    func withUpdatedPoint(index: Int, newX: Float, newY: Float) -> PressureCurve {
        var current = normalized().points
        guard current.indices.contains(index) else { return PressureCurve(points: current) }
        let clampedY = min(max(newY, 0), 1)
        let clampedX: Float
        if index == 0 {
            clampedX = 0
        } else if index == current.count - 1 {
            clampedX = 1
        } else {
            let minX = min(current[index - 1].x + PressureCurve.minPointGap, 0.96)
            let maxX = max(current[index + 1].x - PressureCurve.minPointGap, minX)
            clampedX = min(max(newX, minX), maxX)
        }
        current[index] = CurvePoint(x: clampedX, y: clampedY)
        return PressureCurve(points: current)
    }

    func withAddedPoint(x: Float, y: Float, maxPoints: Int = PressureCurve.maxControlPoints) -> PressureCurve {
        let current = normalized().points
        if current.count >= maxPoints { return PressureCurve(points: current) }
        let cx = min(max(x, PressureCurve.minPointGap), 1 - PressureCurve.minPointGap)
        let cy = min(max(y, 0), 1)
        if current.contains(where: { abs($0.x - cx) < PressureCurve.minPointGap }) {
            return PressureCurve(points: current)
        }
        let updated = (current + [CurvePoint(x: cx, y: cy)]).sorted { $0.x < $1.x }
        return PressureCurve(points: updated)
    }

    func withRemovedPoint(index: Int) -> PressureCurve {
        let current = normalized().points
        if index <= 0 || index >= current.count - 1 || current.count <= 2 {
            return PressureCurve(points: current)
        }
        let updated = current.enumerated().compactMap { $0.offset == index ? nil : $0.element }
        return PressureCurve(points: updated)
    }

    private static func prepareControlPoints(_ raw: [CurvePoint]) -> [CurvePoint] {
        let clamped = raw
            .map { CurvePoint(x: min(max($0.x, 0), 1), y: min(max($0.y, 0), 1)) }
            .sorted { $0.x < $1.x }
        var deduped: [CurvePoint] = []
        deduped.reserveCapacity(clamped.count)
        for pt in clamped {
            if let last = deduped.last, abs(pt.x - last.x) < epsilon {
                deduped[deduped.count - 1] = pt
            } else {
                deduped.append(pt)
            }
        }
        return deduped
    }

    static let epsilon: Float = 1e-5
    static let minPointGap: Float = 0.04
    static let maxControlPoints = 6
    static let defaultPoints: [CurvePoint] = [CurvePoint(x: 0, y: 0), CurvePoint(x: 1, y: 1)]

    static let linear = PressureCurve(points: defaultPoints)
    static let soft = PressureCurve(points: [
        CurvePoint(x: 0, y: 0),
        CurvePoint(x: 0.28, y: 0.58),
        CurvePoint(x: 0.65, y: 0.88),
        CurvePoint(x: 1, y: 1),
    ])
    static let firm = PressureCurve(points: [
        CurvePoint(x: 0, y: 0),
        CurvePoint(x: 0.35, y: 0.14),
        CurvePoint(x: 0.72, y: 0.45),
        CurvePoint(x: 1, y: 1),
    ])
    static let sCurve = PressureCurve(points: [
        CurvePoint(x: 0, y: 0),
        CurvePoint(x: 0.25, y: 0.12),
        CurvePoint(x: 0.75, y: 0.88),
        CurvePoint(x: 1, y: 1),
    ])
}
