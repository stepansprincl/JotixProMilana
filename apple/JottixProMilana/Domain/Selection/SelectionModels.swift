import Foundation

struct SelectionPoint: Codable, Equatable, Hashable {
    var x: Float
    var y: Float
}

enum SelectionMode: String, Codable, CaseIterable {
    case lasso
    case rectangle
    case ellipse
    case magicWand
}

struct SelectionState: Equatable {
    var isActive: Bool = false
    var mode: SelectionMode = .lasso
    var isInverted: Bool = false
    var boundsLeft: Int = 0
    var boundsTop: Int = 0
    var boundsRight: Int = 0
    var boundsBottom: Int = 0
    var outlinePoints: [SelectionPoint] = []
    var magicWandTolerance: Float = 0.15

    var boundsWidth: Int { max(boundsRight - boundsLeft, 0) }
    var boundsHeight: Int { max(boundsBottom - boundsTop, 0) }
    var hasValidBounds: Bool { isActive && boundsWidth > 0 && boundsHeight > 0 }

    static let empty = SelectionState()
}
