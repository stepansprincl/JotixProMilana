package com.jottix.app.ui.studio

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Grid4x4
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.PanoramaHorizontal
import androidx.compose.material.icons.rounded.PanoramaVertical
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material.icons.rounded.ViewQuilt
import androidx.compose.material.icons.rounded.Vignette
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jottix.app.R
import com.jottix.app.domain.guides.DrawingGuideConfig
import com.jottix.app.domain.guides.GuideMode
import com.jottix.app.domain.guides.NormalizedPoint
import kotlin.math.roundToInt

/**
 * Optional localized labels for [GuideSettingsPopover].
 */
data class GuideSettingsLabels(
    val modeNone: String = "Off",
    val modeGrid2D: String = "2D Grid",
    val modeSymVertical: String = "Vertical",
    val modeSymHorizontal: String = "Horizontal",
    val modeSymQuadrant: String = "Quadrant",
    val modeSymRadial: String = "Radial",
    val modePerspective1Pt: String = "1-Pt Persp",
    val modePerspective2Pt: String = "2-Pt Persp",
    val gridSpacing: String = "Grid Spacing",
    val radialSegments: String = "Radial Segments",
    val rotationalOnly: String = "Rotational Symmetry",
    val rotationalOnlyHint: String = "Disable kaleidoscope mirroring",
    val editHandles: String = "Edit Guide Handles",
    val doneEditingHandles: String = "Finish Editing Handles",
    val resetPositions: String = "Reset",
    val assistedDrawing: String = "Assisted Drawing",
    val assistedDrawingHint: String = "Snap strokes along Grid & Perspective guides",
)

private data class GuideModeChipSpec(
    val mode: GuideMode,
    val label: String,
    val icon: ImageVector,
)

