package com.jottix.app.ui.studio

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.FormatColorFill
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jottix.app.domain.selection.SelectionMode
import com.jottix.app.domain.selection.SelectionState
import com.jottix.app.engine.gl.CanvasTransform
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Optional localized labels for [SelectionOverlay].
 */
data class SelectionOverlayLabels(
    val lasso: String = "Lasso",
    val rectangle: String = "Rect",
    val ellipse: String = "Ellipse",
    val magicWand: String = "Wand",
    val invert: String = "Invert",
    val fill: String = "Fill",
    val transform: String = "Transform",
    val clear: String = "Clear",
    val tolerance: String = "Tolerance",
)

/**
 * Animated marching-ants selection overlay + floating selection action bar.
 *
 * The marching-ants [Canvas] itself is non-intercepting so touch/stylus input passes cleanly to
 * the underlying canvas touch controller; only the floating bottom bar accepts taps.
 */
@Composable
fun SelectionOverlay(
    selectionState: SelectionState,
    transform: CanvasTransform,
    showBottomBar: Boolean,
    liveDragPoints: List<Pair<Float, Float>> = emptyList(),
    liveDragStart: Pair<Float, Float>? = null,
    liveDragCurrent: Pair<Float, Float>? = null,
    onSelectMode: (SelectionMode) -> Unit,
    onToleranceChange: (Float) -> Unit = {},
    onInvert: () -> Unit,
    onFill: () -> Unit,
    onTransform: () -> Unit,
    onClear: () -> Unit,
    labels: SelectionOverlayLabels = SelectionOverlayLabels(),
    modifier: Modifier = Modifier,
) {
    val hasLivePreview = liveDragPoints.size >= 2 || (liveDragStart != null && liveDragCurrent != null)
    val shouldAnimate = selectionState.isActive || hasLivePreview

    val dashPhase = if (shouldAnimate) {
        val transition = rememberInfiniteTransition(label = "marching_ants")
        val phase by transition.animateFloat(
            initialValue = 0f,
            targetValue = 24f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "marching_ants_phase",
        )
        phase
    } else {
        0f
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (shouldAnimate) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                // 1. Committed selection marching ants
                if (selectionState.isActive && selectionState.outlinePoints.size >= 3) {
                    val path = buildCanvasMappedPath(selectionState.outlinePoints, transform, close = true)
                    drawMarchingAntsPath(path, dashPhase)
                }

                // 2. Live drag preview
                when (selectionState.mode) {
                    SelectionMode.RECTANGLE -> {
                        val s = liveDragStart
                        val e = liveDragCurrent
                        if (s != null && e != null) {
                            val corners = listOf(
                                Pair(s.first, s.second),
                                Pair(e.first, s.second),
                                Pair(e.first, e.second),
                                Pair(s.first, e.second),
                            )
                            val path = buildCanvasMappedPath(corners, transform, close = true)
                            drawPath(path, color = Color(0x225B9BFF))
                            drawMarchingAntsPath(path, dashPhase)
                        }
                    }

                    SelectionMode.ELLIPSE -> {
                        val s = liveDragStart
                        val e = liveDragCurrent
                        if (s != null && e != null) {
                            val cx = (s.first + e.first) * 0.5f
                            val cy = (s.second + e.second) * 0.5f
                            val rx = kotlin.math.abs(e.first - s.first) * 0.5f
                            val ry = kotlin.math.abs(e.second - s.second) * 0.5f
                            if (rx > 0.5f && ry > 0.5f) {
                                val segments = 48
                                val pts = ArrayList<Pair<Float, Float>>(segments)
                                for (i in 0 until segments) {
                                    val angle = (2.0 * PI * i / segments).toFloat()
                                    pts.add(Pair(cx + cos(angle) * rx, cy + sin(angle) * ry))
                                }
                                val path = buildCanvasMappedPath(pts, transform, close = true)
                                drawPath(path, color = Color(0x225B9BFF))
                                drawMarchingAntsPath(path, dashPhase)
                            }
                        }
                    }

                    SelectionMode.LASSO -> {
                        if (liveDragPoints.size >= 2) {
                            val path = buildCanvasMappedPath(liveDragPoints, transform, close = true)
                            drawPath(path, color = Color(0x225B9BFF))
                            drawMarchingAntsPath(path, dashPhase)
                        }
                    }

                    SelectionMode.MAGIC_WAND -> Unit
                }
            }
        }

        if (showBottomBar) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (selectionState.mode == SelectionMode.MAGIC_WAND) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 6.dp,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = labels.tolerance,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Slider(
                                value = selectionState.magicWandTolerance.coerceIn(0.01f, 0.8f),
                                onValueChange = onToleranceChange,
                                valueRange = 0.01f..0.8f,
                                modifier = Modifier.width(150.dp),
                            )
                            Text(
                                text = "${(selectionState.magicWandTolerance * 100f).roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 6.dp,
                    shadowElevation = 10.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SelectionChip(
                            label = labels.lasso,
                            icon = Icons.Rounded.Gesture,
                            selected = selectionState.mode == SelectionMode.LASSO,
                            onClick = { onSelectMode(SelectionMode.LASSO) },
                        )
                        SelectionChip(
                            label = labels.rectangle,
                            icon = Icons.Rounded.CropSquare,
                            selected = selectionState.mode == SelectionMode.RECTANGLE,
                            onClick = { onSelectMode(SelectionMode.RECTANGLE) },
                        )
                        SelectionChip(
                            label = labels.ellipse,
                            icon = Icons.Rounded.RadioButtonUnchecked,
                            selected = selectionState.mode == SelectionMode.ELLIPSE,
                            onClick = { onSelectMode(SelectionMode.ELLIPSE) },
                        )
                        SelectionChip(
                            label = labels.magicWand,
                            icon = Icons.Rounded.AutoFixHigh,
                            selected = selectionState.mode == SelectionMode.MAGIC_WAND,
                            onClick = { onSelectMode(SelectionMode.MAGIC_WAND) },
                        )

                        // Divider pill
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .size(width = 1.dp, height = 24.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )

                        SelectionActionPill(
                            label = labels.invert,
                            icon = Icons.Rounded.Flip,
                            enabled = selectionState.isActive,
                            onClick = onInvert,
                        )
                        SelectionActionPill(
                            label = labels.fill,
                            icon = Icons.Rounded.FormatColorFill,
                            enabled = selectionState.isActive,
                            onClick = onFill,
                        )
                        SelectionActionPill(
                            label = labels.transform,
                            icon = Icons.Rounded.OpenWith,
                            enabled = selectionState.isActive,
                            onClick = onTransform,
                        )
                        SelectionActionPill(
                            label = labels.clear,
                            icon = Icons.Rounded.Close,
                            enabled = selectionState.isActive,
                            isDestructive = true,
                            onClick = onClear,
                        )
                    }
                }
            }
        }
    }
}

