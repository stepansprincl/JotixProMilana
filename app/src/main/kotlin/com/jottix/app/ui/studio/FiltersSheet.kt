package com.jottix.app.ui.studio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jottix.app.domain.model.CurvePoint
import com.jottix.app.domain.model.PressureCurve
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Liquify displacement warp modes. [shaderId] maps directly to the GPU shader uniform `uLiquifyMode`.
 */
enum class LiquifyMode(val shaderId: Int) {
    PUSH(0),
    TWIRL_CW(1),
    TWIRL_CCW(2),
    PINCH(3),
    EXPAND(4),
}

/**
 * Active tab inside [FiltersSheet].
 */
enum class FilterTab {
    HSB,
    BLUR_SHARPEN,
    CURVES,
    LIQUIFY,
}

/**
 * Non-destructive real-time filter preview parameters passed to the GPU renderer.
 */
data class FilterPreviewParams(
    /** Hue shift in degrees (`-180f..180f`). */
    val hueDegrees: Float = 0f,
    /** Saturation adjustment (`-100f..100f`). */
    val saturation: Float = 0f,
    /** Brightness adjustment (`-100f..100f`). */
    val brightness: Float = 0f,
    /** Separable Gaussian blur radius in pixels (`0f..40f`). */
    val blurRadiusPx: Float = 0f,
    /** Unsharp-mask / sharpen strength (`0f..2f`). */
    val sharpenStrength: Float = 0f,
    /** 0..1 Tone Curve evaluated into a 256-entry LUT via [buildToneCurveLut256]. */
    val toneCurve: PressureCurve = PressureCurve.LINEAR,
) {
    val isIdentity: Boolean
        get() = abs(hueDegrees) < 0.01f &&
            abs(saturation) < 0.01f &&
            abs(brightness) < 0.01f &&
            blurRadiusPx < 0.01f &&
            sharpenStrength < 0.01f &&
            toneCurve == PressureCurve.LINEAR

    /**
     * Generates a 256-byte tone curve lookup table (`0..255`) suitable for a `256x1` R8/LUMINANCE texture.
     */
    fun buildToneCurveLut256(): ByteArray {
        val lut = ByteArray(256)
        for (i in 0 until 256) {
            val out = toneCurve.evaluate(i / 255f).coerceIn(0f, 1f)
            lut[i] = (out * 255f).roundToInt().coerceIn(0, 255).toByte()
        }
        return lut
    }

    companion object {
        val IDENTITY = FilterPreviewParams()
    }
}

/**
 * Brush-style settings for interactive Liquify warping.
 */
data class LiquifyParams(
    val mode: LiquifyMode = LiquifyMode.PUSH,
    val sizePx: Float = 160f,
    val strength: Float = 0.55f,
)

/**
 * Optional localized labels for [FiltersSheet].
 */
data class FiltersSheetLabels(
    val title: String = "Adjustments & Filters",
    val tabHsb: String = "HSB",
    val tabBlurSharpen: String = "Blur / Sharpen",
    val tabCurves: String = "Curves",
    val tabLiquify: String = "Liquify",
    val hue: String = "Hue",
    val saturation: String = "Saturation",
    val brightness: String = "Brightness",
    val gaussianBlur: String = "Gaussian Blur",
    val sharpen: String = "Sharpen",
    val curvesHint: String = "Tap to add point · Drag to adjust · Double-tap point to remove",
    val presetLinear: String = "Linear",
    val presetSCurve: String = "Contrast",
    val presetBright: String = "Lift",
    val presetDark: String = "Deep",
    val liquifyPush: String = "Push",
    val liquifyTwirlCw: String = "Twirl CW",
    val liquifyTwirlCcw: String = "Twirl CCW",
    val liquifyPinch: String = "Pinch",
    val liquifyExpand: String = "Expand",
    val liquifySize: String = "Size",
    val liquifyStrength: String = "Strength",
    val liquifyHint: String = "Drag directly on the canvas to warp",
    val reset: String = "Reset",
    val cancel: String = "Cancel",
    val apply: String = "Apply",
)

/**
 * Sleek floating Adjustments, Filters & Liquify panel.
 */
