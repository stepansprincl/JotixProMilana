package com.jottix.app.ui.studio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoFixNormal
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.FormatColorFill
import androidx.compose.material.icons.rounded.Grid4x4
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Transform
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jottix.app.R
import com.jottix.app.domain.model.ActiveTool
import com.jottix.app.domain.model.InputMode

@Composable
fun TopToolbar(
    projectTitle: String,
    zoomPercent: Int,
    activeTool: ActiveTool,
    activePopover: StudioPopover,
    inputMode: InputMode,
    layerCount: Int,
    selectedColorArgb: Int,
    hasUnsavedChanges: Boolean,
    isLayersPinned: Boolean,
    isColorPinned: Boolean,
    isGuidesActive: Boolean,
    isReferenceWindowVisible: Boolean,
    isFlippedHorizontal: Boolean,
    isColorDropping: Boolean,
    hasActiveSelection: Boolean = false,
    isFiltersOpen: Boolean = false,
    onBackToGallery: () -> Unit,
    onSaveNow: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleInputMode: () -> Unit,
    onResetViewport: () -> Unit,
    onFlipHorizontal: () -> Unit,
    onToggleGuides: () -> Unit,
    onToggleReferenceWindow: () -> Unit,
    onToggleFilters: () -> Unit = {},
    onSelectTool: (ActiveTool) -> Unit,
    onToggleLayers: () -> Unit,
    onToggleColor: () -> Unit,
    onColorDropStart: (Offset) -> Unit,
    onColorDropMove: (Offset) -> Unit,
    onColorDropRelease: (Offset) -> Unit,
    onColorDropCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val showGalleryLabel = maxWidth >= 1060.dp
            val showTitle = maxWidth >= 1240.dp
            val needsHorizontalScroll = maxWidth < 860.dp

            val rowModifier = if (needsHorizontalScroll) {
                Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp)
            } else {
                Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 8.dp)
            }

            Row(
                modifier = rowModifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // Left cluster: Gallery, Save, Export, Settings, Input mode, Zoom, Flip H, Guides, Reference
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onBackToGallery),
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = if (showGalleryLabel) 10.dp else 8.dp,
                                vertical = 6.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.gallery),
                                modifier = Modifier.size(18.dp),
                            )
                            if (showGalleryLabel) {
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.gallery),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(2.dp))

                    IconButton(onClick = onSaveNow, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Save,
                            contentDescription = stringResource(R.string.save),
                            modifier = Modifier.size(20.dp),
                            tint = if (hasUnsavedChanges) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    IconButton(onClick = onOpenExport, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.IosShare,
                            contentDescription = stringResource(R.string.export),
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    IconButton(onClick = onOpenSettings, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.settings),
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    // Quick Stylus-Only vs Finger+Stylus toggle chip
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (inputMode == InputMode.STYLUS_ONLY_DRAW) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onToggleInputMode),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = if (inputMode == InputMode.STYLUS_ONLY_DRAW) Icons.Rounded.Draw else Icons.Rounded.TouchApp,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (inputMode == InputMode.STYLUS_ONLY_DRAW) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                            Text(
                                text = if (inputMode == InputMode.STYLUS_ONLY_DRAW) {
                                    stringResource(R.string.stylus_chip)
                                } else {
                                    stringResource(R.string.finger_chip)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (inputMode == InputMode.STYLUS_ONLY_DRAW) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }

                    Spacer(Modifier.width(2.dp))

                    // Zoom pill (tap resets fit-to-screen)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onResetViewport),
                    ) {
                        Text(
                            text = "$zoomPercent%",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }

                    ToolbarSectionDivider()

                    // Flip Horizontal quick toggle
                    ToolButton(
                        icon = Icons.Rounded.Flip,
                        contentDescription = stringResource(R.string.flip_horizontal),
                        selected = isFlippedHorizontal,
                        accentRing = false,
                        onClick = onFlipHorizontal,
                    )

                    // Drawing Guides & Symmetry popover toggle
                    ToolButton(
                        icon = Icons.Rounded.Grid4x4,
                        contentDescription = stringResource(R.string.tool_guides),
                        selected = isGuidesActive || activePopover == StudioPopover.GUIDES,
                        accentRing = activePopover == StudioPopover.GUIDES,
                        onClick = onToggleGuides,
                    )

                    // Floating Reference Window toggle
                    ToolButton(
                        icon = Icons.Rounded.PictureInPictureAlt,
                        contentDescription = stringResource(R.string.tool_reference),
                        selected = isReferenceWindowVisible,
                        accentRing = false,
                        onClick = onToggleReferenceWindow,
                    )

                    // Adjustments, Filters & Liquify toggle
                    ToolButton(
                        icon = Icons.Rounded.Tune,
                        contentDescription = stringResource(R.string.tool_filters),
                        selected = isFiltersOpen || activeTool == ActiveTool.LIQUIFY,
                        accentRing = isFiltersOpen,
                        onClick = onToggleFilters,
                    )

                    // Selection Tool (Lasso / Rect / Ellipse / Magic Wand)
                    ToolButton(
                        icon = Icons.Rounded.SelectAll,
                        contentDescription = stringResource(R.string.tool_select),
                        selected = activeTool == ActiveTool.SELECT || hasActiveSelection,
                        accentRing = activeTool == ActiveTool.SELECT,
                        onClick = { onSelectTool(ActiveTool.SELECT) },
                    )

                    // Free Transform Tool
                    ToolButton(
                        icon = Icons.Rounded.Transform,
                        contentDescription = stringResource(R.string.tool_transform),
                        selected = activeTool == ActiveTool.TRANSFORM,
                        accentRing = activeTool == ActiveTool.TRANSFORM,
                        onClick = { onSelectTool(ActiveTool.TRANSFORM) },
                    )

                    // Text Tool
                    ToolButton(
                        icon = Icons.Rounded.Title,
                        contentDescription = stringResource(R.string.tool_text),
                        selected = activeTool == ActiveTool.TEXT,
                        accentRing = activeTool == ActiveTool.TEXT,
                        onClick = { onSelectTool(ActiveTool.TEXT) },
                    )
                }

                // Center title on wide screens
                if (showTitle) {
                    Text(
                        text = projectTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .padding(horizontal = 8.dp),
                    )
                } else if (needsHorizontalScroll) {
                    Spacer(Modifier.width(12.dp))
                }

                // Right cluster: Brush, Smudge, Eraser, Fill, Eyedropper, Layers, Color Swatch (ColorDrop)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    ToolButton(
                        icon = Icons.Rounded.Brush,
                        contentDescription = stringResource(R.string.tool_brush),
                        selected = activeTool == ActiveTool.BRUSH,
                        accentRing = activePopover == StudioPopover.BRUSHES && activeTool == ActiveTool.BRUSH,
                        onClick = { onSelectTool(ActiveTool.BRUSH) },
                    )

                    ToolButton(
                        icon = Icons.Rounded.BlurOn,
                        contentDescription = stringResource(R.string.tool_smudge),
                        selected = activeTool == ActiveTool.SMUDGE,
                        accentRing = activePopover == StudioPopover.BRUSHES && activeTool == ActiveTool.SMUDGE,
                        onClick = { onSelectTool(ActiveTool.SMUDGE) },
                    )

                    ToolButton(
                        icon = Icons.Rounded.AutoFixNormal,
                        contentDescription = stringResource(R.string.tool_eraser),
                        selected = activeTool == ActiveTool.ERASER,
                        accentRing = activePopover == StudioPopover.BRUSHES && activeTool == ActiveTool.ERASER,
                        onClick = { onSelectTool(ActiveTool.ERASER) },
                    )

                    ToolButton(
                        icon = Icons.Rounded.FormatColorFill,
                        contentDescription = stringResource(R.string.tool_fill),
                        selected = activeTool == ActiveTool.FILL,
                        accentRing = false,
                        onClick = { onSelectTool(ActiveTool.FILL) },
                    )

                    ToolButton(
                        icon = Icons.Rounded.Colorize,
                        contentDescription = stringResource(R.string.tool_eyedropper),
                        selected = activeTool == ActiveTool.EYEDROPPER,
                        accentRing = false,
                        onClick = { onSelectTool(ActiveTool.EYEDROPPER) },
                    )

                    ToolbarSectionDivider()

                    // Layers button with count badge
                    val layersActive = activePopover == StudioPopover.LAYERS || isLayersPinned
                    Surface(
                        shape = RoundedCornerShape(11.dp),
                        color = if (layersActive) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        border = if (layersActive) {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
                        } else {
                            null
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(11.dp))
                            .clickable(onClick = onToggleLayers),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Layers,
                                contentDescription = stringResource(R.string.layers),
                                modifier = Modifier.size(20.dp),
                                tint = if (layersActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = layerCount.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (layersActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Spacer(Modifier.width(3.dp))

                    // Color swatch circle: tap opens ColorPanel, drag onto canvas triggers ColorDrop Flood Fill
                    ColorDropSwatch(
                        selectedColorArgb = selectedColorArgb,
                        colorActive = activePopover == StudioPopover.COLOR || isColorPinned,
                        isColorDropping = isColorDropping,
                        onTap = onToggleColor,
                        onColorDropStart = onColorDropStart,
                        onColorDropMove = onColorDropMove,
                        onColorDropRelease = onColorDropRelease,
                        onColorDropCancel = onColorDropCancel,
                    )
                }
            }
        }
    }
}

