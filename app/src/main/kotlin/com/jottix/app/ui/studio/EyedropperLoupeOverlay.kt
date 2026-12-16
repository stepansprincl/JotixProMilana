package com.jottix.app.ui.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.jottix.app.engine.input.EyedropperLoupeState
import kotlin.math.roundToInt

/**
 * Procreate-style floating circular eyedropper loupe displayed ~72dp above the finger touch point.
 * Shows a thick split color ring (top = newly sampled color, bottom = previous active color),
 * crisp dual-contrast light/dark borders, a HEX readout pill, and a subtle precision crosshair
 * right at the exact sample coordinate.
 *
 * Non-interactive (does not consume pointer events) so live dragging continues smoothly underneath.
 */
@Composable
fun EyedropperLoupeOverlay(
    loupeState: EyedropperLoupeState,
    sampledColorArgb: Int,
    previousColorArgb: Int,
    modifier: Modifier = Modifier,
) {
    if (!loupeState.visible) return

    val density = LocalDensity.current
    val sampledColor = Color(sampledColorArgb)
    val previousColor = Color(previousColorArgb)
    val hexText = remember(sampledColorArgb) {
        String.format("#%06X", sampledColorArgb and 0xFFFFFF)
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }

        val liftPx = with(density) { 72.dp.toPx() }
        val ringThicknessPx = with(density) { 16.dp.toPx() }
        val ringMidRadiusPx = with(density) { 35.dp.toPx() }
        val outerRadiusPx = ringMidRadiusPx + ringThicknessPx * 0.5f
        val innerRadiusPx = ringMidRadiusPx - ringThicknessPx * 0.5f
        val edgeMarginPx = with(density) { 18.dp.toPx() }
        val topSafeMarginPx = with(density) { 44.dp.toPx() }
        val pillWidthPx = with(density) { 96.dp.toPx() }
        val pillHeightPx = with(density) { 26.dp.toPx() }
        val pillGapPx = with(density) { 8.dp.toPx() }

        val sampleX = loupeState.screenX.coerceIn(0f, maxWidthPx)
        val sampleY = loupeState.screenY.coerceIn(0f, maxHeightPx)

        // Position loupe ~72dp above finger; if too close to top edge, flip below finger so finger never hides it
        val desiredTopY = sampleY - liftPx - outerRadiusPx
        val placeBelow = desiredTopY < topSafeMarginPx
        val rawCenterY = if (placeBelow) {
            sampleY + liftPx + outerRadiusPx
        } else {
            sampleY - liftPx - outerRadiusPx * 0.35f
        }
        val loupeCenterX = sampleX.coerceIn(
            outerRadiusPx + edgeMarginPx,
            (maxWidthPx - outerRadiusPx - edgeMarginPx).coerceAtLeast(outerRadiusPx + edgeMarginPx),
        )
        val loupeCenterY = rawCenterY.coerceIn(
            outerRadiusPx + edgeMarginPx,
            (maxHeightPx - outerRadiusPx - pillHeightPx - pillGapPx - edgeMarginPx).coerceAtLeast(outerRadiusPx + edgeMarginPx),
        )

        Canvas(modifier = Modifier.fillMaxSize()) {
            val samplePos = Offset(sampleX, sampleY)
            val loupeCenter = Offset(loupeCenterX, loupeCenterY)

            // 1. Subtle precision crosshair at the exact sample coordinate
            val crossOuterR = 6.dp.toPx()
            val crossTickLen = 5.dp.toPx()
            val crossGap = crossOuterR + 2.dp.toPx()

            drawCircle(
                color = Color.Black.copy(alpha = 0.65f),
                radius = crossOuterR + 1.dp.toPx(),
                center = samplePos,
                style = Stroke(width = 2.dp.toPx()),
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.95f),
                radius = crossOuterR,
                center = samplePos,
                style = Stroke(width = 1.5.dp.toPx()),
            )

            // Four subtle dual-contrast crosshair ticks
            val tickOffsets = listOf(
                Pair(Offset(sampleX - crossGap - crossTickLen, sampleY), Offset(sampleX - crossGap, sampleY)),
                Pair(Offset(sampleX + crossGap, sampleY), Offset(sampleX + crossGap + crossTickLen, sampleY)),
                Pair(Offset(sampleX, sampleY - crossGap - crossTickLen), Offset(sampleX, sampleY - crossGap)),
                Pair(Offset(sampleX, sampleY + crossGap), Offset(sampleX, sampleY + crossGap + crossTickLen)),
            )
            tickOffsets.forEach { (start, end) ->
                drawLine(
                    color = Color.Black.copy(alpha = 0.55f),
                    start = start,
                    end = end,
                    strokeWidth = 2.5.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = Color.White.copy(alpha = 0.92f),
                    start = start,
                    end = end,
                    strokeWidth = 1.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            // 2. Soft drop shadow beneath the floating circular loupe
            drawCircle(
                color = Color.Black.copy(alpha = 0.28f),
                radius = outerRadiusPx + 3.dp.toPx(),
                center = Offset(loupeCenter.x, loupeCenter.y + 3.dp.toPx()),
            )

            // 3. Translucent glass interior inside the ring
            drawCircle(
                color = Color(0xFF14161A).copy(alpha = 0.16f),
                radius = innerRadiusPx,
                center = loupeCenter,
            )

            // 4. Split color ring: top half = sampled color, bottom half = previous color
            val arcTopLeft = Offset(
                loupeCenter.x - ringMidRadiusPx,
                loupeCenter.y - ringMidRadiusPx,
            )
            val arcSize = Size(ringMidRadiusPx * 2f, ringMidRadiusPx * 2f)

            // Top arc (180..360 deg): newly sampled color
            drawArc(
                color = sampledColor,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = ringThicknessPx, cap = StrokeCap.Butt),
            )
            // Bottom arc (0..180 deg): previous color
            drawArc(
                color = previousColor,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = ringThicknessPx, cap = StrokeCap.Butt),
            )

            // Clean seam ticks separating top & bottom halves on left and right sides of the ring
            val seamStroke = 1.dp.toPx()
            drawLine(
                color = Color.Black.copy(alpha = 0.35f),
                start = Offset(loupeCenter.x - outerRadiusPx, loupeCenter.y),
                end = Offset(loupeCenter.x - innerRadiusPx, loupeCenter.y),
                strokeWidth = seamStroke,
            )
            drawLine(
                color = Color.Black.copy(alpha = 0.35f),
                start = Offset(loupeCenter.x + innerRadiusPx, loupeCenter.y),
                end = Offset(loupeCenter.x + outerRadiusPx, loupeCenter.y),
                strokeWidth = seamStroke,
            )

            // 5. Dual-contrast outer border (crisp on both dark and light artwork)
            drawCircle(
                color = Color.Black.copy(alpha = 0.6f),
                radius = outerRadiusPx + 1.25.dp.toPx(),
                center = loupeCenter,
                style = Stroke(width = 1.5.dp.toPx()),
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.92f),
                radius = outerRadiusPx,
                center = loupeCenter,
                style = Stroke(width = 1.5.dp.toPx()),
            )

            // Dual-contrast inner border
            drawCircle(
                color = Color.Black.copy(alpha = 0.45f),
                radius = innerRadiusPx - 1.dp.toPx(),
                center = loupeCenter,
                style = Stroke(width = 1.dp.toPx()),
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = innerRadiusPx,
                center = loupeCenter,
                style = Stroke(width = 1.2.dp.toPx()),
            )

            // Tiny center preview dot inside the loupe matching sampled color
            drawCircle(
                color = sampledColor,
                radius = 5.dp.toPx(),
                center = loupeCenter,
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.9f),
                radius = 5.dp.toPx(),
                center = loupeCenter,
                style = Stroke(width = 1.2.dp.toPx()),
            )
        }

        // 6. Floating HEX readout pill right below (or above when placed low) the loupe
        val pillX = (loupeCenterX - pillWidthPx * 0.5f)
            .coerceIn(edgeMarginPx, (maxWidthPx - pillWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx))
        val pillY = if (placeBelow) {
            (loupeCenterY + outerRadiusPx + pillGapPx)
                .coerceAtMost((maxHeightPx - pillHeightPx - edgeMarginPx).coerceAtLeast(edgeMarginPx))
        } else {
            (loupeCenterY - outerRadiusPx - pillHeightPx - pillGapPx)
                .coerceAtLeast(edgeMarginPx)
        }

        Row(
            modifier = Modifier
                .offset { IntOffset(pillX.roundToInt(), pillY.roundToInt()) }
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xE614161B))
                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                .padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(11.dp)
                    .clip(CircleShape)
                    .background(sampledColor)
                    .border(1.dp, Color.White.copy(alpha = 0.85f), CircleShape),
            )
            Text(
                text = hexText,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = Color.White,
            )
        }
    }
}
