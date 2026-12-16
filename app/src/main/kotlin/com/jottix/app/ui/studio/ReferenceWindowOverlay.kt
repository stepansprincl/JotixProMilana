package com.jottix.app.ui.studio

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.roundToInt

enum class ReferenceTab {
    CANVAS,
    IMAGE,
}

/**
 * Optional localized labels for [ReferenceWindowOverlay].
 */
data class ReferenceWindowLabels(
    val canvasTab: String = "Canvas",
    val imageTab: String = "Image",
    val pickImage: String = "Pick Image",
    val flipHorizontal: String = "Flip Horizontally",
    val close: String = "Close",
    val noPreviewYet: String = "Live Canvas Preview",
)

/**
 * Draggable & resizable floating Reference Window card inspired by Procreate's Reference companion.
 * Supports switching between a live miniature preview of the active canvas and an imported photo,
 * horizontal flip toggle, and smooth corner resizing without blocking touches outside the card.
 */
@Composable
fun ReferenceWindowOverlay(
    canvasPreviewBitmap: Bitmap?,
    referenceImageBitmap: Bitmap?,
    onPickReferenceImage: () -> Unit,
    onClose: () -> Unit,
    labels: ReferenceWindowLabels = ReferenceWindowLabels(),
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current

    var activeTab by remember { mutableStateOf(ReferenceTab.CANVAS) }
    var flippedHorizontal by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }

        val minWidthPx = with(density) { 188.dp.toPx() }
        val minHeightPx = with(density) { 180.dp.toPx() }
        val maxCardWidthPx = with(density) { 460.dp.toPx() }.coerceAtMost((maxWidthPx - 24f).coerceAtLeast(minWidthPx))
        val maxCardHeightPx = with(density) { 460.dp.toPx() }.coerceAtMost((maxHeightPx - 80f).coerceAtLeast(minHeightPx))
        val edgePadPx = with(density) { 12.dp.toPx() }
        val initialTopPx = with(density) { 86.dp.toPx() }
        val initialLeftPx = with(density) { 78.dp.toPx() }

        var cardWidthPx by remember { mutableFloatStateOf(with(density) { 244.dp.toPx() }) }
        var cardHeightPx by remember { mutableFloatStateOf(with(density) { 236.dp.toPx() }) }
        var posX by remember { mutableFloatStateOf(initialLeftPx) }
        var posY by remember { mutableFloatStateOf(initialTopPx) }

        val clampedW = cardWidthPx.coerceIn(minWidthPx, maxCardWidthPx)
        val clampedH = cardHeightPx.coerceIn(minHeightPx, maxCardHeightPx)
        val clampedX = posX.coerceIn(edgePadPx, (maxWidthPx - clampedW - edgePadPx).coerceAtLeast(edgePadPx))
        val clampedY = posY.coerceIn(edgePadPx, (maxHeightPx - clampedH - edgePadPx).coerceAtLeast(edgePadPx))

        val cardWidthDp = with(density) { clampedW.toDp() }
        val cardHeightDp = with(density) { clampedH.toDp() }

        Surface(
            modifier = Modifier
                .offset { IntOffset(clampedX.roundToInt(), clampedY.roundToInt()) }
                .width(cardWidthDp)
                .height(cardHeightDp)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            tonalElevation = 10.dp,
            shadowElevation = 12.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Draggable Top Header Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .pointerInput(maxWidthPx, maxHeightPx) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val maxX = (maxWidthPx - cardWidthPx - edgePadPx).coerceAtLeast(edgePadPx)
                                val maxY = (maxHeightPx - cardHeightPx - edgePadPx).coerceAtLeast(edgePadPx)
                                posX = (posX + dragAmount.x).coerceIn(edgePadPx, maxX)
                                posY = (posY + dragAmount.y).coerceIn(edgePadPx, maxY)
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DragIndicator,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        ReferenceTabChip(
                            label = labels.canvasTab,
                            selected = activeTab == ReferenceTab.CANVAS,
                            onClick = { activeTab = ReferenceTab.CANVAS },
                        )
                        ReferenceTabChip(
                            label = labels.imageTab,
                            selected = activeTab == ReferenceTab.IMAGE,
                            onClick = { activeTab = ReferenceTab.IMAGE },
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { flippedHorizontal = !flippedHorizontal },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Flip,
                                contentDescription = labels.flipHorizontal,
                                modifier = Modifier.size(16.dp),
                                tint = if (flippedHorizontal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = labels.close,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Preview Content Body
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    // Checkerboard background for transparent canvas / PNGs
                    ReferenceCheckerboard(modifier = Modifier.fillMaxSize())

                    when (activeTab) {
                        ReferenceTab.CANVAS -> {
                            val bmp = canvasPreviewBitmap?.takeIf { !it.isRecycled }
                            val imageBitmap = remember(bmp) { bmp?.asImageBitmap() }
                            if (imageBitmap != null) {
                                Image(
                                    bitmap = imageBitmap,
                                    contentDescription = labels.canvasTab,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            scaleX = if (flippedHorizontal) -1f else 1f
                                        },
                                )
                            } else {
                                Text(
                                    text = labels.noPreviewYet,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        ReferenceTab.IMAGE -> {
                            val bmp = referenceImageBitmap?.takeIf { !it.isRecycled }
                            val imageBitmap = remember(bmp) { bmp?.asImageBitmap() }
                            if (imageBitmap != null) {
                                Image(
                                    bitmap = imageBitmap,
                                    contentDescription = labels.imageTab,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            scaleX = if (flippedHorizontal) -1f else 1f
                                        },
                                )
                                // Floating change-photo button in bottom-left
                                Surface(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(6.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(onClick = onPickReferenceImage),
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                    tonalElevation = 4.dp,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Image,
                                            contentDescription = labels.pickImage,
                                            modifier = Modifier.size(14.dp),
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            text = labels.pickImage,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            } else {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AddPhotoAlternate,
                                        contentDescription = null,
                                        modifier = Modifier.size(28.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    FilledTonalButton(onClick = onPickReferenceImage) {
                                        Text(
                                            text = labels.pickImage,
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Bottom-right corner resize grip
                    val gripColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(26.dp)
                            .pointerInput(maxWidthPx, maxHeightPx) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    val maxW = (maxWidthPx - posX - edgePadPx).coerceIn(minWidthPx, maxCardWidthPx)
                                    val maxH = (maxHeightPx - posY - edgePadPx).coerceIn(minHeightPx, maxCardHeightPx)
                                    cardWidthPx = (cardWidthPx + dragAmount.x).coerceIn(minWidthPx, maxW)
                                    cardHeightPx = (cardHeightPx + dragAmount.y).coerceIn(minHeightPx, maxH)
                                }
                            },
                        contentAlignment = Alignment.BottomEnd,
                    ) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(4.dp),
                        ) {
                            val w = size.width
                            val h = size.height
                            drawLine(
                                color = gripColor,
                                start = Offset(w * 0.25f, h),
                                end = Offset(w, h * 0.25f),
                                strokeWidth = 1.6.dp.toPx(),
                            )
                            drawLine(
                                color = gripColor,
                                start = Offset(w * 0.6f, h),
                                end = Offset(w, h * 0.6f),
                                strokeWidth = 1.6.dp.toPx(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReferenceTabChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ReferenceCheckerboard(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val cell = 8.dp.toPx()
        val cols = ceil(size.width / cell).toInt()
        val rows = ceil(size.height / cell).toInt()
        val light = Color(0xFFDCDFE5)
        val dark = Color(0xFFB5BAC4)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                drawRect(
                    color = if ((r + c) % 2 == 0) light else dark,
                    topLeft = Offset(c * cell, r * cell),
                    size = Size(cell, cell),
                )
            }
        }
    }
}
