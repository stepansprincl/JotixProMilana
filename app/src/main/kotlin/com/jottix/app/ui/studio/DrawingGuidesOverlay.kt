package com.jottix.app.ui.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.RestartAlt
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jottix.app.R
import com.jottix.app.domain.guides.DrawingGuideConfig
import com.jottix.app.domain.guides.GuideMode
import com.jottix.app.domain.guides.NormalizedPoint
import com.jottix.app.engine.gl.CanvasTransform
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private enum class GuideDragHandle {
    NONE,
    SYMMETRY_CENTER,
    VP1,
    VP2,
}

/**
 * Optional localized labels for the guide edit banner inside [DrawingGuidesOverlay].
 */
data class DrawingGuidesOverlayLabels(
    val editingBanner: String = "Drag guide handles",
    val reset: String = "Reset",
)

/**
 * Hardware-accelerated Compose overlay rendering crisp anti-aliased visual drawing guides
 * mapped cleanly through [CanvasTransform.canvasToScreen]:
 * - 2D Grid (adaptive subdivision so dense grids stay clean when zoomed out)
 * - Vertical, Horizontal, Quadrant, and Radial Symmetry axes (with kaleidoscope bisectors)
 * - 1-Point & 2-Point Perspective horizon lines and radiating rays
 * - Interactive draggable Vanishing Point & Symmetry Origin handles when [isEditingGuides] is true
 *
 * When [isEditingGuides] is false, no pointer handlers are attached so stylus & touch events
 * pass directly to the underlying OpenGL canvas surface.
 */
