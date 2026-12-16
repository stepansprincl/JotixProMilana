package com.jottix.app.ui.studio

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jottix.app.R
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private val StudioPaletteSwatches = listOf(
    0xFF111216.toInt(), 0xFF3E424B.toInt(), 0xFF8C93A0.toInt(), 0xFFD9DEE7.toInt(), 0xFFFFFFFF.toInt(),
    0xFFE63946.toInt(), 0xFFFF6B6B.toInt(), 0xFFF4A261.toInt(), 0xFFE9C46A.toInt(), 0xFF2A9D8F.toInt(),
    0xFF06D6A0.toInt(), 0xFF00B4D8.toInt(), 0xFF3A86FF.toInt(), 0xFF6C5CE7.toInt(), 0xFFD63384.toInt(),
    0xFF8D5524.toInt(), 0xFFC68642.toInt(), 0xFFE0AC69.toInt(), 0xFFF1C27D.toInt(), 0xFFFFDBAC.toInt(),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPanel(
    selectedColorArgb: Int,
    previousColorArgb: Int,
    recentColors: List<Int>,
    isPinned: Boolean,
    canPin: Boolean,
    onSelectColor: (argb: Int, commitToRecents: Boolean) -> Unit,
    onTogglePin: () -> Unit,
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val hsvInit = remember(selectedColorArgb) {
        FloatArray(3).also { AndroidColor.colorToHSV(selectedColorArgb, it) }
    }
    var hue by remember { mutableFloatStateOf(hsvInit[0]) }
    var sat by remember { mutableFloatStateOf(hsvInit[1]) }
    var value by remember { mutableFloatStateOf(hsvInit[2]) }

    // Sync wheel if external source (eyedropper / swatch) changed color
    LaunchedEffect(selectedColorArgb) {
        val currentComputed = AndroidColor.HSVToColor(floatArrayOf(hue, sat, value))
        if (currentComputed != selectedColorArgb) {
            val fresh = FloatArray(3)
            AndroidColor.colorToHSV(selectedColorArgb, fresh)
            if (fresh[1] > 0.001f && fresh[2] > 0.001f) {
                hue = fresh[0]
            }
            sat = fresh[1]
            value = fresh[2]
        }
    }

    val hexString = remember(selectedColorArgb) {
        String.format("#%06X", selectedColorArgb and 0xFFFFFF)
    }

    Surface(
        modifier = modifier.width(304.dp),
        shape = if (isPinned) RoundedCornerShape(0.dp) else RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = if (isPinned) 0.98f else 0.96f),
        tonalElevation = if (isPinned) 2.dp else 10.dp,
        shadowElevation = if (isPinned) 0.dp else 12.dp,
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
                    text = stringResource(R.string.color_panel_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (canPin) {
                        IconButton(onClick = onTogglePin, modifier = Modifier.size(34.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = stringResource(R.string.pin_panel),
                                modifier = Modifier.size(18.dp),
                                tint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (onClose != null && !isPinned) {
                        IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.close), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // Old / New color pill + HEX
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier
                        .height(34.dp)
                        .width(120.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp)),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .background(Color(previousColorArgb))
                            .clickable { onSelectColor(previousColorArgb, true) },
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .background(Color(selectedColorArgb)),
                    )
                }
                Text(
                    text = hexString,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Interactive HSV Color Wheel + inner SV square
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                HsvColorWheel(
                    hue = hue,
                    saturation = sat,
                    value = value,
                    onHsvChange = { h, s, v, commit ->
                        hue = h
                        sat = s
                        value = v
                        val argb = AndroidColor.HSVToColor(floatArrayOf(h, s, v))
                        onSelectColor(argb, commit)
                    },
                    modifier = Modifier.size(236.dp),
                )
            }

            // Fine H/S/V sliders
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                CompactColorSlider("H", "${hue.roundToInt()}°", hue, 0f..360f) { h ->
                    hue = h
                    onSelectColor(AndroidColor.HSVToColor(floatArrayOf(hue, sat, value)), false)
                }
                CompactColorSlider("S", "${(sat * 100).roundToInt()}%", sat, 0f..1f) { s ->
                    sat = s
                    onSelectColor(AndroidColor.HSVToColor(floatArrayOf(hue, sat, value)), false)
                }
                CompactColorSlider("V", "${(value * 100).roundToInt()}%", value, 0f..1f) { v ->
                    value = v
                    onSelectColor(AndroidColor.HSVToColor(floatArrayOf(hue, sat, value)), false)
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Recent colors
            if (recentColors.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.recent_colors),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    recentColors.forEach { argb ->
                        SwatchCircle(
                            argb = argb,
                            selected = argb == selectedColorArgb,
                            onClick = { onSelectColor(argb, true) },
                        )
                    }
                }
            }

            // Studio palette
            Text(
                text = stringResource(R.string.studio_palette),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                StudioPaletteSwatches.forEach { argb ->
                    SwatchCircle(
                        argb = argb,
                        selected = argb == selectedColorArgb,
                        onClick = { onSelectColor(argb, true) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SwatchCircle(
    argb: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(Color(argb))
            .border(
                width = if (selected) 2.5.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                shape = CircleShape,
            )
            .clickable(onClick = onClick),
    )
}

@Composable
private fun CompactColorSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(16.dp),
        )
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier
                .weight(1f)
                .height(26.dp),
        )
        Text(
            text = valueText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(38.dp),
        )
    }
}

private enum class WheelDragTarget { NONE, RING, SQUARE }

@Composable
private fun HsvColorWheel(
    hue: Float,
    saturation: Float,
    value: Float,
    onHsvChange: (h: Float, s: Float, v: Float, commit: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hueColors = remember {
        listOf(
            Color.Red,
            Color.Yellow,
            Color.Green,
            Color.Cyan,
            Color.Blue,
            Color.Magenta,
            Color.Red,
        )
    }

    var currentHue by remember { mutableFloatStateOf(hue) }
    var currentSat by remember { mutableFloatStateOf(saturation) }
    var currentVal by remember { mutableFloatStateOf(value) }
    currentHue = hue
    currentSat = saturation
    currentVal = value

    var dragTarget by remember { mutableStateOf(WheelDragTarget.NONE) }

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    val outerR = minOf(cx, cy) - 4f
                    val ringThickness = outerR * 0.21f
                    val innerR = outerR - ringThickness
                    val halfSq = (innerR - 10f) * 0.7071f

                    val dx = offset.x - cx
                    val dy = offset.y - cy
                    val dist = hypot(dx, dy)
                    if (dist >= innerR - 6f) {
                        var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                        if (deg < 0f) deg += 360f
                        onHsvChange(deg, currentSat, currentVal, true)
                    } else {
                        val s = ((offset.x - (cx - halfSq)) / (halfSq * 2f)).coerceIn(0f, 1f)
                        val v = (1f - (offset.y - (cy - halfSq)) / (halfSq * 2f)).coerceIn(0f, 1f)
                        onHsvChange(currentHue, s, v, true)
                    }
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset ->
                        val cx = size.width * 0.5f
                        val cy = size.height * 0.5f
                        val outerR = minOf(cx, cy) - 4f
                        val ringThickness = outerR * 0.21f
                        val innerR = outerR - ringThickness
                        val dist = hypot(offset.x - cx, offset.y - cy)
                        dragTarget = if (dist >= innerR - 6f) WheelDragTarget.RING else WheelDragTarget.SQUARE
                    },
                    onDragEnd = {
                        onHsvChange(currentHue, currentSat, currentVal, true)
                        dragTarget = WheelDragTarget.NONE
                    },
                    onDragCancel = { dragTarget = WheelDragTarget.NONE },
                    onDrag = { change, _ ->
                        change.consume()
                        val pos = change.position
                        val cx = size.width * 0.5f
                        val cy = size.height * 0.5f
                        val outerR = minOf(cx, cy) - 4f
                        val ringThickness = outerR * 0.21f
                        val innerR = outerR - ringThickness
                        val halfSq = (innerR - 10f) * 0.7071f

                        when (dragTarget) {
                            WheelDragTarget.RING -> {
                                var deg = Math.toDegrees(atan2((pos.y - cy).toDouble(), (pos.x - cx).toDouble())).toFloat()
                                if (deg < 0f) deg += 360f
                                onHsvChange(deg, currentSat, currentVal, false)
                            }
                            WheelDragTarget.SQUARE -> {
                                val s = ((pos.x - (cx - halfSq)) / (halfSq * 2f)).coerceIn(0f, 1f)
                                val v = (1f - (pos.y - (cy - halfSq)) / (halfSq * 2f)).coerceIn(0f, 1f)
                                onHsvChange(currentHue, s, v, false)
                            }
                            WheelDragTarget.NONE -> Unit
                        }
                    },
                )
            },
    ) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val outerR = minOf(cx, cy) - 4f
        val ringThickness = outerR * 0.21f
        val ringMidR = outerR - ringThickness * 0.5f
        val innerR = outerR - ringThickness
        val halfSq = (innerR - 10f) * 0.7071f

        // 1. Hue Ring
        drawCircle(
            brush = Brush.sweepGradient(hueColors, center = Offset(cx, cy)),
            radius = ringMidR,
            center = Offset(cx, cy),
            style = Stroke(width = ringThickness),
        )

        // Hue knob
        val hueRad = hue * (PI / 180.0)
        val knobX = cx + (cos(hueRad) * ringMidR).toFloat()
        val knobY = cy + (sin(hueRad) * ringMidR).toFloat()
        drawCircle(color = Color.White, radius = ringThickness * 0.44f, center = Offset(knobX, knobY), style = Stroke(width = 3.dp.toPx()))
        drawCircle(color = Color.Black.copy(alpha = 0.45f), radius = ringThickness * 0.52f, center = Offset(knobX, knobY), style = Stroke(width = 1.dp.toPx()))

        // 2. Inner Saturation/Value Square
        val sqLeft = cx - halfSq
        val sqTop = cy - halfSq
        val sqSize = Size(halfSq * 2f, halfSq * 2f)
        val pureHueColor = Color(AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f)))

        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.White, pureHueColor),
                startX = sqLeft,
                endX = sqLeft + sqSize.width,
            ),
            topLeft = Offset(sqLeft, sqTop),
            size = sqSize,
        )
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color.Black),
                startY = sqTop,
                endY = sqTop + sqSize.height,
            ),
            topLeft = Offset(sqLeft, sqTop),
            size = sqSize,
        )
        drawRect(
            color = Color.White.copy(alpha = 0.25f),
            topLeft = Offset(sqLeft, sqTop),
            size = sqSize,
            style = Stroke(width = 1.dp.toPx()),
        )

        // SV crosshair
        val svX = sqLeft + saturation.coerceIn(0f, 1f) * sqSize.width
        val svY = sqTop + (1f - value.coerceIn(0f, 1f)) * sqSize.height
        val selectedPreview = Color(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value)))
        drawCircle(color = selectedPreview, radius = 8.dp.toPx(), center = Offset(svX, svY))
        drawCircle(color = Color.White, radius = 8.dp.toPx(), center = Offset(svX, svY), style = Stroke(width = 2.5.dp.toPx()))
        drawCircle(color = Color.Black.copy(alpha = 0.5f), radius = 9.5.dp.toPx(), center = Offset(svX, svY), style = Stroke(width = 1.dp.toPx()))
    }
}