@Composable
fun FiltersSheet(
    selectedTab: FilterTab,
    filterParams: FilterPreviewParams,
    liquifyParams: LiquifyParams,
    onSelectTab: (FilterTab) -> Unit,
    onFilterParamsChange: (FilterPreviewParams) -> Unit,
    onLiquifyParamsChange: (LiquifyParams) -> Unit,
    onReset: () -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    labels: FiltersSheetLabels = FiltersSheetLabels(),
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.widthIn(min = 320.dp, max = 440.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 8.dp,
        shadowElevation = 14.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = labels.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onReset) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = labels.reset,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(labels.reset, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // Tab chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterTabChip(
                    label = labels.tabHsb,
                    icon = Icons.Rounded.Tune,
                    selected = selectedTab == FilterTab.HSB,
                    onClick = { onSelectTab(FilterTab.HSB) },
                )
                FilterTabChip(
                    label = labels.tabBlurSharpen,
                    icon = Icons.Rounded.BlurOn,
                    selected = selectedTab == FilterTab.BLUR_SHARPEN,
                    onClick = { onSelectTab(FilterTab.BLUR_SHARPEN) },
                )
                FilterTabChip(
                    label = labels.tabCurves,
                    icon = Icons.Rounded.ShowChart,
                    selected = selectedTab == FilterTab.CURVES,
                    onClick = { onSelectTab(FilterTab.CURVES) },
                )
                FilterTabChip(
                    label = labels.tabLiquify,
                    icon = Icons.Rounded.AutoFixHigh,
                    selected = selectedTab == FilterTab.LIQUIFY,
                    onClick = { onSelectTab(FilterTab.LIQUIFY) },
                )
            }

            // Tab body
            when (selectedTab) {
                FilterTab.HSB -> {
                    FilterSliderRow(
                        label = labels.hue,
                        valueText = "${filterParams.hueDegrees.roundToInt()}°",
                        value = filterParams.hueDegrees,
                        valueRange = -180f..180f,
                        onValueChange = { onFilterParamsChange(filterParams.copy(hueDegrees = it)) },
                    )
                    FilterSliderRow(
                        label = labels.saturation,
                        valueText = "${filterParams.saturation.roundToInt()}%",
                        value = filterParams.saturation,
                        valueRange = -100f..100f,
                        onValueChange = { onFilterParamsChange(filterParams.copy(saturation = it)) },
                    )
                    FilterSliderRow(
                        label = labels.brightness,
                        valueText = "${filterParams.brightness.roundToInt()}%",
                        value = filterParams.brightness,
                        valueRange = -100f..100f,
                        onValueChange = { onFilterParamsChange(filterParams.copy(brightness = it)) },
                    )
                }

                FilterTab.BLUR_SHARPEN -> {
                    FilterSliderRow(
                        label = labels.gaussianBlur,
                        valueText = "${String.format("%.1f", filterParams.blurRadiusPx)} px",
                        value = filterParams.blurRadiusPx,
                        valueRange = 0f..40f,
                        onValueChange = { onFilterParamsChange(filterParams.copy(blurRadiusPx = it)) },
                    )
                    FilterSliderRow(
                        label = labels.sharpen,
                        valueText = "${(filterParams.sharpenStrength * 100f).roundToInt()}%",
                        value = filterParams.sharpenStrength,
                        valueRange = 0f..2f,
                        onValueChange = { onFilterParamsChange(filterParams.copy(sharpenStrength = it)) },
                    )
                }

                FilterTab.CURVES -> {
                    ToneCurveEditor(
                        curve = filterParams.toneCurve,
                        onCurveChange = { updated ->
                            onFilterParamsChange(filterParams.copy(toneCurve = updated))
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(176.dp),
                    )
                    Text(
                        text = labels.curvesHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CurvePresetChip(labels.presetLinear) {
                            onFilterParamsChange(filterParams.copy(toneCurve = PressureCurve.LINEAR))
                        }
                        CurvePresetChip(labels.presetSCurve) {
                            onFilterParamsChange(filterParams.copy(toneCurve = PressureCurve.S_CURVE))
                        }
                        CurvePresetChip(labels.presetBright) {
                            onFilterParamsChange(filterParams.copy(toneCurve = PressureCurve.SOFT))
                        }
                        CurvePresetChip(labels.presetDark) {
                            onFilterParamsChange(filterParams.copy(toneCurve = PressureCurve.FIRM))
                        }
                    }
                }

                FilterTab.LIQUIFY -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val modeEntries = listOf(
                            LiquifyMode.PUSH to labels.liquifyPush,
                            LiquifyMode.TWIRL_CW to labels.liquifyTwirlCw,
                            LiquifyMode.TWIRL_CCW to labels.liquifyTwirlCcw,
                            LiquifyMode.PINCH to labels.liquifyPinch,
                            LiquifyMode.EXPAND to labels.liquifyExpand,
                        )
                        for ((mode, text) in modeEntries) {
                            LiquifyModeChip(
                                label = text,
                                selected = liquifyParams.mode == mode,
                                onClick = { onLiquifyParamsChange(liquifyParams.copy(mode = mode)) },
                            )
                        }
                    }

                    FilterSliderRow(
                        label = labels.liquifySize,
                        valueText = "${liquifyParams.sizePx.roundToInt()} px",
                        value = liquifyParams.sizePx,
                        valueRange = 20f..400f,
                        onValueChange = { onLiquifyParamsChange(liquifyParams.copy(sizePx = it)) },
                    )
                    FilterSliderRow(
                        label = labels.liquifyStrength,
                        valueText = "${(liquifyParams.strength * 100f).roundToInt()}%",
                        value = liquifyParams.strength,
                        valueRange = 0.05f..1f,
                        onValueChange = { onLiquifyParamsChange(liquifyParams.copy(strength = it)) },
                    )
                    Text(
                        text = labels.liquifyHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Action row: Cancel / Apply
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(labels.cancel)
                }
                Button(
                    onClick = onApply,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(labels.apply)
                }
            }
        }
    }
}