@Composable
fun DrawingGuidesOverlay(
    config: DrawingGuideConfig,
    transform: CanvasTransform,
    isEditingGuides: Boolean = false,
    onConfigChange: (DrawingGuideConfig) -> Unit = {},
    onExitEditMode: () -> Unit = {},
    labels: DrawingGuidesOverlayLabels = DrawingGuidesOverlayLabels(),
    modifier: Modifier = Modifier,
) {
    if (config.mode == GuideMode.NONE) return

    val density = LocalDensity.current
    val hitRadiusPx = with(density) { 40.dp.toPx() }

    val latestConfig by rememberUpdatedState(config)
    val latestTransform by rememberUpdatedState(transform)
    val latestOnConfigChange by rememberUpdatedState(onConfigChange)

    var activeHandle by remember { mutableStateOf(GuideDragHandle.NONE) }

    val primaryColor = Color(0xFF4C9AFF)
    val vp1Color = Color(0xFF22D3EE)
    val vp2Color = Color(0xFFA78BFA)
    val horizonColor = Color(0xFFFFB74D)

    val editGestureModifier = if (isEditingGuides) {
        Modifier.pointerInput(config.mode) {
            detectDragGestures(
                onDragStart = { startOffset ->
                    val cfg = latestConfig
                    val tr = latestTransform
                    val w = tr.canvasWidth.coerceAtLeast(1)
                    val h = tr.canvasHeight.coerceAtLeast(1)

                    activeHandle = when {
                        cfg.mode == GuideMode.PERSPECTIVE_2PT -> {
                            val (vp1x, vp1y) = tr.canvasToScreen(
                                cfg.vanishingPoint1Norm.toCanvasX(w),
                                cfg.vanishingPoint1Norm.toCanvasY(h),
                            )
                            val (vp2x, vp2y) = tr.canvasToScreen(
                                cfg.vanishingPoint2Norm.toCanvasX(w),
                                cfg.vanishingPoint2Norm.toCanvasY(h),
                            )
                            val d1 = hypot(startOffset.x - vp1x, startOffset.y - vp1y)
                            val d2 = hypot(startOffset.x - vp2x, startOffset.y - vp2y)
                            when {
                                d1 <= hitRadiusPx && d1 <= d2 -> GuideDragHandle.VP1
                                d2 <= hitRadiusPx -> GuideDragHandle.VP2
                                else -> GuideDragHandle.NONE
                            }
                        }

                        cfg.mode == GuideMode.PERSPECTIVE_1PT -> {
                            val (vp1x, vp1y) = tr.canvasToScreen(
                                cfg.vanishingPoint1Norm.toCanvasX(w),
                                cfg.vanishingPoint1Norm.toCanvasY(h),
                            )
                            if (hypot(startOffset.x - vp1x, startOffset.y - vp1y) <= hitRadiusPx) {
                                GuideDragHandle.VP1
                            } else {
                                GuideDragHandle.NONE
                            }
                        }

                        cfg.isSymmetryMode -> {
                            val (cx, cy) = tr.canvasToScreen(
                                cfg.centerXNorm * w,
                                cfg.centerYNorm * h,
                            )
                            if (hypot(startOffset.x - cx, startOffset.y - cy) <= hitRadiusPx) {
                                GuideDragHandle.SYMMETRY_CENTER
                            } else {
                                GuideDragHandle.NONE
                            }
                        }

                        else -> GuideDragHandle.NONE
                    }
                },
                onDragEnd = { activeHandle = GuideDragHandle.NONE },
                onDragCancel = { activeHandle = GuideDragHandle.NONE },
                onDrag = { change, _ ->
                    if (activeHandle == GuideDragHandle.NONE) return@detectDragGestures
                    change.consume()
                    val cfg = latestConfig
                    val tr = latestTransform
                    val w = tr.canvasWidth.coerceAtLeast(1).toFloat()
                    val h = tr.canvasHeight.coerceAtLeast(1).toFloat()
                    val (canvasX, canvasY) = tr.screenToCanvas(change.position.x, change.position.y)
                    val normX = canvasX / w
                    val normY = canvasY / h

                    val updated = when (activeHandle) {
                        GuideDragHandle.VP1 -> {
                            if (cfg.mode == GuideMode.PERSPECTIVE_2PT) {
                                // Keep horizon level by default? Allow free 2D drag for tilted horizons too!
                                cfg.copy(vanishingPoint1Norm = NormalizedPoint(normX, normY))
                            } else {
                                cfg.copy(vanishingPoint1Norm = NormalizedPoint(normX, normY))
                            }
                        }

                        GuideDragHandle.VP2 -> {
                            cfg.copy(vanishingPoint2Norm = NormalizedPoint(normX, normY))
                        }

                        GuideDragHandle.SYMMETRY_CENTER -> {
                            cfg.copy(
                                centerXNorm = normX.coerceIn(0.05f, 0.95f),
                                centerYNorm = normY.coerceIn(0.05f, 0.95f),
                            )
                        }

                        GuideDragHandle.NONE -> cfg
                    }.clamped()

                    latestOnConfigChange(updated)
                },
            )
        }
    } else {
        Modifier
    }

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .then(editGestureModifier),
        ) {
            val canvasW = transform.canvasWidth.coerceAtLeast(1).toFloat()
            val canvasH = transform.canvasHeight.coerceAtLeast(1).toFloat()
            val alpha = config.opacity.coerceIn(DrawingGuideConfig.MIN_OPACITY, DrawingGuideConfig.MAX_OPACITY)

            // Build screen-space quad of the artwork boundaries so guides stay cleanly clipped inside canvas
            val (tlX, tlY) = transform.canvasToScreen(0f, 0f)
            val (trX, trY) = transform.canvasToScreen(canvasW, 0f)
            val (brX, brY) = transform.canvasToScreen(canvasW, canvasH)
            val (blX, blY) = transform.canvasToScreen(0f, canvasH)

            val canvasClip = Path().apply {
                moveTo(tlX, tlY)
                lineTo(trX, trY)
                lineTo(brX, brY)
                lineTo(blX, blY)
                close()
            }

            clipPath(canvasClip) {
                when (config.mode) {
                    GuideMode.GRID_2D -> {
                        drawGrid2D(
                            config = config,
                            transform = transform,
                            canvasW = canvasW,
                            canvasH = canvasH,
                            color = primaryColor,
                            alpha = alpha,
                        )
                    }

                    GuideMode.SYMMETRY_VERTICAL -> {
                        val cx = config.centerXNorm.coerceIn(0f, 1f) * canvasW
                        drawCanvasLine(
                            transform = transform,
                            x1 = cx,
                            y1 = 0f,
                            x2 = cx,
                            y2 = canvasH,
                            color = primaryColor.copy(alpha = (alpha * 1.15f).coerceAtMost(1f)),
                            strokeWidthPx = 2.dp.toPx(),
                            withContrastHalo = true,
                        )
                    }

                    GuideMode.SYMMETRY_HORIZONTAL -> {
                        val cy = config.centerYNorm.coerceIn(0f, 1f) * canvasH
                        drawCanvasLine(
                            transform = transform,
                            x1 = 0f,
                            y1 = cy,
                            x2 = canvasW,
                            y2 = cy,
                            color = primaryColor.copy(alpha = (alpha * 1.15f).coerceAtMost(1f)),
                            strokeWidthPx = 2.dp.toPx(),
                            withContrastHalo = true,
                        )
                    }

                    GuideMode.SYMMETRY_QUADRANT -> {
                        val cx = config.centerXNorm.coerceIn(0f, 1f) * canvasW
                        val cy = config.centerYNorm.coerceIn(0f, 1f) * canvasH
                        val axisColor = primaryColor.copy(alpha = (alpha * 1.15f).coerceAtMost(1f))
                        val strokePx = 1.9.dp.toPx()
                        drawCanvasLine(transform, cx, 0f, cx, canvasH, axisColor, strokePx, withContrastHalo = true)
                        drawCanvasLine(transform, 0f, cy, canvasW, cy, axisColor, strokePx, withContrastHalo = true)
                    }

                    GuideMode.SYMMETRY_RADIAL -> {
                        drawRadialSymmetry(
                            config = config,
                            transform = transform,
                            canvasW = canvasW,
                            canvasH = canvasH,
                            color = primaryColor,
                            alpha = alpha,
                        )
                    }

                    GuideMode.PERSPECTIVE_1PT -> {
                        drawPerspective1Pt(
                            config = config,
                            transform = transform,
                            canvasW = canvasW,
                            canvasH = canvasH,
                            rayColor = vp1Color,
                            horizonColor = horizonColor,
                            alpha = alpha,
                        )
                    }

                    GuideMode.PERSPECTIVE_2PT -> {
                        drawPerspective2Pt(
                            config = config,
                            transform = transform,
                            canvasW = canvasW,
                            canvasH = canvasH,
                            vp1Color = vp1Color,
                            vp2Color = vp2Color,
                            horizonColor = horizonColor,
                            alpha = alpha,
                        )
                    }

                    GuideMode.NONE -> Unit
                }
            }

            // Draw unclipped center / vanishing point markers & interactive handles
            when {
                config.isSymmetryMode -> {
                    val (sx, sy) = transform.canvasToScreen(
                        config.centerXNorm * canvasW,
                        config.centerYNorm * canvasH,
                    )
                    drawGuideNode(
                        center = Offset(sx, sy),
                        color = primaryColor,
                        isEditing = isEditingGuides,
                        isActive = activeHandle == GuideDragHandle.SYMMETRY_CENTER,
                        alpha = alpha,
                    )
                }

                config.mode == GuideMode.PERSPECTIVE_1PT -> {
                    val (sx, sy) = transform.canvasToScreen(
                        config.vanishingPoint1Norm.toCanvasX(transform.canvasWidth),
                        config.vanishingPoint1Norm.toCanvasY(transform.canvasHeight),
                    )
                    drawGuideNode(
                        center = Offset(sx, sy),
                        color = vp1Color,
                        isEditing = isEditingGuides,
                        isActive = activeHandle == GuideDragHandle.VP1,
                        alpha = alpha,
                    )
                }

                config.mode == GuideMode.PERSPECTIVE_2PT -> {
                    val (sx1, sy1) = transform.canvasToScreen(
                        config.vanishingPoint1Norm.toCanvasX(transform.canvasWidth),
                        config.vanishingPoint1Norm.toCanvasY(transform.canvasHeight),
                    )
                    val (sx2, sy2) = transform.canvasToScreen(
                        config.vanishingPoint2Norm.toCanvasX(transform.canvasWidth),
                        config.vanishingPoint2Norm.toCanvasY(transform.canvasHeight),
                    )
                    // Subtle unclipped horizon segment linking off-canvas handles while editing
                    if (isEditingGuides) {
                        drawLine(
                            color = horizonColor.copy(alpha = 0.55f),
                            start = Offset(sx1, sy1),
                            end = Offset(sx2, sy2),
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                        )
                    }
                    drawGuideNode(
                        center = Offset(sx1, sy1),
                        color = vp1Color,
                        isEditing = isEditingGuides,
                        isActive = activeHandle == GuideDragHandle.VP1,
                        alpha = alpha,
                    )
                    drawGuideNode(
                        center = Offset(sx2, sy2),
                        color = vp2Color,
                        isEditing = isEditingGuides,
                        isActive = activeHandle == GuideDragHandle.VP2,
                        alpha = alpha,
                    )
                }
            }
        }

        // Compact floating Edit Guide control bar when Guide Edit mode is active
        if (isEditingGuides) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 22.dp)
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), RoundedCornerShape(20.dp)),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 10.dp,
                shadowElevation = 10.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = labels.editingBanner,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .clickable {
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
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = labels.reset,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = labels.reset,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .clickable(onClick = onExitEditMode)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = stringResource(R.string.done),
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onPrimary,
                        )
                        Text(
                            text = stringResource(R.string.done),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawGrid2D(
    config: DrawingGuideConfig,
    transform: CanvasTransform,
    canvasW: Float,
    canvasH: Float,
    color: Color,
    alpha: Float,
) {
    var spacing = config.gridSpacingPx.coerceIn(
        DrawingGuideConfig.MIN_GRID_SPACING_PX,
        DrawingGuideConfig.MAX_GRID_SPACING_PX,
    )
    // Adaptively coarsen grid step when zoomed way out so lines stay crisp & fast
    val minScreenStep = 10.dp.toPx()
    while (spacing * transform.scale < minScreenStep && spacing < maxOf(canvasW, canvasH)) {
        spacing *= 2f
    }

    val minorColor = color.copy(alpha = (alpha * 0.65f).coerceIn(0.05f, 1f))
    val majorColor = color.copy(alpha = (alpha * 0.95f).coerceIn(0.08f, 1f))
    val minorStroke = 0.85.dp.toPx()
    val majorStroke = 1.4.dp.toPx()

    var idx = 0
    var x = 0f
    while (x <= canvasW + 0.5f) {
        val isMajor = idx % 4 == 0
        drawCanvasLine(
            transform = transform,
            x1 = x,
            y1 = 0f,
            x2 = x,
            y2 = canvasH,
            color = if (isMajor) majorColor else minorColor,
            strokeWidthPx = if (isMajor) majorStroke else minorStroke,
        )
        idx++
        x = idx * spacing
    }

    idx = 0
    var y = 0f
    while (y <= canvasH + 0.5f) {
        val isMajor = idx % 4 == 0
        drawCanvasLine(
            transform = transform,
            x1 = 0f,
            y1 = y,
            x2 = canvasW,
            y2 = y,
            color = if (isMajor) majorColor else minorColor,
            strokeWidthPx = if (isMajor) majorStroke else minorStroke,
        )
        idx++
        y = idx * spacing
    }
}

private fun DrawScope.drawRadialSymmetry(
    config: DrawingGuideConfig,
    transform: CanvasTransform,
    canvasW: Float,
    canvasH: Float,
    color: Color,
    alpha: Float,
) {
    val cx = config.centerXNorm.coerceIn(0f, 1f) * canvasW
    val cy = config.centerYNorm.coerceIn(0f, 1f) * canvasH
    val n = config.radialSegments.coerceIn(
        DrawingGuideConfig.MIN_RADIAL_SEGMENTS,
        DrawingGuideConfig.MAX_RADIAL_SEGMENTS,
    )
    val radius = hypot(canvasW, canvasH) * 1.15f
    val step = (2.0 * PI / n)
    val startAngle = -PI * 0.5 // Aligns primary mirror axis with vertical spoke x = cx

    val primarySpokeColor = color.copy(alpha = (alpha * 1.05f).coerceAtMost(1f))
    val bisectorColor = color.copy(alpha = (alpha * 0.55f).coerceAtMost(1f))
    val primaryStroke = 1.6.dp.toPx()
    val bisectorStroke = 1.dp.toPx()
    val dash = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))

    for (k in 0 until n) {
        val angle = startAngle + k * step
        val ex = cx + cos(angle).toFloat() * radius
        val ey = cy + sin(angle).toFloat() * radius
        drawCanvasLine(
            transform = transform,
            x1 = cx,
            y1 = cy,
            x2 = ex,
            y2 = ey,
            color = primarySpokeColor,
            strokeWidthPx = primaryStroke,
            withContrastHalo = true,
        )

        // When kaleidoscope dihedral reflection is enabled, show bisector mirror planes faintly
        if (!config.radialRotationalOnly) {
            val halfAngle = angle + step * 0.5
            val bx = cx + cos(halfAngle).toFloat() * radius
            val by = cy + sin(halfAngle).toFloat() * radius
            drawCanvasLine(
                transform = transform,
                x1 = cx,
                y1 = cy,
                x2 = bx,
                y2 = by,
                color = bisectorColor,
                strokeWidthPx = bisectorStroke,
                pathEffect = dash,
            )
        }
    }
}

