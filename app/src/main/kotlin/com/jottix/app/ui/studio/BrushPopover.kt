package com.jottix.app.ui.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jottix.app.R
import com.jottix.app.domain.model.BrushCategory
import com.jottix.app.domain.model.BrushConfig
import com.jottix.app.domain.model.BrushTipType
import com.jottix.app.domain.model.PressureCurve
import com.jottix.app.domain.stroke.StrokePoint
import com.jottix.app.domain.stroke.StrokeSmoother
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

enum class BrushPopoverMode {
    BRUSH,
    ERASER,
    SMUDGE,
}

private enum class BrushStudioTab(val label: String) {
    BASIC("Basic"),
    DYNAMICS("Dynamics"),
    TEXTURE_TIP("Texture / Tip"),
}

private val DrawingCategoryFilters: List<Pair<BrushCategory?, String>> = listOf(
    null to "All",
    BrushCategory.SKETCHING to "Sketch",
    BrushCategory.INKING to "Ink",
    BrushCategory.CALLIGRAPHY to "Callig",
    BrushCategory.PAINTING to "Paint",
    BrushCategory.AIRBRUSH to "Airbrush",
)

private val SmudgeBackdropPalette = listOf(
    Color(0xFFE63946),
    Color(0xFFF4A261),
    Color(0xFFE9C46A),
    Color(0xFF2A9D8F),
    Color(0xFF3A86FF),
    Color(0xFF8338EC),
)

