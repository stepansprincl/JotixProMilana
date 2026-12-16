package com.jottix.app.ui.studio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jottix.app.domain.transform.LayerTransformState
import com.jottix.app.domain.transform.TransformMode
import com.jottix.app.engine.gl.CanvasTransform
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private enum class TransformHandle {
    NONE,
    BODY,
    CORNER_TL,
    CORNER_TR,
    CORNER_BR,
    CORNER_BL,
    EDGE_TOP,
    EDGE_RIGHT,
    EDGE_BOTTOM,
    EDGE_LEFT,
    ROTATE_KNOB,
}

/**
 * Optional localized labels for [TransformOverlay].
 */
data class TransformOverlayLabels(
    val uniform: String = "Uniform",
    val free: String = "Free",
    val distort: String = "Distort",
    val flipH: String = "Flip H",
    val flipV: String = "Flip V",
    val rotate90: String = "90°",
    val reset: String = "Reset",
    val cancel: String = "Cancel",
    val apply: String = "Apply",
)

/**
 * Interactive Free Transform overlay with draggable body, 4 corner handles (scale or distort),
 * 4 edge midpoint handles, top rotation knob, and a floating bottom action bar.
 */
@Composable
fun TransformOverlay(
    state: LayerTransformState,
    transform: CanvasTransform,
    onStateChange: (LayerTransformState) -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    labels: TransformOverlayLabels = TransformOverlayLabels(),
    modifier: Modifier = Modifier,
) {
    if (!state.isActive) return

    val density = LocalDensity.current
    val hitRadiusPx = with(density) { 34.dp.toPx() }
    val knobOffsetPx = with(density) { 38.dp.toPx() }

    val latestState by rememberUpdatedState(state)
    val latestTransform by rememberUpdatedState(transform)
    val latestOnStateChange by rememberUpdatedState(onStateChange)

    var activeHandle by remember { mutableStateOf(TransformHandle.NONE) }
    var dragStartState by remember { mutableStateOf(state) }
    var dragStartCanvas by remember { mutableStateOf(Pair(0f, 0f)) }

    val primaryColor = MaterialTheme.colorScheme.primary
    val handleFillColor = Color.White

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(state.mode) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val st = latestState
                            val tr = latestTransform
                            val screenCorners = st.computeCornerPairs().map { (cx, cy) ->
                                val (sx, sy) = tr.canvasToScreen(cx, cy)
                                Offset(sx, sy)
                            }
                            val knobPos = computeRotateKnobScreenPos(screenCorners, knobOffsetPx)
                            val edges = listOf(
                                midpoint(screenCorners[0], screenCorners[1]), // TOP
                                midpoint(screenCorners[1], screenCorners[2]), // RIGHT
                                midpoint(screenCorners[2], screenCorners[3]), // BOTTOM
                                midpoint(screenCorners[3], screenCorners[0]), // LEFT
                            )

                            activeHandle = when {
                                st.mode != TransformMode.DISTORT &&
                                    dist(startOffset, knobPos) <= hitRadiusPx -> TransformHandle.ROTATE_KNOB

                                dist(startOffset, screenCorners[0]) <= hitRadiusPx -> TransformHandle.CORNER_TL
                                dist(startOffset, screenCorners[1]) <= hitRadiusPx -> TransformHandle.CORNER_TR
                                dist(startOffset, screenCorners[2]) <= hitRadiusPx -> TransformHandle.CORNER_BR
                                dist(startOffset, screenCorners[3]) <= hitRadiusPx -> TransformHandle.CORNER_BL

                                dist(startOffset, edges[0]) <= hitRadiusPx -> TransformHandle.EDGE_TOP
                                dist(startOffset, edges[1]) <= hitRadiusPx -> TransformHandle.EDGE_RIGHT
                                dist(startOffset, edges[2]) <= hitRadiusPx -> TransformHandle.EDGE_BOTTOM
                                dist(startOffset, edges[3]) <= hitRadiusPx -> TransformHandle.EDGE_LEFT

                                else -> TransformHandle.BODY
                            }
                            dragStartState = st
                            dragStartCanvas = tr.screenToCanvas(startOffset.x, startOffset.y)
                        },
                        onDragEnd = { activeHandle = TransformHandle.NONE },
                        onDragCancel = { activeHandle = TransformHandle.NONE },
                        onDrag = { change, _ ->
                            change.consume()
                            val handle = activeHandle
                            if (handle == TransformHandle.NONE) return@detectDragGestures

                            val base = dragStartState
                            val tr = latestTransform
                            val currCanvas = tr.screenToCanvas(change.position.x, change.position.y)
                            val dx = currCanvas.first - dragStartCanvas.first
                            val dy = currCanvas.second - dragStartCanvas.second

                            val updated = applyTransformDrag(
                                base = base,
                                handle = handle,
                                startCanvas = dragStartCanvas,
                                currCanvas = currCanvas,
                                dx = dx,
                                dy = dy,
                            )
                            latestOnStateChange(updated)
                        },
                    )
                },
        ) {
            val screenCorners = state.computeCornerPairs().map { (cx, cy) ->
                val (sx, sy) = transform.canvasToScreen(cx, cy)
                Offset(sx, sy)
            }
            if (screenCorners.size != 4) return@Canvas

            val tl = screenCorners[0]
            val tr = screenCorners[1]
            val br = screenCorners[2]
            val bl = screenCorners[3]

            // Subtle 3x3 interior alignment grid
            val gridColor = primaryColor.copy(alpha = 0.28f)
            for (i in 1..2) {
                val f = i / 3f
                val topPt = lerpOffset(tl, tr, f)
                val botPt = lerpOffset(bl, br, f)
                val leftPt = lerpOffset(tl, bl, f)
                val rightPt = lerpOffset(tr, br, f)
                drawLine(gridColor, topPt, botPt, strokeWidth = 1.dp.toPx())
                drawLine(gridColor, leftPt, rightPt, strokeWidth = 1.dp.toPx())
            }

            // Outer quad outline (dark halo + primary crisp border)
            val quadPath = Path().apply {
                moveTo(tl.x, tl.y)
                lineTo(tr.x, tr.y)
                lineTo(br.x, br.y)
                lineTo(bl.x, bl.y)
                close()
            }
            drawPath(quadPath, color = Color(0x66000000), style = Stroke(width = 3.5.dp.toPx()))
            drawPath(quadPath, color = primaryColor, style = Stroke(width = 2.dp.toPx()))

            // Rotation stem + knob (Uniform & Free modes)
            if (state.mode != TransformMode.DISTORT) {
                val topMid = midpoint(tl, tr)
                val knobPos = computeRotateKnobScreenPos(screenCorners, knobOffsetPx)
                drawLine(primaryColor, topMid, knobPos, strokeWidth = 2.dp.toPx())
                val knobR = if (activeHandle == TransformHandle.ROTATE_KNOB) 11.dp.toPx() else 9.dp.toPx()
                drawCircle(color = handleFillColor, radius = knobR, center = knobPos)
                drawCircle(
                    color = primaryColor,
                    radius = knobR,
                    center = knobPos,
                    style = Stroke(width = 2.2.dp.toPx()),
                )
            }

            // Edge midpoint handles
            val edgeCenters = listOf(
                midpoint(tl, tr) to TransformHandle.EDGE_TOP,
                midpoint(tr, br) to TransformHandle.EDGE_RIGHT,
                midpoint(br, bl) to TransformHandle.EDGE_BOTTOM,
                midpoint(bl, tl) to TransformHandle.EDGE_LEFT,
            )
            for ((pt, handle) in edgeCenters) {
                val r = if (activeHandle == handle) 7.5.dp.toPx() else 5.5.dp.toPx()
                drawCircle(color = handleFillColor, radius = r, center = pt)
                drawCircle(color = primaryColor, radius = r, center = pt, style = Stroke(width = 2.dp.toPx()))
            }

            // 4 corner handles
            val cornerHandles = listOf(
                tl to TransformHandle.CORNER_TL,
                tr to TransformHandle.CORNER_TR,
                br to TransformHandle.CORNER_BR,
                bl to TransformHandle.CORNER_BL,
            )
            for ((pt, handle) in cornerHandles) {
                val r = if (activeHandle == handle) 10.dp.toPx() else 8.dp.toPx()
                drawCircle(color = handleFillColor, radius = r, center = pt)
                drawCircle(color = primaryColor, radius = r, center = pt, style = Stroke(width = 2.5.dp.toPx()))
            }
        }

        // Floating bottom bar
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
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
                TransformModeChip(
                    label = labels.uniform,
                    selected = state.mode == TransformMode.UNIFORM,
                    onClick = { onStateChange(state.withMode(TransformMode.UNIFORM)) },
                )
                TransformModeChip(
                    label = labels.free,
                    selected = state.mode == TransformMode.FREE,
                    onClick = { onStateChange(state.withMode(TransformMode.FREE)) },
                )
                TransformModeChip(
                    label = labels.distort,
                    selected = state.mode == TransformMode.DISTORT,
                    onClick = { onStateChange(state.withMode(TransformMode.DISTORT)) },
                )

                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .size(width = 1.dp, height = 24.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )

                TransformIconAction(
                    label = labels.flipH,
                    icon = Icons.Rounded.Flip,
                    onClick = { onStateChange(state.applyFlipH()) },
                )
                TransformIconAction(
                    label = labels.flipV,
                    icon = Icons.Rounded.Flip,
                    onClick = { onStateChange(state.applyFlipV()) },
                )
                TransformIconAction(
                    label = labels.rotate90,
                    icon = Icons.Rounded.RotateRight,
                    onClick = { onStateChange(state.applyRotate90()) },
                )
                TransformIconAction(
                    label = labels.reset,
                    icon = Icons.Rounded.RestartAlt,
                    onClick = { onStateChange(state.reset()) },
                )

                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .size(width = 1.dp, height = 24.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )

                TransformIconAction(
                    label = labels.cancel,
                    icon = Icons.Rounded.Close,
                    onClick = onCancel,
                )
                TransformPrimaryAction(
                    label = labels.apply,
                    icon = Icons.Rounded.Check,
                    onClick = onApply,
                )
            }
        }
    }
}