private fun DrawScope.drawPerspective1Pt(
    config: DrawingGuideConfig,
    transform: CanvasTransform,
    canvasW: Float,
    canvasH: Float,
    rayColor: Color,
    horizonColor: Color,
    alpha: Float,
) {
    val vpX = config.vanishingPoint1Norm.toCanvasX(transform.canvasWidth)
    val vpY = config.vanishingPoint1Norm.toCanvasY(transform.canvasHeight)
    val maxReach = hypot(canvasW, canvasH) * 3f

    // Radiating perspective rays every 15 degrees
    val rayCount = 24
    val step = (2.0 * PI) / rayCount
    val strokePx = 1.1.dp.toPx()
    val lineColor = rayColor.copy(alpha = (alpha * 0.85f).coerceIn(0.06f, 1f))

    for (i in 0 until rayCount) {
        val angle = i * step
        val ex = vpX + cos(angle).toFloat() * maxReach
        val ey = vpY + sin(angle).toFloat() * maxReach
        drawCanvasLine(transform, vpX, vpY, ex, ey, lineColor, strokePx)
    }

    // Horizon line through VP1.y
    drawCanvasLine(
        transform = transform,
        x1 = -canvasW,
        y1 = vpY,
        x2 = canvasW * 2f,
        y2 = vpY,
        color = horizonColor.copy(alpha = (alpha * 1.15f).coerceAtMost(1f)),
        strokeWidthPx = 1.8.dp.toPx(),
        withContrastHalo = true,
    )
}