/**
 * Sleek popover for configuring Drawing Guides, Symmetry, Perspective, Assisted Drawing,
 * QuickShape, and guide opacity.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuideSettingsPopover(
    config: DrawingGuideConfig,
    isEditingGuides: Boolean = false,
    onConfigChange: (DrawingGuideConfig) -> Unit,
    onToggleEditGuides: () -> Unit = {},
    onQuickShapeChanged: ((Boolean) -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    labels: GuideSettingsLabels = GuideSettingsLabels(),
    modifier: Modifier = Modifier,
) {
    val modeChips = listOf(
        GuideModeChipSpec(GuideMode.NONE, labels.modeNone, Icons.Rounded.Block),
        GuideModeChipSpec(GuideMode.GRID_2D, labels.modeGrid2D, Icons.Rounded.Grid4x4),
        GuideModeChipSpec(GuideMode.SYMMETRY_VERTICAL, labels.modeSymVertical, Icons.Rounded.PanoramaVertical),
        GuideModeChipSpec(GuideMode.SYMMETRY_HORIZONTAL, labels.modeSymHorizontal, Icons.Rounded.PanoramaHorizontal),
        GuideModeChipSpec(GuideMode.SYMMETRY_QUADRANT, labels.modeSymQuadrant, Icons.Rounded.ViewQuilt),
        GuideModeChipSpec(GuideMode.SYMMETRY_RADIAL, labels.modeSymRadial, Icons.Rounded.Radar),
        GuideModeChipSpec(GuideMode.PERSPECTIVE_1PT, labels.modePerspective1Pt, Icons.Rounded.Vignette),
        GuideModeChipSpec(GuideMode.PERSPECTIVE_2PT, labels.modePerspective2Pt, Icons.Rounded.ViewInAr),
    )

    Surface(
        modifier = modifier
            .width(322.dp)
            .heightIn(max = 580.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 10.dp,
        shadowElevation = 12.dp,
    ) {
        Column(
            modifier = Modifier
                .padding(14.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.guides_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                )
                if (onClose != null) {
                    IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.close),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // Mode selector chips
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                modeChips.forEach { chip ->
                    val selected = config.mode == chip.mode
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .border(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable {
                                onConfigChange(config.withMode(chip.mode).clamped())
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = chip.icon,
                                contentDescription = chip.label,
                                modifier = Modifier.size(15.dp),
                                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = chip.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            // Contextual parameters for active guide mode
            if (config.mode == GuideMode.GRID_2D) {
                GuideSliderRow(
                    label = labels.gridSpacing,
                    valueText = "${config.gridSpacingPx.roundToInt()} px",
                    value = config.gridSpacingPx,
                    range = 16f..256f,
                    onValueChange = { spacing ->
                        onConfigChange(config.copy(gridSpacingPx = spacing).clamped())
                    },
                )
            }

            if (config.mode == GuideMode.SYMMETRY_RADIAL) {
                GuideSliderRow(
                    label = labels.radialSegments,
                    valueText = "${config.radialSegments}",
                    value = config.radialSegments.toFloat(),
                    range = DrawingGuideConfig.MIN_RADIAL_SEGMENTS.toFloat()..DrawingGuideConfig.MAX_RADIAL_SEGMENTS.toFloat(),
                    steps = DrawingGuideConfig.MAX_RADIAL_SEGMENTS - DrawingGuideConfig.MIN_RADIAL_SEGMENTS - 1,
                    onValueChange = { v ->
                        onConfigChange(config.copy(radialSegments = v.roundToInt()).clamped())
                    },
                )
                GuideSwitchRow(
                    title = labels.rotationalOnly,
                    subtitle = labels.rotationalOnlyHint,
                    checked = config.radialRotationalOnly,
                    onCheckedChange = { rotOnly ->
                        onConfigChange(config.copy(radialRotationalOnly = rotOnly))
                    },
                )
            }

            if (config.isPerspectiveMode || config.isSymmetryMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        onClick = onToggleEditGuides,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenWith,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .size(16.dp),
                        )
                        Text(
                            text = if (isEditingGuides) labels.doneEditingHandles else labels.editHandles,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    IconButton(
                        onClick = {
                            val reset = when (config.mode) {
                                GuideMode.PERSPECTIVE_1PT -> config.copy(
                                    vanishingPoint1Norm = NormalizedPoint(0.5f, 0.5f),
                                )
                                GuideMode.PERSPECTIVE_2PT -> config.copy(
                                    vanishingPoint1Norm = NormalizedPoint(0.15f, 0.5f),
                                    vanishingPoint2Norm = NormalizedPoint(0.85f, 0.5f),
                                )
                                else -> config.copy(centerXNorm = 0.5f, centerYNorm = 0.5f)
                            }
                            onConfigChange(reset)
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = labels.resetPositions,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (config.mode != GuideMode.NONE) {
                GuideSliderRow(
                    label = stringResource(R.string.opacity),
                    valueText = "${(config.opacity * 100f).roundToInt()}%",
                    value = config.opacity,
                    range = 0.1f..1f,
                    onValueChange = { op ->
                        onConfigChange(config.copy(opacity = op).clamped())
                    },
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Assisted Drawing toggle (snapping on Grid & Perspective)
            GuideSwitchRow(
                title = labels.assistedDrawing,
                subtitle = labels.assistedDrawingHint,
                checked = config.assistedDrawing,
                enabled = config.isAssistableMode,
                onCheckedChange = { assisted ->
                    onConfigChange(config.copy(assistedDrawing = assisted))
                },
            )

            // QuickShape toggle
            GuideSwitchRow(
                title = stringResource(R.string.quick_shape_enabled),
                subtitle = stringResource(R.string.quick_shape_hint),
                checked = config.quickShapeEnabled,
                onCheckedChange = { enabled ->
                    onConfigChange(config.copy(quickShapeEnabled = enabled))
                    onQuickShapeChanged?.invoke(enabled)
                },
            )
        }
    }
}

@Composable
private fun GuideSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
            modifier = Modifier.height(26.dp),
        )
    }
}

@Composable
private fun GuideSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.5f),
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}