private fun applyTransformDrag(
    base: LayerTransformState,
    handle: TransformHandle,
    startCanvas: Pair<Float, Float>,
    currCanvas: Pair<Float, Float>,
    dx: Float,
    dy: Float,
): LayerTransformState {
    if (base.mode == TransformMode.DISTORT) {
        val corners = if (base.distortCorners.size == 4) {
            base.distortCorners.toMutableList()
        } else {
            base.computeCornerPairs().toMutableList()
        }
        when (handle) {
            TransformHandle.BODY -> {
                for (i in 0..3) {
                    corners[i] = Pair(corners[i].first + dx, corners[i].second + dy)
                }
            }
            TransformHandle.CORNER_TL -> corners[0] = Pair(corners[0].first + dx, corners[0].second + dy)
            TransformHandle.CORNER_TR -> corners[1] = Pair(corners[1].first + dx, corners[1].second + dy)
            TransformHandle.CORNER_BR -> corners[2] = Pair(corners[2].first + dx, corners[2].second + dy)
            TransformHandle.CORNER_BL -> corners[3] = Pair(corners[3].first + dx, corners[3].second + dy)
            TransformHandle.EDGE_TOP -> {
                corners[0] = Pair(corners[0].first + dx, corners[0].second + dy)
                corners[1] = Pair(corners[1].first + dx, corners[1].second + dy)
            }
            TransformHandle.EDGE_RIGHT -> {
                corners[1] = Pair(corners[1].first + dx, corners[1].second + dy)
                corners[2] = Pair(corners[2].first + dx, corners[2].second + dy)
            }
            TransformHandle.EDGE_BOTTOM -> {
                corners[2] = Pair(corners[2].first + dx, corners[2].second + dy)
                corners[3] = Pair(corners[3].first + dx, corners[3].second + dy)
            }
            TransformHandle.EDGE_LEFT -> {
                corners[3] = Pair(corners[3].first + dx, corners[3].second + dy)
                corners[0] = Pair(corners[0].first + dx, corners[0].second + dy)
            }
            else -> return base
        }
        return base.copy(distortCorners = corners)
    }

    // UNIFORM or FREE affine transform
    val centerX = base.pivotX + base.tx
    val centerY = base.pivotY + base.ty

    return when (handle) {
        TransformHandle.BODY -> base.copy(tx = base.tx + dx, ty = base.ty + dy)

        TransformHandle.ROTATE_KNOB -> {
            val startAngle = atan2(startCanvas.second - centerY, startCanvas.first - centerX)
            val currAngle = atan2(currCanvas.second - centerY, currCanvas.first - centerX)
            var delta = currAngle - startAngle
            val twoPi = (2.0 * PI).toFloat()
            while (delta > PI) delta -= twoPi
            while (delta <= -PI) delta += twoPi
            base.copy(rotationRad = base.rotationRad + delta)
        }

        TransformHandle.CORNER_TL,
        TransformHandle.CORNER_TR,
        TransformHandle.CORNER_BR,
        TransformHandle.CORNER_BL,
        -> {
            if (base.mode == TransformMode.UNIFORM) {
                val startDist = hypot(startCanvas.first - centerX, startCanvas.second - centerY).coerceAtLeast(8f)
                val currDist = hypot(currCanvas.first - centerX, currCanvas.second - centerY).coerceAtLeast(4f)
                val factor = (currDist / startDist).coerceIn(0.05f, 12f)
                base.copy(
                    scaleX = (base.scaleX * factor).coerceIn(0.05f, 12f),
                    scaleY = (base.scaleY * factor).coerceIn(0.05f, 12f),
                )
            } else {
                val cosR = cos(-base.rotationRad)
                val sinR = sin(-base.rotationRad)
                val sx0 = (startCanvas.first - centerX) * cosR - (startCanvas.second - centerY) * sinR
                val sy0 = (startCanvas.first - centerX) * sinR + (startCanvas.second - centerY) * cosR
                val sx1 = (currCanvas.first - centerX) * cosR - (currCanvas.second - centerY) * sinR
                val sy1 = (currCanvas.first - centerX) * sinR + (currCanvas.second - centerY) * cosR
                val fx = if (kotlin.math.abs(sx0) > 6f) (sx1 / sx0).coerceIn(0.05f, 12f) else 1f
                val fy = if (kotlin.math.abs(sy0) > 6f) (sy1 / sy0).coerceIn(0.05f, 12f) else 1f
                base.copy(
                    scaleX = (base.scaleX * fx).coerceIn(0.05f, 12f),
                    scaleY = (base.scaleY * fy).coerceIn(0.05f, 12f),
                )
            }
        }

        TransformHandle.EDGE_LEFT,
        TransformHandle.EDGE_RIGHT,
        -> {
            val cosR = cos(-base.rotationRad)
            val sinR = sin(-base.rotationRad)
            val sx0 = (startCanvas.first - centerX) * cosR - (startCanvas.second - centerY) * sinR
            val sx1 = (currCanvas.first - centerX) * cosR - (currCanvas.second - centerY) * sinR
            val fx = if (kotlin.math.abs(sx0) > 6f) (sx1 / sx0).coerceIn(0.05f, 12f) else 1f
            if (base.mode == TransformMode.UNIFORM) {
                base.copy(
                    scaleX = (base.scaleX * fx).coerceIn(0.05f, 12f),
                    scaleY = (base.scaleY * fx).coerceIn(0.05f, 12f),
                )
            } else {
                base.copy(scaleX = (base.scaleX * fx).coerceIn(0.05f, 12f))
            }
        }

        TransformHandle.EDGE_TOP,
        TransformHandle.EDGE_BOTTOM,
        -> {
            val cosR = cos(-base.rotationRad)
            val sinR = sin(-base.rotationRad)
            val sy0 = (startCanvas.first - centerX) * sinR + (startCanvas.second - centerY) * cosR
            val sy1 = (currCanvas.first - centerX) * sinR + (currCanvas.second - centerY) * cosR
            val fy = if (kotlin.math.abs(sy0) > 6f) (sy1 / sy0).coerceIn(0.05f, 12f) else 1f
            if (base.mode == TransformMode.UNIFORM) {
                base.copy(
                    scaleX = (base.scaleX * fy).coerceIn(0.05f, 12f),
                    scaleY = (base.scaleY * fy).coerceIn(0.05f, 12f),
                )
            } else {
                base.copy(scaleY = (base.scaleY * fy).coerceIn(0.05f, 12f))
            }
        }

        TransformHandle.NONE -> base
    }
}

private fun computeRotateKnobScreenPos(corners: List<Offset>, stemPx: Float): Offset {
    if (corners.size < 4) return Offset.Zero
    val tl = corners[0]
    val tr = corners[1]
    val topMid = midpoint(tl, tr)
    val ex = tr.x - tl.x
    val ey = tr.y - tl.y
    val len = hypot(ex, ey).coerceAtLeast(1f)
    // Outward normal pointing "up" from the top edge
    val nx = ey / len
    val ny = -ex / len
    return Offset(topMid.x + nx * stemPx, topMid.y + ny * stemPx)
}

private fun midpoint(a: Offset, b: Offset): Offset = Offset((a.x + b.x) * 0.5f, (a.y + b.y) * 0.5f)
private fun lerpOffset(a: Offset, b: Offset, f: Float): Offset =
    Offset(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)
private fun dist(a: Offset, b: Offset): Float = hypot(a.x - b.x, a.y - b.y)

@Composable
private fun TransformModeChip(
    label: String,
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
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun TransformIconAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun TransformPrimaryAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.primary)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
