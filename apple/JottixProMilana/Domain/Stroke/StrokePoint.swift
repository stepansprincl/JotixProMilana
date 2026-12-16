import Foundation

struct StrokePoint: Equatable {
    var x: Float
    var y: Float
    var pressure: Float = 1
    var tilt: Float = 0
    var orientation: Float = 0
    var timestampMs: Int64 = 0
}

struct BrushStamp: Equatable {
    var x: Float
    var y: Float
    var radiusPx: Float
    var alpha: Float
    var angleRad: Float
    var aspectRatio: Float
    var seed: Float
}
