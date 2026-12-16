import Foundation

enum LayerType: String, Codable {
    case raster = "RASTER"
    case group = "GROUP"
    case text = "TEXT"
}

struct LayerModel: Codable, Equatable, Identifiable, Hashable {
    var id: String = UUID().uuidString
    var name: String
    var type: LayerType = .raster
    var parentGroupId: String? = nil
    var opacity: Float = 1
    var blendMode: JottixBlendMode = .normal
    var isVisible: Bool = true
    var isLocked: Bool = false
    var alphaLock: Bool = false
    var clippingMask: Bool = false
    var hasLayerMask: Bool = false
    var isReference: Bool = false
    var textContent: String? = nil
}