@Composable
fun BrushPopover(
    brushes: List<BrushConfig>,
    activeBrush: BrushConfig,
    mode: BrushPopoverMode,
    onSelectBrush: (String) -> Unit,
    onUpdateBrush: ((BrushConfig) -> BrushConfig) -> Unit,
    onResetBrush: () -> Unit,
    onDuplicateBrush: (String) -> Unit = {},
    onDeleteBrush: (String) -> Unit = {},
    previewColorArgb: Int = 0xFF1A1C20.toInt(),
    modifier: Modifier = Modifier,
) {
    var selectedCategory by remember { mutableStateOf<BrushCategory?>(null) }
    var activeTab by remember { mutableStateOf(BrushStudioTab.BASIC) }

    LaunchedEffect(mode) {
        selectedCategory = null
    }

    val modeBrushes = remember(brushes, mode) {
        when (mode) {
            BrushPopoverMode.BRUSH -> brushes.filter { !it.isEraser && !it.isSmudge }
            BrushPopoverMode.ERASER -> brushes.filter { it.isEraser }
            BrushPopoverMode.SMUDGE -> brushes.filter { it.isSmudge }
        }
    }

    val visibleBrushes = remember(modeBrushes, mode, selectedCategory) {
        if (mode == BrushPopoverMode.BRUSH && selectedCategory != null) {
            modeBrushes.filter { it.category == selectedCategory }
        } else {
            modeBrushes
        }
    }

    Surface(
        modifier = modifier
            .widthIn(min = 340.dp, max = 660.dp)
            .fillMaxWidth(0.96f)
            .heightIn(max = 580.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 10.dp,
        shadowElevation = 14.dp,
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Header row with title and Duplicate / Delete / Reset actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = when (mode) {
                            BrushPopoverMode.BRUSH -> stringResource(R.string.brush_library)
                            BrushPopoverMode.ERASER -> stringResource(R.string.eraser_library)
                            BrushPopoverMode.SMUDGE -> "Smudge"
                        },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        text = activeBrush.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onDuplicateBrush(activeBrush.id) },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.duplicate),
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    if (activeBrush.isCustom) {
                        IconButton(
                            onClick = { onDeleteBrush(activeBrush.id) },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.delete),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    } else {
                        IconButton(
                            onClick = onResetBrush,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RestartAlt,
                                contentDescription = stringResource(R.string.reset_brush),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Left column: Category filter tabs (for drawing brushes) + preset library
                Column(
                    modifier = Modifier
                        .weight(0.9f)
                        .heightIn(max = 490.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (mode == BrushPopoverMode.BRUSH) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for ((category, label) in DrawingCategoryFilters) {
                                val selected = selectedCategory == category
                                StudioFilterChip(
                                    label = label,
                                    selected = selected,
                                    onClick = { selectedCategory = category },
                                )
                            }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(visibleBrushes, key = { it.id }) { brush ->
                            BrushPresetCard(
                                brush = brush,
                                selected = brush.id == activeBrush.id,
                                onClick = { onSelectBrush(brush.id) },
                            )
                        }
                    }
                }

                // Right column: Live Scratch Pad + Basic / Dynamics / Texture-Tip Studio Tabs
                Column(
                    modifier = Modifier
                        .weight(1.25f)
                        .heightIn(max = 490.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BrushScratchPad(
                        brush = activeBrush,
                        mode = mode,
                        previewColorArgb = previewColorArgb,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(100.dp),
                    )

                    // Segmented tab selector
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (tab in BrushStudioTab.entries) {
                            val selected = activeTab == tab
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { activeTab = tab },
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    Color.Transparent
                                },
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = tab.label,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        ),
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    // Active tab parameter controls
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        when (activeTab) {
                            BrushStudioTab.BASIC -> BasicTabContent(
                                brush = activeBrush,
                                isSmudge = mode == BrushPopoverMode.SMUDGE || activeBrush.isSmudge,
                                onUpdateBrush = onUpdateBrush,
                            )

                            BrushStudioTab.DYNAMICS -> DynamicsTabContent(
                                brush = activeBrush,
                                onUpdateBrush = onUpdateBrush,
                            )

                            BrushStudioTab.TEXTURE_TIP -> TextureTipTabContent(
                                brush = activeBrush,
                                onUpdateBrush = onUpdateBrush,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Deprecated("Use BrushPopover with mode: BrushPopoverMode")
@Composable
fun BrushPopover(
    brushes: List<BrushConfig>,
    activeBrush: BrushConfig,
    showingErasers: Boolean,
    onSelectBrush: (String) -> Unit,
    onUpdateBrush: ((BrushConfig) -> BrushConfig) -> Unit,
    onResetBrush: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BrushPopover(
        brushes = brushes,
        activeBrush = activeBrush,
        mode = if (showingErasers) BrushPopoverMode.ERASER else BrushPopoverMode.BRUSH,
        onSelectBrush = onSelectBrush,
        onUpdateBrush = onUpdateBrush,
        onResetBrush = onResetBrush,
        modifier = modifier,
    )
}

@Composable
private fun BasicTabContent(
    brush: BrushConfig,
    isSmudge: Boolean,
    onUpdateBrush: ((BrushConfig) -> BrushConfig) -> Unit,
) {
    BrushSliderRow(
        label = stringResource(R.string.brush_size),
        valueText = "${brush.sizePx.roundToInt()} px",
        value = brush.sizePx,
        range = brush.minSizePx..brush.maxSizePx,
        onChange = { v -> onUpdateBrush { it.copy(sizePx = v) } },
    )
    BrushSliderRow(
        label = stringResource(R.string.opacity),
        valueText = "${(brush.opacity * 100).roundToInt()}%",
        value = brush.opacity,
        range = 0.01f..1f,
        onChange = { v -> onUpdateBrush { it.copy(opacity = v) } },
    )
    BrushSliderRow(
        label = stringResource(R.string.brush_flow),
        valueText = "${(brush.flow * 100).roundToInt()}%",
        value = brush.flow,
        range = 0.02f..1f,
        onChange = { v -> onUpdateBrush { it.copy(flow = v) } },
    )
    BrushSliderRow(
        label = stringResource(R.string.brush_hardness),
        valueText = "${(brush.hardness * 100).roundToInt()}%",
        value = brush.hardness,
        range = 0f..1f,
        onChange = { v -> onUpdateBrush { it.copy(hardness = v) } },
    )
    BrushSliderRow(
        label = stringResource(R.string.brush_spacing),
        valueText = "${(brush.spacing * 100).roundToInt()}%",
        value = brush.spacing,
        range = 0.03f..0.8f,
        onChange = { v -> onUpdateBrush { it.copy(spacing = v) } },
    )
    BrushSliderRow(
        label = stringResource(R.string.brush_streamline),
        valueText = "${(brush.streamLine * 100).roundToInt()}%",
        value = brush.streamLine,
        range = 0f..0.92f,
        onChange = { v -> onUpdateBrush { it.copy(streamLine = v) } },
    )
    if (isSmudge) {
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 2.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        )
        BrushSliderRow(
            label = "Smudge Strength",
            valueText = "${(brush.smudgeStrength * 100).roundToInt()}%",
            value = brush.smudgeStrength,
            range = 0.05f..1f,
            onChange = { v -> onUpdateBrush { it.copy(smudgeStrength = v) } },
        )
        BrushSliderRow(
            label = "Smudge Pull",
            valueText = "${(brush.smudgePull * 100).roundToInt()}%",
            value = brush.smudgePull,
            range = 0.05f..1f,
            onChange = { v -> onUpdateBrush { it.copy(smudgePull = v) } },
        )
    }
}

@Composable
private fun DynamicsTabContent(
    brush: BrushConfig,
    onUpdateBrush: ((BrushConfig) -> BrushConfig) -> Unit,
) {
    BrushSliderRow(
        label = stringResource(R.string.brush_pressure_size),
        valueText = "${(brush.pressureSizeSensitivity * 100).roundToInt()}%",
        value = brush.pressureSizeSensitivity,
        range = 0f..1f,
        onChange = { v -> onUpdateBrush { it.copy(pressureSizeSensitivity = v) } },
    )
    PressureCurveEditor(
        title = "Size Curve",
        curve = brush.pressureSizeCurve,
        onCurveChange = { updated -> onUpdateBrush { it.copy(pressureSizeCurve = updated) } },
    )

    Spacer(Modifier.height(4.dp))

    BrushSliderRow(
        label = stringResource(R.string.brush_pressure_opacity),
        valueText = "${(brush.pressureOpacitySensitivity * 100).roundToInt()}%",
        value = brush.pressureOpacitySensitivity,
        range = 0f..1f,
        onChange = { v -> onUpdateBrush { it.copy(pressureOpacitySensitivity = v) } },
    )
    PressureCurveEditor(
        title = "Opacity Curve",
        curve = brush.pressureOpacityCurve,
        onCurveChange = { updated -> onUpdateBrush { it.copy(pressureOpacityCurve = updated) } },
    )

    Text(
        text = "Tap curve to add point • Drag to shape • Double-tap point to remove",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
    )

    HorizontalDivider(
        modifier = Modifier.padding(vertical = 2.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
    )

    BrushSliderRow(
        label = stringResource(R.string.brush_tilt_shading),
        valueText = "${(brush.tiltSizeSensitivity * 100).roundToInt()}%",
        value = brush.tiltSizeSensitivity,
        range = 0f..1f,
        onChange = { v -> onUpdateBrush { it.copy(tiltSizeSensitivity = v) } },
    )
    BrushSliderRow(
        label = "Taper Start",
        valueText = "${(brush.taperStart * 100).roundToInt()}%",
        value = brush.taperStart,
        range = 0f..1f,
        onChange = { v -> onUpdateBrush { it.copy(taperStart = v) } },
    )
    BrushSliderRow(
        label = "Taper End",
        valueText = "${(brush.taperEnd * 100).roundToInt()}%",
        value = brush.taperEnd,
        range = 0f..1f,
        onChange = { v -> onUpdateBrush { it.copy(taperEnd = v) } },
    )
    BrushSliderRow(
        label = "Scatter",
        valueText = "${(brush.scatter * 100).roundToInt()}%",
        value = brush.scatter,
        range = 0f..1f,
        onChange = { v -> onUpdateBrush { it.copy(scatter = v) } },
    )
}

@Composable
private fun TextureTipTabContent(
    brush: BrushConfig,
    onUpdateBrush: ((BrushConfig) -> BrushConfig) -> Unit,
) {
    Text(
        text = "Tip Shape",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (tip in BrushTipType.entries) {
            TipTypeOptionCard(
                tipType = tip,
                selected = brush.tipType == tip,
                onClick = { onUpdateBrush { it.copy(tipType = tip) } },
            )
        }
    }

    Spacer(Modifier.height(2.dp))

    BrushSliderRow(
        label = stringResource(R.string.brush_grain),
        valueText = "${(brush.grainStrength * 100).roundToInt()}%",
        value = brush.grainStrength,
        range = 0f..1f,
        onChange = { v -> onUpdateBrush { it.copy(grainStrength = v) } },
    )
    BrushSliderRow(
        label = "Grain Scale",
        valueText = String.format(Locale.US, "%.2fx", brush.grainScale),
        value = brush.grainScale,
        range = 0.25f..4.0f,
        onChange = { v -> onUpdateBrush { it.copy(grainScale = v) } },
    )
    BrushSliderRow(
        label = "Aspect Ratio",
        valueText = "${(brush.aspectRatio * 100).roundToInt()}%",
        value = brush.aspectRatio,
        range = 0.1f..1f,
        onChange = { v -> onUpdateBrush { it.copy(aspectRatio = v) } },
    )
    BrushSliderRow(
        label = "Angle",
        valueText = "${brush.angleDegrees.roundToInt()}°",
        value = brush.angleDegrees,
        range = 0f..360f,
        onChange = { v -> onUpdateBrush { it.copy(angleDegrees = v) } },
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Follow Stroke",
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Rotate tip automatically along stroke direction",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = brush.followStrokeAngle,
            onCheckedChange = { checked -> onUpdateBrush { it.copy(followStrokeAngle = checked) } },
        )
    }
}

@Composable
private fun PressureCurveEditor(
    title: String,
    curve: PressureCurve,
    onCurveChange: (PressureCurve) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestCurve by rememberUpdatedState(curve.normalized())
    val latestOnChange by rememberUpdatedState(onCurveChange)
    var activePointIndex by remember { mutableIntStateOf(-1) }
    var lastTapPointIndex by remember { mutableIntStateOf(-1) }
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }

    val density = LocalDensity.current
    val hitRadiusPx = with(density) { 26.dp.toPx() }
    val padPx = with(density) { 10.dp.toPx() }

    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val bgColor = MaterialTheme.colorScheme.surfaceContainerLowest

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val presets = remember {
                    listOf(
                        "Linear" to PressureCurve.LINEAR,
                        "Soft" to PressureCurve.SOFT,
                        "Firm" to PressureCurve.FIRM,
                        "S-Curve" to PressureCurve.S_CURVE,
                    )
                }
                for ((label, preset) in presets) {
                    val isMatch = curve.normalized() == preset
                    StudioMiniPresetChip(
                        label = label,
                        selected = isMatch,
                        onClick = { onCurveChange(preset) },
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(bgColor)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                .pointerInput(hitRadiusPx, padPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()

                        val innerW = (size.width - padPx * 2f).coerceAtLeast(1f)
                        val innerH = (size.height - padPx * 2f).coerceAtLeast(1f)
                        fun toNorm(pos: Offset): Pair<Float, Float> {
                            val nx = ((pos.x - padPx) / innerW).coerceIn(0f, 1f)
                            val ny = (1f - (pos.y - padPx) / innerH).coerceIn(0f, 1f)
                            return nx to ny
                        }

                        var workingCurve = latestCurve
                        val pts = workingCurve.points

                        // Find nearest control point within generous finger/stylus hit radius
                        var hitIdx = -1
                        var bestDist = hitRadiusPx
                        for (i in pts.indices) {
                            val cx = padPx + pts[i].x * innerW
                            val cy = padPx + (1f - pts[i].y) * innerH
                            val dist = hypot(down.position.x - cx, down.position.y - cy)
                            if (dist < bestDist) {
                                bestDist = dist
                                hitIdx = i
                            }
                        }

                        val nowMs = down.uptimeMillis
                        if (hitIdx in 1 until pts.lastIndex &&
                            hitIdx == lastTapPointIndex &&
                            (nowMs - lastTapTimeMs) <= 340L
                        ) {
                            // Double-tap removes interior control point
                            val removed = workingCurve.withRemovedPoint(hitIdx)
                            latestOnChange(removed)
                            activePointIndex = -1
                            lastTapPointIndex = -1
                            lastTapTimeMs = 0L
                            // Consume remaining events of this gesture
                            while (true) {
                                val ev = awaitPointerEvent()
                                ev.changes.forEach { it.consume() }
                                if (ev.changes.none { it.pressed }) break
                            }
                            return@awaitEachGesture
                        }

                        if (hitIdx >= 0) {
                            activePointIndex = hitIdx
                            lastTapPointIndex = hitIdx
                            lastTapTimeMs = nowMs
                        } else {
                            // Tap away from existing point -> add new interior point and drag it
                            val (nx, ny) = toNorm(down.position)
                            val added = workingCurve.withAddedPoint(nx, ny)
                            if (added.points.size > workingCurve.points.size) {
                                workingCurve = added
                                latestOnChange(workingCurve)
                                val newIdx = workingCurve.points.indices.minByOrNull {
                                    hypot(workingCurve.points[it].x - nx, workingCurve.points[it].y - ny)
                                } ?: -1
                                activePointIndex = newIdx
                                lastTapPointIndex = -1
                                lastTapTimeMs = 0L
                            } else {
                                activePointIndex = -1
                            }
                        }

                        var moved = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val delta = change.position - change.previousPosition
                            if (hypot(delta.x, delta.y) > 1.5f) {
                                moved = true
                                lastTapPointIndex = -1
                            }
                            if (activePointIndex >= 0 && moved) {
                                val (nx, ny) = toNorm(change.position)
                                workingCurve = workingCurve.withUpdatedPoint(activePointIndex, nx, ny)
                                latestOnChange(workingCurve)
                            }
                            change.consume()
                        }
                        activePointIndex = -1
                    }
                },
        ) {
            val normalized = curve.normalized()
            Canvas(modifier = Modifier.fillMaxSize()) {
                val innerW = (size.width - padPx * 2f).coerceAtLeast(1f)
                val innerH = (size.height - padPx * 2f).coerceAtLeast(1f)
                fun toScreen(nx: Float, ny: Float): Offset =
                    Offset(padPx + nx * innerW, padPx + (1f - ny) * innerH)

                // 4x4 guide grid
                for (step in 1..3) {
                    val f = step / 4f
                    val gx = padPx + f * innerW
                    val gy = padPx + f * innerH
                    drawLine(gridColor, Offset(gx, padPx), Offset(gx, padPx + innerH), strokeWidth = 1f)
                    drawLine(gridColor, Offset(padPx, gy), Offset(padPx + innerW, gy), strokeWidth = 1f)
                }

                // Faint linear diagonal reference
                drawLine(
                    color = gridColor.copy(alpha = 0.7f),
                    start = toScreen(0f, 0f),
                    end = toScreen(1f, 1f),
                    strokeWidth = 1.2f,
                )

                // Sample smooth curve path + fill under curve
                val samples = 48
                val curvePath = Path()
                val fillPath = Path()
                for (i in 0..samples) {
                    val t = i.toFloat() / samples
                    val y = normalized.evaluate(t)
                    val pt = toScreen(t, y)
                    if (i == 0) {
                        curvePath.moveTo(pt.x, pt.y)
                        fillPath.moveTo(pt.x, padPx + innerH)
                        fillPath.lineTo(pt.x, pt.y)
                    } else {
                        curvePath.lineTo(pt.x, pt.y)
                        fillPath.lineTo(pt.x, pt.y)
                    }
                }
                fillPath.lineTo(padPx + innerW, padPx + innerH)
                fillPath.close()

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            primaryColor.copy(alpha = 0.22f),
                            primaryColor.copy(alpha = 0.03f),
                        ),
                        startY = padPx,
                        endY = padPx + innerH,
                    ),
                )
                drawPath(
                    path = curvePath,
                    color = primaryColor,
                    style = Stroke(width = 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                // Draw control handles
                normalized.points.forEachIndexed { idx, cp ->
                    val center = toScreen(cp.x, cp.y)
                    val isActive = idx == activePointIndex
                    if (isActive) {
                        drawCircle(
                            color = primaryColor.copy(alpha = 0.24f),
                            radius = 12.dp.toPx(),
                            center = center,
                        )
                    }
                    drawCircle(
                        color = bgColor,
                        radius = if (isActive) 6.5.dp.toPx() else 5.2.dp.toPx(),
                        center = center,
                    )
                    drawCircle(
                        color = if (isActive || idx in 1 until normalized.points.lastIndex) {
                            primaryColor
                        } else {
                            onSurfaceColor
                        },
                        radius = if (isActive) 6.5.dp.toPx() else 5.2.dp.toPx(),
                        center = center,
                        style = Stroke(width = if (isActive) 2.6f else 2f),
                    )
                }
            }

            // Live coordinate badge while dragging a control point
            val activePt = normalized.points.getOrNull(activePointIndex)
            if (activePt != null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f),
                ) {
                    Text(
                        text = "${(activePt.x * 100).roundToInt()}% → ${(activePt.y * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

private data class ScratchStampVisual(
    val x: Float,
    val y: Float,
    val radiusPx: Float,
    val alpha: Float,
    val angleRad: Float,
    val aspectRatio: Float,
    val seed: Float,
    val color: Color,
)

private class ScratchStrokeRecord(
    val tipType: BrushTipType,
    val hardness: Float,
    val opacity: Float,
    val grainStrength: Float,
    val grainScale: Float,
    val isEraser: Boolean,
    val isSmudge: Boolean,
    val stamps: ArrayList<ScratchStampVisual> = ArrayList(),
)

@Composable
private fun BrushScratchPad(
    brush: BrushConfig,
    mode: BrushPopoverMode,
    previewColorArgb: Int,
    modifier: Modifier = Modifier,
) {
    val strokes = remember { ArrayList<ScratchStrokeRecord>() }
    var redrawTick by remember { mutableIntStateOf(0) }
    var hasStrokes by remember { mutableStateOf(false) }

    val latestBrush by rememberUpdatedState(brush)
    val latestMode by rememberUpdatedState(mode)
    val latestColorArgb by rememberUpdatedState(previewColorArgb)

    LaunchedEffect(mode) {
        strokes.clear()
        hasStrokes = false
        redrawTick++
    }

    val drawColor = remember(previewColorArgb) {
        Color(previewColorArgb or 0xFF000000.toInt())
    }
    val useDarkPaper = mode == BrushPopoverMode.BRUSH && drawColor.luminance() > 0.78f
    val paperBg = when {
        mode == BrushPopoverMode.SMUDGE -> Color(0xFFF3F1EC)
        mode == BrushPopoverMode.ERASER -> Color(0xFFF6F5F1)
        useDarkPaper -> Color(0xFF1F2229)
        else -> Color(0xFFFAF9F6)
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(paperBg)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()

                    val activeCfg = latestBrush
                    val activeMode = latestMode
                    val isEraserStroke = activeMode == BrushPopoverMode.ERASER || activeCfg.isEraser
                    val isSmudgeStroke = activeMode == BrushPopoverMode.SMUDGE || activeCfg.isSmudge

                    val scaledBrush = activeCfg.copy(
                        sizePx = (activeCfg.sizePx * 0.42f).coerceIn(3f, 54f),
                        minSizePx = 1f,
                        maxSizePx = 60f,
                    )
                    val smoother = StrokeSmoother(scaledBrush)

                    val strokeBaseColor = when {
                        isEraserStroke -> Color(0xFFF6F5F1)
                        isSmudgeStroke -> sampleSmudgeBackdropColor(
                            x = down.position.x,
                            width = size.width.toFloat().coerceAtLeast(1f),
                        )
                        else -> Color(latestColorArgb or 0xFF000000.toInt())
                    }
                    var carrySmudgeColor = strokeBaseColor

                    val record = ScratchStrokeRecord(
                        tipType = activeCfg.tipType,
                        hardness = activeCfg.hardness,
                        opacity = activeCfg.opacity,
                        grainStrength = activeCfg.grainStrength,
                        grainScale = activeCfg.grainScale,
                        isEraser = isEraserStroke,
                        isSmudge = isSmudgeStroke,
                    )
                    strokes.add(record)
                    hasStrokes = true
                    while (strokes.size > 24 || (strokes.size > 1 && strokes.sumOf { it.stamps.size } > 4000)) {
                        strokes.removeAt(0)
                    }

                    fun resolvePressure(rawPressure: Float, type: PointerType, speedPxPerMs: Float): Float {
                        if (type == PointerType.Stylus) {
                            return rawPressure.coerceIn(0.05f, 1f)
                        }
                        if (rawPressure in 0.02f..0.98f) {
                            return rawPressure
                        }
                        // Gentle velocity response for touch/mouse so pressure curves can be tested without stylus
                        return (0.85f - speedPxPerMs * 0.35f).coerceIn(0.22f, 0.92f)
                    }

                    fun appendStamps(generated: List<com.jottix.app.domain.stroke.BrushStamp>) {
                        val widthF = size.width.toFloat().coerceAtLeast(1f)
                        for (st in generated) {
                            val stampColor = if (isSmudgeStroke) {
                                val under = sampleSmudgeBackdropColor(st.x, widthF)
                                val keepRatio = (0.25f + activeCfg.smudgePull * 0.7f).coerceIn(0.25f, 0.96f)
                                carrySmudgeColor = lerp(under, carrySmudgeColor, keepRatio)
                                carrySmudgeColor
                            } else {
                                strokeBaseColor
                            }
                            val alphaMultiplier = if (isSmudgeStroke) {
                                activeCfg.smudgeStrength.coerceIn(0.15f, 1f)
                            } else {
                                1f
                            }
                            record.stamps.add(
                                ScratchStampVisual(
                                    x = st.x,
                                    y = st.y,
                                    radiusPx = st.radiusPx,
                                    alpha = (st.alpha * alphaMultiplier).coerceIn(0.02f, 1f),
                                    angleRad = st.angleRad,
                                    aspectRatio = st.aspectRatio,
                                    seed = st.seed,
                                    color = stampColor,
                                )
                            )
                        }
                        if (generated.isNotEmpty()) {
                            redrawTick++
                        }
                    }

                    var lastPos = down.position
                    var lastTimeMs = down.uptimeMillis
                    val initialPressure = resolvePressure(down.pressure, down.type, 0f)
                    appendStamps(
                        smoother.begin(
                            StrokePoint(
                                x = down.position.x,
                                y = down.position.y,
                                pressure = initialPressure,
                                timestampMs = down.uptimeMillis,
                            )
                        )
                    )

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            val dt = (change.uptimeMillis - lastTimeMs).coerceAtLeast(1L)
                            val speed = hypot(change.position.x - lastPos.x, change.position.y - lastPos.y) / dt
                            val p = resolvePressure(change.pressure, change.type, speed)
                            appendStamps(
                                smoother.end(
                                    StrokePoint(
                                        x = change.position.x,
                                        y = change.position.y,
                                        pressure = p,
                                        timestampMs = change.uptimeMillis,
                                    )
                                )
                            )
                            change.consume()
                            break
                        }

                        val dt = (change.uptimeMillis - lastTimeMs).coerceAtLeast(1L)
                        val speed = hypot(change.position.x - lastPos.x, change.position.y - lastPos.y) / dt
                        val p = resolvePressure(change.pressure, change.type, speed)
                        appendStamps(
                            smoother.addPoint(
                                StrokePoint(
                                    x = change.position.x,
                                    y = change.position.y,
                                    pressure = p,
                                    timestampMs = change.uptimeMillis,
                                )
                            )
                        )
                        lastPos = change.position
                        lastTimeMs = change.uptimeMillis
                        change.consume()
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Read tick so Compose redraws live on every stroke stamp
            val tick = redrawTick
            if (tick < 0) return@Canvas

            // Mode-specific backdrop so Smudge & Eraser behavior is immediately visible
            if (mode == BrushPopoverMode.SMUDGE) {
                val stripeW = size.width / SmudgeBackdropPalette.size
                SmudgeBackdropPalette.forEachIndexed { i, col ->
                    drawRect(
                        color = col.copy(alpha = 0.78f),
                        topLeft = Offset(i * stripeW, 0f),
                        size = Size(stripeW + 1f, size.height),
                    )
                }
            } else if (mode == BrushPopoverMode.ERASER) {
                val bandColor = Color(0xFF3A86FF).copy(alpha = 0.28f)
                for (i in 0..8) {
                    val x = i * (size.width / 7f) - 24f
                    drawLine(
                        color = bandColor,
                        start = Offset(x, size.height),
                        end = Offset(x + 48f, 0f),
                        strokeWidth = 14f,
                    )
                }
            }

            // Render live strokes
            for (stroke in strokes) {
                val baseOpacity = stroke.opacity.coerceIn(0.05f, 1f)
                for (st in stroke.stamps) {
                    val effectiveAlpha = (st.alpha * baseOpacity).coerceIn(0.02f, 1f)
                    val radius = st.radiusPx.coerceAtLeast(1f)
                    val deg = (st.angleRad * 180.0 / PI).toFloat()

                    withTransform({
                        translate(st.x, st.y)
                        rotate(deg, pivot = Offset.Zero)
                        scale(1f, st.aspectRatio.coerceIn(0.12f, 1f), pivot = Offset.Zero)
                    }) {
                        when {
                            stroke.tipType == BrushTipType.SOFT_AIRBRUSH || stroke.hardness < 0.3f -> {
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            st.color.copy(alpha = effectiveAlpha),
                                            st.color.copy(alpha = effectiveAlpha * (0.25f + stroke.hardness * 0.5f)),
                                            Color.Transparent,
                                        ),
                                        center = Offset.Zero,
                                        radius = radius * 1.15f,
                                    ),
                                    radius = radius * 1.15f,
                                    center = Offset.Zero,
                                )
                            }

                            stroke.tipType == BrushTipType.BRISTLE -> {
                                val strands = 5
                                for (k in 0 until strands) {
                                    val frac = (k.toFloat() / (strands - 1)) * 2f - 1f
                                    val jitter = (fract(sin((st.seed + k) * 31.7f) * 43758.5f) - 0.5f) * 0.35f
                                    val strandR = (radius * (0.34f + 0.14f / stroke.grainScale.coerceAtLeast(0.5f)))
                                        .coerceAtLeast(1f)
                                    drawCircle(
                                        color = st.color.copy(alpha = (effectiveAlpha * 0.75f).coerceIn(0.03f, 1f)),
                                        radius = strandR,
                                        center = Offset(jitter * radius * 0.5f, frac * radius * 0.72f),
                                    )
                                }
                            }

                            stroke.tipType == BrushTipType.FLAT_CHISEL -> {
                                drawRoundRect(
                                    color = st.color.copy(alpha = effectiveAlpha),
                                    topLeft = Offset(-radius, -radius),
                                    size = Size(radius * 2f, radius * 2f),
                                    cornerRadius = CornerRadius(radius * 0.25f, radius * 0.25f),
                                )
                            }

                            else -> {
                                // ROUND & PENCIL_GRAIN
                                val grainMod = if (stroke.grainStrength > 0.05f || stroke.tipType == BrushTipType.PENCIL_GRAIN) {
                                    val gNoise = fract(
                                        sin((st.x * 0.13f * stroke.grainScale) + (st.y * 0.19f * stroke.grainScale) + st.seed * 7f) *
                                            12731.7f
                                    )
                                    val strength = if (stroke.tipType == BrushTipType.PENCIL_GRAIN) {
                                        stroke.grainStrength.coerceAtLeast(0.35f)
                                    } else {
                                        stroke.grainStrength
                                    }
                                    (1f - strength * 0.65f * gNoise).coerceIn(0.2f, 1f)
                                } else {
                                    1f
                                }

                                if (stroke.hardness < 0.85f) {
                                    drawCircle(
                                        color = st.color.copy(alpha = effectiveAlpha * grainMod * 0.35f),
                                        radius = radius * 1.12f,
                                        center = Offset.Zero,
                                    )
                                }
                                drawCircle(
                                    color = st.color.copy(alpha = (effectiveAlpha * grainMod).coerceIn(0.02f, 1f)),
                                    radius = radius,
                                    center = Offset.Zero,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!hasStrokes) {
            val hintColor = when {
                mode == BrushPopoverMode.SMUDGE -> Color.White.copy(alpha = 0.92f)
                useDarkPaper -> Color.White.copy(alpha = 0.6f)
                else -> Color(0xFF4A4E57).copy(alpha = 0.65f)
            }
            Text(
                text = when (mode) {
                    BrushPopoverMode.SMUDGE -> "Drag to test smudge"
                    BrushPopoverMode.ERASER -> "Draw to test eraser"
                    BrushPopoverMode.BRUSH -> "Draw here to test brush & curve"
                },
                style = MaterialTheme.typography.labelSmall,
                color = hintColor,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(
                        color = if (mode == BrushPopoverMode.SMUDGE) Color.Black.copy(alpha = 0.32f) else Color.Transparent,
                        shape = RoundedCornerShape(6.dp),
                    )
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }

        // Clear Scratch Pad button
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .clip(CircleShape)
                .clickable {
                    strokes.clear()
                    hasStrokes = false
                    redrawTick++
                },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
            tonalElevation = 2.dp,
        ) {
            Icon(
                imageVector = Icons.Rounded.CleaningServices,
                contentDescription = "Clear scratch pad",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(5.dp)
                    .size(15.dp),
            )
        }
    }
}

private fun sampleSmudgeBackdropColor(x: Float, width: Float): Color {
    val norm = (x / width).coerceIn(0f, 0.999f)
    val scaled = norm * SmudgeBackdropPalette.size
    val idx = scaled.toInt().coerceIn(0, SmudgeBackdropPalette.lastIndex)
    return SmudgeBackdropPalette[idx]
}

@Composable
private fun StudioFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun StudioMiniPresetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(6.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun TipTypeOptionCard(
    tipType: BrushTipType,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val fg = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Canvas(modifier = Modifier.size(22.dp)) {
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                val r = size.minDimension * 0.38f
                when (tipType) {
                    BrushTipType.ROUND -> {
                        drawCircle(color = fg, radius = r, center = center)
                    }
                    BrushTipType.PENCIL_GRAIN -> {
                        drawCircle(color = fg.copy(alpha = 0.55f), radius = r, center = center)
                        for (i in 0 until 7) {
                            val a = i * (2f * PI.toFloat() / 7f)
                            drawCircle(
                                color = fg,
                                radius = 1.6f,
                                center = Offset(center.x + cos(a) * r * 0.55f, center.y + sin(a) * r * 0.55f),
                            )
                        }
                    }
                    BrushTipType.FLAT_CHISEL -> {
                        withTransform({
                            translate(center.x, center.y)
                            rotate(-32f, Offset.Zero)
                        }) {
                            drawRoundRect(
                                color = fg,
                                topLeft = Offset(-r * 1.15f, -r * 0.36f),
                                size = Size(r * 2.3f, r * 0.72f),
                                cornerRadius = CornerRadius(2f, 2f),
                            )
                        }
                    }
                    BrushTipType.SOFT_AIRBRUSH -> {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(fg, fg.copy(alpha = 0.25f), Color.Transparent),
                                center = center,
                                radius = r * 1.25f,
                            ),
                            radius = r * 1.25f,
                            center = center,
                        )
                    }
                    BrushTipType.BRISTLE -> {
                        for (row in -2..2) {
                            val yOff = row * (r * 0.38f)
                            drawLine(
                                color = fg,
                                start = Offset(center.x - r, center.y + yOff),
                                end = Offset(center.x + r, center.y + yOff),
                                strokeWidth = 2.1f,
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }
            }
            Text(
                text = tipTypeLabel(tipType),
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun BrushPresetCard(
    brush: BrushConfig,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val strokeColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick),
        color = bg,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = brush.name,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = strokeColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    text = if (brush.isCustom) "Custom" else categoryBadge(brush.category),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (brush.isCustom) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        strokeColor.copy(alpha = 0.65f)
                    },
                )
            }
            Spacer(Modifier.height(5.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp),
            ) {
                val path = Path()
                val steps = 40
                for (i in 0..steps) {
                    val t = i.toFloat() / steps
                    val x = 8f + t * (size.width - 16f)
                    val y = size.height * 0.5f + sin(t * Math.PI * 2.0).toFloat() * (size.height * 0.34f)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                val visualWidth = (brush.sizePx * 0.14f).coerceIn(2.2f, 11f)
                val alpha = (0.35f + brush.hardness * 0.65f) * (1f - brush.grainStrength * 0.25f)
                if (brush.hardness < 0.35f || brush.isSmudge) {
                    drawPath(
                        path = path,
                        color = strokeColor.copy(alpha = if (brush.isSmudge) 0.28f else 0.22f),
                        style = Stroke(width = visualWidth * 1.9f, cap = StrokeCap.Round),
                    )
                }
                drawPath(
                    path = path,
                    color = strokeColor.copy(alpha = alpha.coerceIn(0.3f, 1f)),
                    style = Stroke(width = visualWidth, cap = StrokeCap.Round),
                )
                if (brush.grainStrength > 0.3f) {
                    for (i in 1..14) {
                        val t = i / 15f
                        val x = 8f + t * (size.width - 16f)
                        val y = size.height * 0.5f + sin(t * Math.PI * 2.0).toFloat() * (size.height * 0.34f)
                        drawCircle(
                            color = bg.copy(alpha = 0.35f),
                            radius = 1.6f,
                            center = Offset(x, y + ((i % 3) - 1) * 1.5f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BrushSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.height(26.dp),
        )
    }
}

private fun tipTypeLabel(tipType: BrushTipType): String = when (tipType) {
    BrushTipType.ROUND -> "Round"
    BrushTipType.PENCIL_GRAIN -> "Pencil"
    BrushTipType.FLAT_CHISEL -> "Chisel"
    BrushTipType.SOFT_AIRBRUSH -> "Airbrush"
    BrushTipType.BRISTLE -> "Bristle"
}

private fun categoryBadge(category: BrushCategory): String = when (category) {
    BrushCategory.SKETCHING -> "Sketch"
    BrushCategory.INKING -> "Ink"
    BrushCategory.PAINTING -> "Paint"
    BrushCategory.AIRBRUSH -> "Airbrush"
    BrushCategory.CALLIGRAPHY -> "Callig."
    BrushCategory.ERASER -> "Eraser"
    BrushCategory.SMUDGE -> "Smudge"
}

private fun fract(value: Float): Float = value - kotlin.math.floor(value)
