package com.jottix.app.ui.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Optional localized labels for the 6 radial QuickMenu actions.
 * Defaults are clean English so the component works standalone or with localized resources.
 */
data class QuickMenuLabels(
    val flipHorizontal: String = "Flip H",
    val newLayer: String = "New Layer",
    val clearLayer: String = "Clear Layer",
    val mergeDown: String = "Merge Down",
    val fitScreen: String = "Fit Screen",
    val zenMode: String = "Zen Mode",
    val exitZenMode: String = "Exit Zen",
)

private data class QuickMenuSlot(
    val label: String,
    val icon: ImageVector,
    val offsetXDp: Float,
    val offsetYDp: Float,
    val active: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * Procreate-style 6-slot radial QuickMenu anchored near [anchorPosition] (in screen px relative
 * to the studio canvas container) and automatically clamped inside viewport bounds.
 */
@Composable
fun QuickMenuOverlay(
    anchorPosition: Offset,
    isFlippedHorizontal: Boolean = false,
    isZenMode: Boolean = false,
    canMergeDown: Boolean = true,
    labels: QuickMenuLabels = QuickMenuLabels(),
    onFlipHorizontal: () -> Unit,
    onNewLayer: () -> Unit,
    onClearLayer: () -> Unit,
    onMergeDown: () -> Unit,
    onFitScreen: () -> Unit,
    onToggleZenMode: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val slots = listOf(
        QuickMenuSlot(
            label = labels.flipHorizontal,
            icon = Icons.Rounded.Flip,
            offsetXDp = 0f,
            offsetYDp = -104f,
            active = isFlippedHorizontal,
            onClick = {
                onFlipHorizontal()
                onDismiss()
            },
        ),
        QuickMenuSlot(
            label = labels.newLayer,
            icon = Icons.Rounded.LibraryAdd,
            offsetXDp = 114f,
            offsetYDp = -52f,
            onClick = {
                onNewLayer()
                onDismiss()
            },
        ),
        QuickMenuSlot(
            label = labels.mergeDown,
            icon = Icons.Rounded.MergeType,
            offsetXDp = 114f,
            offsetYDp = 52f,
            enabled = canMergeDown,
            onClick = {
                if (canMergeDown) {
                    onMergeDown()
                    onDismiss()
                }
            },
        ),
        QuickMenuSlot(
            label = if (isZenMode) labels.exitZenMode else labels.zenMode,
            icon = if (isZenMode) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
            offsetXDp = 0f,
            offsetYDp = 104f,
            active = isZenMode,
            onClick = {
                onToggleZenMode()
                onDismiss()
            },
        ),
        QuickMenuSlot(
            label = labels.fitScreen,
            icon = Icons.Rounded.FitScreen,
            offsetXDp = -114f,
            offsetYDp = 52f,
            onClick = {
                onFitScreen()
                onDismiss()
            },
        ),
        QuickMenuSlot(
            label = labels.clearLayer,
            icon = Icons.Rounded.CleaningServices,
            offsetXDp = -114f,
            offsetYDp = -52f,
            onClick = {
                onClearLayer()
                onDismiss()
            },
        ),
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.22f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
    ) {
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }

        val menuWidthDp = 356.dp
        val menuHeightDp = 264.dp
        val menuWidthPx = with(density) { menuWidthDp.toPx() }
        val menuHeightPx = with(density) { menuHeightDp.toPx() }
        val safeMarginPx = with(density) { 16.dp.toPx() }

        val centerX = anchorPosition.x.coerceIn(
            menuWidthPx * 0.5f + safeMarginPx,
            (maxWidthPx - menuWidthPx * 0.5f - safeMarginPx).coerceAtLeast(menuWidthPx * 0.5f + safeMarginPx),
        )
        val centerY = anchorPosition.y.coerceIn(
            menuHeightPx * 0.5f + safeMarginPx,
            (maxHeightPx - menuHeightPx * 0.5f - safeMarginPx).coerceAtLeast(menuHeightPx * 0.5f + safeMarginPx),
        )

        val originX = centerX - menuWidthPx * 0.5f
        val originY = centerY - menuHeightPx * 0.5f

        val spokeColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        val ringColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)

        Box(
            modifier = Modifier
                .offset { IntOffset(originX.roundToInt(), originY.roundToInt()) }
                .width(menuWidthDp)
                .height(menuHeightDp),
        ) {
            // Subtle radial spokes & halo behind the 6 action pills
            Canvas(modifier = Modifier.fillMaxSize()) {
                val hub = Offset(size.width * 0.5f, size.height * 0.5f)
                drawCircle(
                    color = ringColor,
                    radius = 56.dp.toPx(),
                    center = hub,
                )
                slots.forEach { slot ->
                    val target = Offset(
                        hub.x + slot.offsetXDp.dp.toPx(),
                        hub.y + slot.offsetYDp.dp.toPx(),
                    )
                    drawLine(
                        color = spokeColor,
                        start = hub,
                        end = target,
                        strokeWidth = 1.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }

            // Center dismiss hub
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(50.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f), CircleShape)
                    .clickable(onClick = onDismiss),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                tonalElevation = 10.dp,
                shadowElevation = 12.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // 6 Radial Pill Buttons
            val pillWidth = 120.dp
            val pillHeight = 42.dp
            slots.forEach { slot ->
                val bg = when {
                    slot.active -> MaterialTheme.colorScheme.primaryContainer
                    else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
                }
                val contentTint = when {
                    slot.active -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurface
                }
                val borderTint = when {
                    slot.active -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.outlineVariant
                }

                Surface(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .offset(x = slot.offsetXDp.dp, y = slot.offsetYDp.dp)
                        .width(pillWidth)
                        .height(pillHeight)
                        .alpha(if (slot.enabled) 1f else 0.45f)
                        .clip(RoundedCornerShape(21.dp))
                        .border(1.dp, borderTint, RoundedCornerShape(21.dp))
                        .clickable(enabled = slot.enabled, onClick = slot.onClick),
                    shape = RoundedCornerShape(21.dp),
                    color = bg,
                    tonalElevation = 10.dp,
                    shadowElevation = 10.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    ) {
                        Icon(
                            imageVector = slot.icon,
                            contentDescription = slot.label,
                            tint = contentTint,
                            modifier = Modifier.size(17.dp),
                        )
                        Text(
                            text = slot.label,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = contentTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