@Composable
private fun ColorDropSwatch(
    selectedColorArgb: Int,
    colorActive: Boolean,
    isColorDropping: Boolean,
    onTap: () -> Unit,
    onColorDropStart: (Offset) -> Unit,
    onColorDropMove: (Offset) -> Unit,
    onColorDropRelease: (Offset) -> Unit,
    onColorDropCancel: () -> Unit,
) {
    var swatchRootPos by remember { mutableStateOf(Offset.Zero) }
    val latestOnTap by rememberUpdatedState(onTap)
    val latestStart by rememberUpdatedState(onColorDropStart)
    val latestMove by rememberUpdatedState(onColorDropMove)
    val latestRelease by rememberUpdatedState(onColorDropRelease)
    val latestCancel by rememberUpdatedState(onColorDropCancel)

    val swatchRingBrush = remember(colorActive, isColorDropping) {
        if (colorActive || isColorDropping) {
            Brush.sweepGradient(
                colors = listOf(
                    Color(0xFF64A2FF),
                    Color(0xFFA78BFA),
                    Color(0xFFFF7B9C),
                    Color(0xFF64A2FF),
                ),
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    Color(0xFF64A2FF).copy(alpha = 0.80f),
                    Color(0xFFA78BFA).copy(alpha = 0.72f),
                    Color(0xFFFF7B9C).copy(alpha = 0.72f),
                ),
            )
        }
    }

    Box(
        modifier = Modifier
            .size(36.dp)
            .alpha(if (isColorDropping) 0.45f else 1f)
            .clip(CircleShape)
            .border(
                width = if (colorActive || isColorDropping) 2.5.dp else 1.8.dp,
                brush = swatchRingBrush,
                shape = CircleShape,
            )
            .padding(3.dp)
            .clip(CircleShape)
            .background(Color(selectedColorArgb))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                shape = CircleShape,
            )
            .onGloballyPositioned { coords ->
                swatchRootPos = coords.positionInRoot()
            }
            .pointerInput(Unit) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downLocal = down.position
                    var dragging = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                            if (change == null) {
                                if (dragging) latestCancel()
                                break
                            }
                            val rootOffset = swatchRootPos + change.position
                            if (!change.pressed) {
                                if (dragging) {
                                    if (change.isConsumed) {
                                        latestCancel()
                                    } else {
                                        change.consume()
                                        latestRelease(rootOffset)
                                    }
                                } else if (!change.isConsumed) {
                                    change.consume()
                                    latestOnTap()
                                }
                                break
                            }
                            if (!dragging) {
                                val dist = (change.position - downLocal).getDistance()
                                if (dist > touchSlop * 0.75f) {
                                    dragging = true
                                    change.consume()
                                    latestStart(rootOffset)
                                }
                            } else {
                                change.consume()
                                latestMove(rootOffset)
                            }
                        }
                    } catch (t: Throwable) {
                        if (dragging) latestCancel()
                        throw t
                    }
                }
            },
    )
}

@Composable
private fun ToolbarSectionDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 4.dp)
            .width(1.dp)
            .height(22.dp)
            .clip(RoundedCornerShape(1.dp))
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    )
}

@Composable
private fun ToolButton(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    accentRing: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(11.dp)
    Surface(
        shape = shape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        border = when {
            accentRing -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
            selected -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
            else -> null
        },
        modifier = Modifier
            .size(36.dp)
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(19.dp),
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