private fun DrawScope.drawPerspective2Pt(
    config: DrawingGuideConfig,
    transform: CanvasTransform,
    canvasW: Float,
    canvasH: Float,
    vp1Color: Color,
    vp2Color: Color,
    horizonColor: Color,
    alpha: Float,
) {
    val vp1X = config.vanishingPoint1Norm.toCanvasX(transform.canvasWidth)
    val vp1Y = config.vanishingPoint1Norm.toCanvasY(transform.canvasHeight)
    val vp2X = config.vanishingPoint2Norm.toCanvasX(transform.canvasWidth)
    val vp2Y = config.vanishingPoint2Norm.toCanvasY(transform.canvasHeight)

    val maxReach = hypot(canvasW, canvasH) * 3.5f
    val rayCount = 20
    val step = (2.0 * PI) / rayCount
    val strokePx = 1.05.dp.toPx()
    val c1 = vp1Color.copy(alpha = (alpha * 0.8f).coerceIn(0.06f, 1f))
    val c2 = vp2Color.copy(alpha = (alpha * 0.8f).coerceIn(0.06f, 1f))

    for (i in 0 until rayCount) {
        val angle = i * step
        val dx = cos(angle).toFloat() * maxReach
        val dy = sin(angle).toFloat() * maxReach
        drawCanvasLine(transform, vp1X, vp1Y, vp1X + dx, vp1Y + dy, c1, strokePx)
        drawCanvasLine(transform, vp2X, vp2Y, vp2X + dx, vp2Y + dy, c2, strokePx)
    }

    // Infinite horizon line passing through VP1 and VP2
    val hx = vp2X - vp1X
    val hy = vp2Y - vp1Y
    val hLen = hypot(hx, hy)
    val ux = if (hLen >= 1f) hx / hLen else 1f
    val uy = if (hLen >= 1f) hy / hLen else 0f
    drawCanvasLine(
        transform = transform,
        x1 = vp1X - ux * maxReach,
        y1 = vp1Y - uy * maxReach,
        x2 = vp1X + ux * maxReach,
        y2 = vp1Y + uy * maxReach,
        color = horizonColor.copy(alpha = (alpha * 1.15f).coerceAtMost(1f)),
        strokeWidthPx = 1.8.dp.toPx(),
        withContrastHalo = true,
    )
}

