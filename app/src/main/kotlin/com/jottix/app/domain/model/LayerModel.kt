package com.jottix.app.domain.model

import java.util.UUID

enum class LayerType {
    RASTER,
    GROUP,
    TEXT,
}

/**
 * Full pro layer model prepared for Phase 1 multi-layer editing and Phases 2–4
 * (Alpha Lock, Clipping Mask, Layer Mask, Groups, Reference layer, Text layer).
 */
data class LayerModel(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: LayerType = LayerType.RASTER,
    val parentGroupId: String? = null,
    val opacity: Float = 1f,
    val blendMode: BlendMode = BlendMode.NORMAL,
    val isVisible: Boolean = true,
    val isLocked: Boolean = false,
    val alphaLock: Boolean = false,
    val clippingMask: Boolean = false,
    val hasLayerMask: Boolean = false,
    val isReference: Boolean = false,
    val textContent: String? = null,
)
