package com.jottix.app.ui.studio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jottix.app.R
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Procreate-inspired vertical Brush Size & Opacity floating sidebar with Undo/Redo,
 * Eyedropper, and one-tap QuickMenu trigger.
 * Uses a logarithmic curve for Size so fine 1..30px brushes have high precision.
 */
@Composable
fun SideSliders(
    sizePx: Float,
    minSizePx: Float,
    maxSizePx: Float,
    opacity: Float,
    canUndo: Boolean,
    canRedo: Boolean,
    isEyedropperActive: Boolean,
    isQuickMenuOpen: Boolean,
    leftHanded: Boolean,
    onSizeChanged: (Float) -> Unit,
    onOpacityChanged: (Float) -> Unit,
    onEyedropperClick: () -> Unit,
    onQuickMenuClick: (Offset) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var draggingSize by remember { mutableStateOf(false) }
    var draggingOpacity by remember { mutableStateOf(false) }
    var quickMenuAnchorRoot by remember { mutableStateOf(Offset.Zero) }

    val normalizedSize = remember(sizePx, minSizePx, maxSizePx) {
        sizeToLogFraction(sizePx, minSizePx, maxSizePx)
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (leftHanded && (draggingSize || draggingOpacity)) {
            SliderFeedbackBadge(
                draggingSize = draggingSize,
                sizePx = sizePx,
                opacity = opacity,
            )
        }

        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
            modifier = Modifier.width(50.dp),
        ) {
            Column(
                modifier = Modifier.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "${sizePx.roundToInt()}",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                VerticalTrackSlider(
                    fraction = normalizedSize,
                    accentColor = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    onDragStart = { draggingSize = true },
                    onDragEnd = { draggingSize = false },
                    onFractionChange = { frac ->
                        onSizeChanged(logFractionToSize(frac, minSizePx, maxSizePx))
                    },
                    modifier = Modifier
                        .width(34.dp)
                        .height(114.dp),
                )

                // Center quick Eyedropper button
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isEyedropperActive) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier.size(34.dp),
                ) {
                    IconButton(onClick = onEyedropperClick) {
                        Icon(
                            imageVector = Icons.Rounded.Colorize,
                            contentDescription = stringResource(R.string.tool_eyedropper),
                            modifier = Modifier.size(18.dp),
                            tint = if (isEyedropperActive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }

                VerticalTrackSlider(
                    fraction = opacity.coerceIn(0.01f, 1f),
                    accentColor = MaterialTheme.colorScheme.secondary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    onDragStart = { draggingOpacity = true },
                    onDragEnd = { draggingOpacity = false },
                    onFractionChange = { frac ->
                        onOpacityChanged(frac.coerceIn(0.01f, 1f))
                    },
                    modifier = Modifier
                        .width(34.dp)
                        .height(114.dp),
                )

                Text(
                    text = "${(opacity * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(Modifier.height(1.dp))

                IconButton(
                    onClick = onUndo,
                    enabled = canUndo,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = stringResource(R.string.undo),
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = onRedo,
                    enabled = canRedo,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Redo,
                        contentDescription = stringResource(R.string.redo),
                        modifier = Modifier.size(20.dp),
                    )
                }

                // Compact 1-tap QuickMenu trigger
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isQuickMenuOpen) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier
                        .size(34.dp)
                        .onGloballyPositioned { coords ->
                            val topLeft = coords.positionInRoot()
                            quickMenuAnchorRoot = Offset(
                                topLeft.x + coords.size.width * 0.5f,
                                topLeft.y + coords.size.height * 0.5f,
                            )
                        },
                ) {
                    IconButton(onClick = { onQuickMenuClick(quickMenuAnchorRoot) }) {
                        Icon(
                            imageVector = Icons.Rounded.Apps,
                            contentDescription = stringResource(R.string.quick_menu),
                            modifier = Modifier.size(18.dp),
                            tint = if (isQuickMenuOpen) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
            }
        }

        if (!leftHanded && (draggingSize || draggingOpacity)) {
            SliderFeedbackBadge(
                draggingSize = draggingSize,
                sizePx = sizePx,
                opacity = opacity,
            )
        }
    }
}

@Composable
private fun SliderFeedbackBadge(
    draggingSize: Boolean,
    sizePx: Float,
    opacity: Float,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        tonalElevation = 8.dp,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (draggingSize) {
                val previewDp = (sizePx * 0.25f).coerceIn(4f, 40f).dp
                Box(
                    modifier = Modifier.size(44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(previewDp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                            .border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape),
                    )
                }
                Text(
                    text = "${sizePx.roundToInt()} px",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                )
            } else {
                Text(
                    text = "${stringResource(R.string.opacity)}: ${(opacity * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

@Composable
private fun VerticalTrackSlider(
    fraction: Float,
    accentColor: Color,
    trackColor: Color,
    onDragStart: () -> Unit,
    onDragEnd: () -> Unit,
    onFractionChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val thumbBorderColor = MaterialTheme.colorScheme.surface

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = (1f - offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                    onFractionChange(frac)
                }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        onDragStart()
                        val frac = (1f - offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                        onFractionChange(frac)
                    },
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragEnd() },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        val frac = (1f - change.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                        onFractionChange(frac)
                    },
                )
            },
    ) {
        val trackW = 8.dp.toPx()
        val trackX = (size.width - trackW) * 0.5f
        val thumbRadius = 9.dp.toPx()
        val usableH = (size.height - thumbRadius * 2f).coerceAtLeast(1f)
        val clamped = fraction.coerceIn(0f, 1f)
        val thumbY = size.height - thumbRadius - clamped * usableH

        // Background recessed track with subtle inner depth groove
        drawRoundRect(
            color = trackColor,
            topLeft = Offset(trackX, thumbRadius),
            size = Size(trackW, usableH),
            cornerRadius = CornerRadius(trackW * 0.5f, trackW * 0.5f),
        )
        drawRoundRect(
            color = Color.Black.copy(alpha = 0.22f),
            topLeft = Offset(trackX, thumbRadius),
            size = Size(trackW, usableH),
            cornerRadius = CornerRadius(trackW * 0.5f, trackW * 0.5f),
            style = Stroke(width = 1.dp.toPx()),
        )

        // Active filled segment from bottom to thumb
        drawRoundRect(
            color = accentColor,
            topLeft = Offset(trackX, thumbY),
            size = Size(trackW, (size.height - thumbRadius - thumbY).coerceAtLeast(0f)),
            cornerRadius = CornerRadius(trackW * 0.5f, trackW * 0.5f),
        )

        // Crisp thumb knob with soft halo, surface ring, accent core & specular highlight
        val knobCenter = Offset(size.width * 0.5f, thumbY)
        drawCircle(
            color = Color.Black.copy(alpha = 0.28f),
            radius = thumbRadius + 3.dp.toPx(),
            center = knobCenter.copy(y = knobCenter.y + 1.dp.toPx()),
        )
        drawCircle(
            color = thumbBorderColor,
            radius = thumbRadius + 2.dp.toPx(),
            center = knobCenter,
        )
        drawCircle(
            color = accentColor,
            radius = thumbRadius,
            center = knobCenter,
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.48f),
            radius = thumbRadius * 0.34f,
            center = Offset(knobCenter.x - thumbRadius * 0.22f, knobCenter.y - thumbRadius * 0.24f),
        )
    }
}

private fun sizeToLogFraction(sizePx: Float, minSize: Float, maxSize: Float): Float {
    val safeMin = minSize.coerceAtLeast(1f)
    val safeMax = maxSize.coerceAtLeast(safeMin + 1f)
    val clamped = sizePx.coerceIn(safeMin, safeMax)
    return (ln(clamped / safeMin) / ln(safeMax / safeMin)).coerceIn(0f, 1f)
}

private fun logFractionToSize(fraction: Float, minSize: Float, maxSize: Float): Float {
    val safeMin = minSize.coerceAtLeast(1f)
    val safeMax = maxSize.coerceAtLeast(safeMin + 1f)
    return (safeMin * (safeMax / safeMin).toDouble().pow(fraction.coerceIn(0f, 1f).toDouble())).toFloat()
}