private fun buildCanvasMappedPath(
    canvasPoints: List<Pair<Float, Float>>,
    transform: CanvasTransform,
    close: Boolean,
): Path {
    val path = Path()
    if (canvasPoints.isEmpty()) return path
    val first = transform.canvasToScreen(canvasPoints[0].first, canvasPoints[0].second)
    path.moveTo(first.first, first.second)
    for (i in 1 until canvasPoints.size) {
        val pt = transform.canvasToScreen(canvasPoints[i].first, canvasPoints[i].second)
        path.lineTo(pt.first, pt.second)
    }
    if (close) path.close()
    return path
}

private fun DrawScope.drawMarchingAntsPath(path: Path, dashPhase: Float) {
    val strokeW = 2.dp.toPx()
    // Dark base stroke for visibility on light backgrounds
    drawPath(
        path = path,
        color = Color(0xDD000000),
        style = Stroke(width = strokeW),
    )
    // Animated white dashes on top for classic marching ants
    drawPath(
        path = path,
        color = Color.White,
        style = Stroke(
            width = strokeW,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 12f), phase = dashPhase),
        ),
    )
}

@Composable
private fun SelectionChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fg = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun SelectionActionPill(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    isDestructive: Boolean = false,
    onClick: () -> Unit,
) {
    val baseFg = if (isDestructive) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val fg = if (enabled) baseFg else baseFg.copy(alpha = 0.38f)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(1.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            fontWeight = FontWeight.Medium,
        )
    }
}