@Composable
private fun FilterTabChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fgColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fgColor,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fgColor,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun LiquifyModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fgColor = if (selected) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fgColor,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun CurvePresetChip(
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun FilterSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Interactive Tone Curve editor backed by [PressureCurve]'s Fritsch-Carlson monotone cubic spline.
 */
@Composable
private fun ToneCurveEditor(
    curve: PressureCurve,
    onCurveChange: (PressureCurve) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestCurve by rememberUpdatedState(curve.normalized())
    val latestOnChange by rememberUpdatedState(onCurveChange)
    var activePointIndex by remember { mutableIntStateOf(-1) }

    val bgColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val borderColor = MaterialTheme.colorScheme.outlineVariant
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
    val curveColor = MaterialTheme.colorScheme.primary
    val handleFill = MaterialTheme.colorScheme.surface
    val handleStroke = MaterialTheme.colorScheme.primary

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { tap ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val nx = (tap.x / w).coerceIn(0f, 1f)
                        val ny = (1f - tap.y / h).coerceIn(0f, 1f)
                        latestOnChange(latestCurve.withAddedPoint(nx, ny))
                    },
                    onDoubleTap = { tap ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val pts = latestCurve.points
                        val hit = findNearestControlPoint(pts, tap.x, tap.y, w, h, 36f)
                        if (hit in 1 until pts.lastIndex) {
                            latestOnChange(latestCurve.withRemovedPoint(hit))
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { start ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val pts = latestCurve.points
                        activePointIndex = findNearestControlPoint(pts, start.x, start.y, w, h, 44f)
                    },
                    onDragEnd = { activePointIndex = -1 },
                    onDragCancel = { activePointIndex = -1 },
                    onDrag = { change, _ ->
                        val idx = activePointIndex
                        if (idx >= 0) {
                            change.consume()
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val nx = (change.position.x / w).coerceIn(0f, 1f)
                            val ny = (1f - change.position.y / h).coerceIn(0f, 1f)
                            latestOnChange(latestCurve.withUpdatedPoint(idx, nx, ny))
                        }
                    },
                )
            },
    ) {
        val w = size.width
        val h = size.height
        val pad = 12.dp.toPx()
        val innerW = (w - pad * 2f).coerceAtLeast(1f)
        val innerH = (h - pad * 2f).coerceAtLeast(1f)

        // 4x4 grid
        for (i in 1..3) {
            val gx = pad + innerW * (i / 4f)
            val gy = pad + innerH * (i / 4f)
            drawLine(gridColor, Offset(gx, pad), Offset(gx, pad + innerH), strokeWidth = 1f)
            drawLine(gridColor, Offset(pad, gy), Offset(pad + innerW, gy), strokeWidth = 1f)
        }

        // Identity diagonal reference
        drawLine(
            color = gridColor.copy(alpha = 0.55f),
            start = Offset(pad, pad + innerH),
            end = Offset(pad + innerW, pad),
            strokeWidth = 1.5f,
        )

        // Evaluated smooth curve
        val path = Path()
        val steps = 64
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val yVal = latestCurve.evaluate(t)
            val px = pad + t * innerW
            val py = pad + (1f - yVal) * innerH
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(
            path = path,
            color = curveColor,
            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
        )

        // Control points
        val pts = latestCurve.points
        pts.forEachIndexed { idx, pt ->
            val cx = pad + pt.x * innerW
            val cy = pad + (1f - pt.y) * innerH
            val radius = if (idx == activePointIndex) 8.dp.toPx() else 6.dp.toPx()
            drawCircle(color = handleFill, radius = radius, center = Offset(cx, cy))
            drawCircle(
                color = handleStroke,
                radius = radius,
                center = Offset(cx, cy),
                style = Stroke(width = 2.dp.toPx()),
            )
        }
    }
}

private fun findNearestControlPoint(
    points: List<CurvePoint>,
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    maxDistPx: Float,
): Int {
    var bestIdx = -1
    var bestDist = maxDistPx
    points.forEachIndexed { idx, pt ->
        val px = pt.x * width
        val py = (1f - pt.y) * height
        val d = hypot(x - px, y - py)
        if (d < bestDist) {
            bestDist = d
            bestIdx = idx
        }
    }
    return bestIdx
}