private fun DrawScope.drawCanvasLine(
    transform: CanvasTransform,
    x1: Float,
    y1: Float,
    x2: Float,
    y2: Float,
    color: Color,
    strokeWidthPx: Float,
    pathEffect: PathEffect? = null,
    withContrastHalo: Boolean = false,
) {
    val (sx1, sy1) = transform.canvasToScreen(x1, y1)
    val (sx2, sy2) = transform.canvasToScreen(x2, y2)
    val start = Offset(sx1, sy1)
    val end = Offset(sx2, sy2)
    if (withContrastHalo) {
        drawLine(
            color = Color.Black.copy(alpha = color.alpha * 0.45f),
            start = start,
            end = end,
            strokeWidth = strokeWidthPx + 1.5.dp.toPx(),
            cap = StrokeCap.Round,
            pathEffect = pathEffect,
        )
    }
    drawLine(
        color = color,
        start = start,
        end = end,
        strokeWidth = strokeWidthPx,
        cap = StrokeCap.Round,
        pathEffect = pathEffect,
    )
}

private fun DrawScope.drawGuideNode(
    center: Offset,
    color: Color,
    isEditing: Boolean,
    isActive: Boolean,
    alpha: Float,
) {
    if (isEditing) {
        val outerR = if (isActive) 18.dp.toPx() else 14.dp.toPx()
        // Outer glow halo
        drawCircle(
            color = color.copy(alpha = if (isActive) 0.34f else 0.2f),
            radius = outerR + 6.dp.toPx(),
            center = center,
        )
        // Crisp dark + white + colored handle knob
        drawCircle(
            color = Color(0xFF14161B).copy(alpha = 0.85f),
            radius = outerR,
            center = center,
        )
        drawCircle(
            color = color,
            radius = outerR,
            center = center,
            style = Stroke(width = 2.5.dp.toPx()),
        )
        drawCircle(
            color = Color.White,
            radius = 4.dp.toPx(),
            center = center,
        )
    } else {
        // Subtle non-intrusive node indicator during drawing
        val r = 5.dp.toPx()
        drawCircle(
            color = Color.Black.copy(alpha = alpha * 0.55f),
            radius = r + 1.dp.toPx(),
            center = center,
            style = Stroke(width = 1.6.dp.toPx()),
        )
        drawCircle(
            color = color.copy(alpha = (alpha * 1.1f).coerceAtMost(1f)),
            radius = r,
            center = center,
            style = Stroke(width = 1.6.dp.toPx()),
        )
    }
}
