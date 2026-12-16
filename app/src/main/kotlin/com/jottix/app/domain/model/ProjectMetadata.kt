package com.jottix.app.domain.model

import java.util.UUID

data class ProjectMetadata(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val width: Int,
    val height: Int,
    val dpi: Int = 300,
    val backgroundColorArgb: Int = 0xFFFFFFFF.toInt(),
    val backgroundVisible: Boolean = true,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
    val layers: List<LayerModel>,
    val activeLayerId: String,
    val schemaVersion: Int = 1,
)

data class ProjectSummary(
    val metadata: ProjectMetadata,
    val thumbnailPath: String?,
    val archiveSizeBytes: Long,
)
