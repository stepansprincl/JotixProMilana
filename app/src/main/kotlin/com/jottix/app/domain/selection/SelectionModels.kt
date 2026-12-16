package com.jottix.app.domain.selection

/**
 * Available interactive selection tools.
 */
enum class SelectionMode {
    LASSO,
    RECTANGLE,
    ELLIPSE,
    MAGIC_WAND,
}

/**
 * Immutable UI/domain snapshot of the active canvas selection.
 *
 * Coordinates for [boundsLeft], [boundsTop], [boundsRight], [boundsBottom] and [outlinePoints]
 * are in top-down canvas pixel space (`0..canvasWidth`, `0..canvasHeight`).
 */
data class SelectionState(
    val isActive: Boolean = false,
    val mode: SelectionMode = SelectionMode.LASSO,
    val isInverted: Boolean = false,
    val boundsLeft: Int = 0,
    val boundsTop: Int = 0,
    val boundsRight: Int = 0,
    val boundsBottom: Int = 0,
    val outlinePoints: List<Pair<Float, Float>> = emptyList(),
    val magicWandTolerance: Float = 0.15f,
) {
    val boundsWidth: Int
        get() = (boundsRight - boundsLeft).coerceAtLeast(0)

    val boundsHeight: Int
        get() = (boundsBottom - boundsTop).coerceAtLeast(0)

    val hasValidBounds: Boolean
        get() = isActive && boundsWidth > 0 && boundsHeight > 0

    companion object {
        val EMPTY = SelectionState()
    }
}
