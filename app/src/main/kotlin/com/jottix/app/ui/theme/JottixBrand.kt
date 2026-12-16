package com.jottix.app.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Cohesive Jottix brand emblem matching the adaptive launcher icon:
 * deep obsidian squircle badge with ambient studio glow, flowing chromatic "J"
 * precision stylus stroke, white specular nib highlight, and luminous ink droplet.
 */
@Composable
fun JottixLogoMark(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val corner = CornerRadius(w * 0.27f, h * 0.27f)

        // Map the 72x72 adaptive-icon visible crop (x/y 18..90 in 108-space) to 0..w
        fun vx(x: Float): Float = ((x - 18f) / 72f) * w
        fun vy(y: Float): Float = ((y - 18f) / 72f) * h
        val scale = w / 72f

        val clipShape = Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    left = 0f,
                    top = 0f,
                    right = w,
                    bottom = h,
                    cornerRadius = corner,
                ),
            )
        }

        clipPath(clipShape) {
            // 1. Deep studio-obsidian gradient backdrop
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF0E1118),
                        Color(0xFF151B29),
                        Color(0xFF1C2336),
                    ),
                    start = Offset.Zero,
                    end = Offset(w, h),
                ),
                size = Size(w, h),
            )

            // 2. Ambient studio-blue/violet radial glow
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0x455B9BFF),
                        Color(0x229B7BFF),
                        Color.Transparent,
                    ),
                    center = Offset(vx(60f), vy(46f)),
                    radius = 44f * scale,
                ),
                size = Size(w, h),
            )

            // 3. Soft warm chromatic bloom behind the lower droplet & curve
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0x30FF7B9C),
                        Color.Transparent,
                    ),
                    center = Offset(vx(38f), vy(68f)),
                    radius = 32f * scale,
                ),
                size = Size(w, h),
            )

            // 4. Flowing calligraphic "J" / precision stylus stroke
            val jPath = Path().apply {
                moveTo(vx(54.0f), vy(26.5f))
                cubicTo(vx(54.0f), vy(24.8f), vx(55.5f), vy(23.5f), vx(57.5f), vy(23.5f))
                lineTo(vx(72.5f), vy(23.5f))
                cubicTo(vx(75.2f), vy(23.5f), vx(77.2f), vy(25.8f), vx(76.9f), vy(28.6f))
                lineTo(vx(74.2f), vy(57.0f))
                cubicTo(vx(72.8f), vy(71.8f), vx(63.0f), vy(81.5f), vx(49.2f), vy(81.5f))
                cubicTo(vx(38.6f), vy(81.5f), vx(30.8f), vy(75.2f), vx(28.8f), vy(66.2f))
                cubicTo(vx(28.3f), vy(63.8f), vx(30.2f), vy(62.0f), vx(32.4f), vy(62.8f))
                cubicTo(vx(36.8f), vy(64.4f), vx(40.5f), vy(68.6f), vx(47.4f), vy(68.8f))
                cubicTo(vx(55.6f), vy(69.0f), vx(60.8f), vy(63.6f), vx(61.8f), vy(54.4f))
                lineTo(vx(63.6f), vy(34.5f))
                lineTo(vx(57.5f), vy(34.5f))
                cubicTo(vx(55.5f), vy(34.5f), vx(54.0f), vy(33.2f), vx(54.0f), vy(31.5f))
                close()
            }

            drawPath(
                path = jPath,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF5B9BFF),
                        Color(0xFF9B7BFF),
                        Color(0xFFFF7B9C),
                    ),
                    start = Offset(vx(76f), vy(24f)),
                    end = Offset(vx(30f), vy(80f)),
                ),
            )

            // 5. Crisp white specular stylus nib highlight along the upper-right bevel
            val nibHighlight = Path().apply {
                moveTo(vx(71.6f), vy(26.6f))
                cubicTo(vx(73.2f), vy(26.6f), vx(74.2f), vy(27.7f), vx(74.0f), vy(29.3f))
                lineTo(vx(72.0f), vy(51.2f))
                cubicTo(vx(71.9f), vy(52.4f), vx(70.3f), vy(52.7f), vx(69.8f), vy(51.6f))
                lineTo(vx(69.0f), vy(49.4f))
                lineTo(vx(70.7f), vy(29.5f))
                cubicTo(vx(70.8f), vy(28.0f), vx(70.9f), vy(26.6f), vx(71.6f), vy(26.6f))
                close()
            }

            drawPath(
                path = nibHighlight,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xD9FFFFFF),
                        Color(0x1AFFFFFF),
                    ),
                    start = Offset(vx(73f), vy(26f)),
                    end = Offset(vx(70f), vy(52f)),
                ),
            )

            // 6. Subtle inner specular rim on the lower sweep
            val rimPath = Path().apply {
                moveTo(vx(65.8f), vy(66.2f))
                cubicTo(vx(62.0f), vy(73.2f), vx(55.6f), vy(77.2f), vx(48.0f), vy(77.2f))
                cubicTo(vx(42.2f), vy(77.2f), vx(37.4f), vy(74.8f), vx(34.4f), vy(70.8f))
            }
            drawPath(
                path = rimPath,
                color = Color(0x40FFFFFF),
                style = Stroke(width = 1.6f * scale, cap = StrokeCap.Round),
            )

            // 7. Luminous chromatic ink droplet
            val dropletPath = Path().apply {
                moveTo(vx(34.5f), vy(38.5f))
                cubicTo(vx(34.5f), vy(38.5f), vx(41.8f), vy(46.2f), vx(41.8f), vy(50.8f))
                cubicTo(vx(41.8f), vy(54.8f), vx(38.5f), vy(58.0f), vx(34.5f), vy(58.0f))
                cubicTo(vx(30.5f), vy(58.0f), vx(27.2f), vy(54.8f), vx(27.2f), vy(50.8f))
                cubicTo(vx(27.2f), vy(46.2f), vx(34.5f), vy(38.5f), vx(34.5f), vy(38.5f))
                close()
            }
            drawPath(
                path = dropletPath,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF64A2FF),
                        Color(0xFFB388FF),
                        Color(0xFFFF7B9C),
                    ),
                    start = Offset(vx(31f), vy(39f)),
                    end = Offset(vx(39f), vy(58f)),
                ),
            )

            // 8. Specular glint on the ink droplet
            drawCircle(
                color = Color(0xE6FFFFFF),
                radius = 1.9f * scale,
                center = Offset(vx(32.2f), vy(49.4f)),
            )
        }

        // Crisp subtle hairline border so the squircle pops on both dark and light surfaces
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.20f),
                    Color.White.copy(alpha = 0.06f),
                ),
                start = Offset.Zero,
                end = Offset(w, h),
            ),
            topLeft = Offset(0.5f, 0.5f),
            size = Size(w - 1f, h - 1f),
            cornerRadius = corner,
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}
