package com.jottix.app.ui.studio

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.LayersClear
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jottix.app.R
import com.jottix.app.domain.model.BlendMode
import com.jottix.app.domain.model.LayerModel
import com.jottix.app.domain.model.LayerType
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Optional localized labels for Pro Layers features.
 * Clean English defaults ensure standalone usability while allowing full localization.
 */
data class LayersPanelLabels(
    val addGroup: String = "New Group",
    val importPhoto: String = "Import Photo",
    val clippingMask: String = "Clipping Mask",
    val clipShort: String = "Clip",
    val addMask: String = "Add Mask",
    val removeMask: String = "Remove Mask",
    val maskShort: String = "Mask",
    val editingMaskHint: String = "Painting Layer Mask",
    val exitMaskEdit: String = "Done",
    val referenceLayer: String = "Reference",
    val refBadge: String = "REF",
    val mergeDown: String = "Merge Down",
    val flattenAll: String = "Flatten All",
    val renameLayer: String = "Rename Layer",
    val layerNameLabel: String = "Name",
    val moveToGroup: String = "Move to",
    val removeFromGroup: String = "Remove from Group",
    val groupSubtitle: String = "Group",
)

@Composable
fun LayersPanel(
    layers: List<LayerModel>,
    activeLayerId: String,
    backgroundColorArgb: Int,
    backgroundVisible: Boolean,
    isPinned: Boolean,
    canPin: Boolean,
    onAddLayer: () -> Unit,
    onSelectLayer: (String) -> Unit,
    onToggleVisibility: (String) -> Unit,
    onOpacityChange: (String, Float) -> Unit,
    onBlendModeChange: (String, BlendMode) -> Unit,
    onToggleAlphaLock: (String) -> Unit,
    onToggleLock: (String) -> Unit,
    onMoveLayerUp: (String) -> Unit,
    onMoveLayerDown: (String) -> Unit,
    onDuplicateLayer: (String) -> Unit,
    onClearLayer: (String) -> Unit,
    onDeleteLayer: (String) -> Unit,
    onToggleBackgroundVisible: () -> Unit,
    onSelectBackgroundColor: (Int) -> Unit,
    onTogglePin: () -> Unit,
    onClose: (() -> Unit)? = null,
    // Phase 2 Pro Layer Features
    layerThumbnails: Map<String, Bitmap> = emptyMap(),
    maskThumbnails: Map<String, Bitmap> = emptyMap(),
    collapsedGroupIds: Set<String> = emptySet(),
    editingMaskLayerId: String? = null,
    onAddGroup: () -> Unit = {},
    onToggleGroupCollapsed: (groupId: String) -> Unit = {},
    onAssignToGroup: (layerId: String, groupId: String?) -> Unit = { _, _ -> },
    onToggleClippingMask: (layerId: String) -> Unit = {},
    onAddLayerMask: (layerId: String) -> Unit = {},
    onRemoveLayerMask: (layerId: String) -> Unit = {},
    onSelectEditingMask: (layerId: String?) -> Unit = {},
    onToggleReference: (layerId: String) -> Unit = {},
    onMergeDown: (layerId: String) -> Unit = {},
    onFlattenAll: () -> Unit = {},
    onRenameLayer: (layerId: String, newName: String) -> Unit = { _, _ -> },
    onImportPhotoAsLayer: () -> Unit = {},
    labels: LayersPanelLabels = LayersPanelLabels(),
    modifier: Modifier = Modifier,
) {
    // Visual top-to-bottom order is reversed from bottom-to-top rendering order
    val groups = remember(layers) { layers.filter { it.type == LayerType.GROUP } }
    val groupIds = remember(groups) { groups.map { it.id }.toSet() }
    val groupChildCounts = remember(layers) {
        layers.filter { it.parentGroupId != null }.groupingBy { it.parentGroupId!! }.eachCount()
    }
    val displayLayers = remember(layers, collapsedGroupIds, groupIds) {
        layers.asReversed().filter { layer ->
            val parent = layer.parentGroupId
            parent == null || parent !in groupIds || parent !in collapsedGroupIds
        }
    }
    val activeLayer = remember(layers, activeLayerId) { layers.firstOrNull { it.id == activeLayerId } }
    val rasterLayerCount = remember(layers) { layers.count { it.type != LayerType.GROUP } }

    var renameTarget by remember { mutableStateOf<LayerModel?>(null) }

    Surface(
        modifier = modifier
            .width(332.dp)
            .then(if (!isPinned) Modifier.heightIn(max = 600.dp) else Modifier),
        shape = if (isPinned) RoundedCornerShape(0.dp) else RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = if (isPinned) 0.98f else 0.96f),
        tonalElevation = if (isPinned) 2.dp else 10.dp,
        shadowElevation = if (isPinned) 0.dp else 12.dp,
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.layers),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(onClick = onImportPhotoAsLayer, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.AddPhotoAlternate,
                            contentDescription = labels.importPhoto,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onAddGroup, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.CreateNewFolder,
                            contentDescription = labels.addGroup,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onAddLayer, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.add_layer),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (canPin) {
                        IconButton(onClick = onTogglePin, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = stringResource(R.string.pin_panel),
                                modifier = Modifier.size(17.dp),
                                tint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (onClose != null && !isPinned) {
                        IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.close),
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }

            // Active Layer Properties Strip (Blend Mode + Opacity + Pro Controls)
            if (activeLayer != null) {
                val activeIdx = layers.indexOfFirst { it.id == activeLayer.id }
                val isGroup = activeLayer.type == LayerType.GROUP
                val hasRasterBelow = !isGroup && (0 until activeIdx).any { layers[it].type != LayerType.GROUP }
                val canDelete = if (isGroup) layers.size > 1 else rasterLayerCount > 1

                Spacer(Modifier.height(6.dp))
                ActiveLayerControls(
                    layer = activeLayer,
                    groups = groups,
                    isEditingMask = editingMaskLayerId == activeLayer.id,
                    canMoveUp = activeIdx in 0 until layers.lastIndex,
                    canMoveDown = activeIdx > 0,
                    canClip = hasRasterBelow,
                    canMergeDown = hasRasterBelow,
                    canFlatten = rasterLayerCount > 1,
                    canDelete = canDelete,
                    labels = labels,
                    onOpacityChange = { onOpacityChange(activeLayer.id, it) },
                    onBlendModeChange = { onBlendModeChange(activeLayer.id, it) },
                    onToggleAlphaLock = { onToggleAlphaLock(activeLayer.id) },
                    onToggleClippingMask = { onToggleClippingMask(activeLayer.id) },
                    onToggleMask = {
                        if (activeLayer.hasLayerMask) {
                            onSelectEditingMask(if (editingMaskLayerId == activeLayer.id) null else activeLayer.id)
                        } else {
                            onAddLayerMask(activeLayer.id)
                            onSelectEditingMask(activeLayer.id)
                        }
                    },
                    onRemoveMask = {
                        if (editingMaskLayerId == activeLayer.id) onSelectEditingMask(null)
                        onRemoveLayerMask(activeLayer.id)
                    },
                    onExitMaskEdit = { onSelectEditingMask(null) },
                    onToggleReference = { onToggleReference(activeLayer.id) },
                    onToggleLock = { onToggleLock(activeLayer.id) },
                    onMoveUp = { onMoveLayerUp(activeLayer.id) },
                    onMoveDown = { onMoveLayerDown(activeLayer.id) },
                    onMergeDown = { onMergeDown(activeLayer.id) },
                    onFlattenAll = onFlattenAll,
                    onAssignToGroup = { gid -> onAssignToGroup(activeLayer.id, gid) },
                    onRenameClick = { renameTarget = activeLayer },
                    onDuplicate = { onDuplicateLayer(activeLayer.id) },
                    onClear = { onClearLayer(activeLayer.id) },
                    onDelete = { onDeleteLayer(activeLayer.id) },
                )
                Spacer(Modifier.height(10.dp))
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(8.dp))

            // Layer Stack List
            LazyColumn(
                modifier = Modifier
                    .weight(1f, fill = isPinned)
                    .heightIn(max = 316.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(displayLayers, key = { it.id }) { layer ->
                    if (layer.type == LayerType.GROUP) {
                        GroupRowItem(
                            group = layer,
                            childCount = groupChildCounts[layer.id] ?: 0,
                            isCollapsed = layer.id in collapsedGroupIds,
                            isSelected = layer.id == activeLayerId,
                            labels = labels,
                            onSelect = {
                                onSelectEditingMask(null)
                                onSelectLayer(layer.id)
                            },
                            onToggleCollapse = { onToggleGroupCollapsed(layer.id) },
                            onToggleVisibility = { onToggleVisibility(layer.id) },
                        )
                    } else {
                        val isInGroup = layer.parentGroupId != null && layer.parentGroupId in groupIds
                        LayerRowItem(
                            layer = layer,
                            thumbnail = layerThumbnails[layer.id],
                            maskThumbnail = maskThumbnails[layer.id],
                            isSelected = layer.id == activeLayerId,
                            isEditingMask = editingMaskLayerId == layer.id,
                            isInGroup = isInGroup,
                            labels = labels,
                            onSelectLayer = {
                                onSelectEditingMask(null)
                                onSelectLayer(layer.id)
                            },
                            onSelectMask = {
                                if (layer.id != activeLayerId) {
                                    onSelectLayer(layer.id)
                                }
                                onSelectEditingMask(if (editingMaskLayerId == layer.id) null else layer.id)
                            },
                            onToggleVisibility = { onToggleVisibility(layer.id) },
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(8.dp))

            // Background Layer Row
            BackgroundLayerRow(
                backgroundColorArgb = backgroundColorArgb,
                backgroundVisible = backgroundVisible,
                onToggleVisible = onToggleBackgroundVisible,
                onSelectColor = onSelectBackgroundColor,
            )
        }
    }

    // Rename Layer Dialog
    renameTarget?.let { target ->
        RenameLayerDialog(
            initialName = target.name,
            title = labels.renameLayer,
            fieldLabel = labels.layerNameLabel,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                val trimmed = newName.trim()
                if (trimmed.isNotEmpty() && trimmed != target.name) {
                    onRenameLayer(target.id, trimmed)
                }
                renameTarget = null
            },
        )
    }
}

@Composable
private fun ActiveLayerControls(
    layer: LayerModel,
    groups: List<LayerModel>,
    isEditingMask: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    canClip: Boolean,
    canMergeDown: Boolean,
    canFlatten: Boolean,
    canDelete: Boolean,
    labels: LayersPanelLabels,
    onOpacityChange: (Float) -> Unit,
    onBlendModeChange: (BlendMode) -> Unit,
    onToggleAlphaLock: () -> Unit,
    onToggleClippingMask: () -> Unit,
    onToggleMask: () -> Unit,
    onRemoveMask: () -> Unit,
    onExitMaskEdit: () -> Unit,
    onToggleReference: () -> Unit,
    onToggleLock: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onMergeDown: () -> Unit,
    onFlattenAll: () -> Unit,
    onAssignToGroup: (String?) -> Unit,
    onRenameClick: () -> Unit,
    onDuplicate: () -> Unit,
    onClear: () -> Unit,
    onDelete: () -> Unit,
) {
    val isGroup = layer.type == LayerType.GROUP
    var blendMenuOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Active Mask Editing Banner
            if (isEditingMask) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f), RoundedCornerShape(8.dp)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Contrast,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.tertiary,
                            )
                            Text(
                                text = labels.editingMaskHint,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        Text(
                            text = labels.exitMaskEdit,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onExitMaskEdit)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            // Row 1: Blend Mode / Group Badge + Opacity % + Overflow Menu
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (isGroup) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = labels.groupSubtitle,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                    }
                } else {
                    Box {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { blendMenuOpen = true },
                        ) {
                            Text(
                                text = layer.blendMode.displayName,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = blendMenuOpen,
                            onDismissRequest = { blendMenuOpen = false },
                            modifier = Modifier.heightIn(max = 320.dp),
                        ) {
                            BlendMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = mode.displayName,
                                            fontWeight = if (mode == layer.blendMode) FontWeight.Bold else FontWeight.Normal,
                                            color = if (mode == layer.blendMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        )
                                    },
                                    onClick = {
                                        blendMenuOpen = false
                                        onBlendModeChange(mode)
                                    },
                                )
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "${(layer.opacity * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    // More Actions Overflow Menu
                    Box {
                        IconButton(onClick = { moreMenuOpen = true }, modifier = Modifier.size(28.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.MoreHoriz,
                                contentDescription = stringResource(R.string.more_options),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = moreMenuOpen,
                            onDismissRequest = { moreMenuOpen = false },
                            modifier = Modifier.heightIn(max = 360.dp),
                        ) {
                            DropdownMenuItem(
                                text = { Text(labels.renameLayer) },
                                leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null, Modifier.size(18.dp)) },
                                onClick = {
                                    moreMenuOpen = false
                                    onRenameClick()
                                },
                            )
                            if (!isGroup) {
                                DropdownMenuItem(
                                    text = { Text(labels.clippingMask) },
                                    enabled = canClip || layer.clippingMask,
                                    trailingIcon = if (layer.clippingMask) {
                                        { Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
                                    } else null,
                                    onClick = {
                                        moreMenuOpen = false
                                        onToggleClippingMask()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(if (layer.hasLayerMask) labels.removeMask else labels.addMask) },
                                    leadingIcon = { Icon(Icons.Rounded.Contrast, null, Modifier.size(18.dp)) },
                                    onClick = {
                                        moreMenuOpen = false
                                        if (layer.hasLayerMask) onRemoveMask() else onToggleMask()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(labels.referenceLayer) },
                                    trailingIcon = if (layer.isReference) {
                                        { Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
                                    } else null,
                                    onClick = {
                                        moreMenuOpen = false
                                        onToggleReference()
                                    },
                                )

                                // Move into/out of groups
                                if (groups.isNotEmpty() || layer.parentGroupId != null) {
                                    HorizontalDivider()
                                    if (layer.parentGroupId != null) {
                                        DropdownMenuItem(
                                            text = { Text(labels.removeFromGroup) },
                                            onClick = {
                                                moreMenuOpen = false
                                                onAssignToGroup(null)
                                            },
                                        )
                                    }
                                    groups.forEach { grp ->
                                        val isCurrent = layer.parentGroupId == grp.id
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = "${labels.moveToGroup}: ${grp.name}",
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            },
                                            leadingIcon = { Icon(Icons.Rounded.Folder, null, Modifier.size(16.dp)) },
                                            trailingIcon = if (isCurrent) {
                                                { Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
                                            } else null,
                                            onClick = {
                                                moreMenuOpen = false
                                                onAssignToGroup(if (isCurrent) null else grp.id)
                                            },
                                        )
                                    }
                                }

                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(labels.mergeDown) },
                                    enabled = canMergeDown,
                                    leadingIcon = { Icon(Icons.Rounded.MergeType, null, Modifier.size(18.dp)) },
                                    onClick = {
                                        moreMenuOpen = false
                                        onMergeDown()
                                    },
                                )
                            }

                            DropdownMenuItem(
                                text = { Text(labels.flattenAll) },
                                enabled = canFlatten,
                                leadingIcon = { Icon(Icons.Rounded.LayersClear, null, Modifier.size(18.dp)) },
                                onClick = {
                                    moreMenuOpen = false
                                    onFlattenAll()
                                },
                            )
                        }
                    }
                }
            }

            // Opacity Slider
            Slider(
                value = layer.opacity,
                onValueChange = onOpacityChange,
                valueRange = 0f..1f,
                modifier = Modifier.height(24.dp),
            )

            // Row 2: Pro Layer Toggle Pills (Alpha Lock, Clip, Mask, REF) for raster layers
            if (!isGroup) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProFlagPill(
                        label = "α",
                        active = layer.alphaLock,
                        enabled = true,
                        onClick = onToggleAlphaLock,
                    )
                    ProFlagPill(
                        label = labels.clipShort,
                        active = layer.clippingMask,
                        enabled = canClip || layer.clippingMask,
                        onClick = onToggleClippingMask,
                    )
                    ProFlagPill(
                        label = labels.maskShort,
                        active = layer.hasLayerMask,
                        highlightSecondary = isEditingMask,
                        enabled = true,
                        onClick = onToggleMask,
                    )
                    ProFlagPill(
                        label = labels.refBadge,
                        active = layer.isReference,
                        enabled = true,
                        onClick = onToggleReference,
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onRenameClick, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DriveFileRenameOutline,
                            contentDescription = labels.renameLayer,
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Row 3: Stack & Edit Action Icons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onToggleLock, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = if (layer.isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = stringResource(R.string.lock_layer),
                        modifier = Modifier.size(16.dp),
                        tint = if (layer.isLocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onMoveUp, enabled = canMoveUp, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = stringResource(R.string.move_up), modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onMoveDown, enabled = canMoveDown, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = stringResource(R.string.move_down), modifier = Modifier.size(16.dp))
                }
                if (!isGroup) {
                    IconButton(onClick = onMergeDown, enabled = canMergeDown, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.MergeType, contentDescription = labels.mergeDown, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onDuplicate, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = stringResource(R.string.duplicate), modifier = Modifier.size(15.dp))
                    }
                    IconButton(onClick = onClear, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.CleaningServices, contentDescription = stringResource(R.string.clear_layer), modifier = Modifier.size(15.dp))
                    }
                } else {
                    IconButton(onClick = onRenameClick, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.DriveFileRenameOutline, contentDescription = labels.renameLayer, modifier = Modifier.size(15.dp))
                    }
                }
                IconButton(onClick = onDelete, enabled = canDelete, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = stringResource(R.string.delete),
                        modifier = Modifier.size(16.dp),
                        tint = if (canDelete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProFlagPill(
    label: String,
    active: Boolean,
    enabled: Boolean,
    highlightSecondary: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        highlightSecondary -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.24f)
        active -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f)
    }
    val fg = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
        highlightSecondary -> MaterialTheme.colorScheme.tertiary
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = bg,
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun GroupRowItem(
    group: LayerModel,
    childCount: Int,
    isCollapsed: Boolean,
    isSelected: Boolean,
    labels: LayersPanelLabels,
    onSelect: () -> Unit,
    onToggleCollapse: () -> Unit,
    onToggleVisibility: () -> Unit,
) {
    val bg = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(
                width = if (isSelected) 1.5.dp else 1.dp,
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onSelect),
        color = bg,
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = onToggleCollapse, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = if (isCollapsed) Icons.Rounded.ChevronRight else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isCollapsed) Icons.Rounded.Folder else Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${labels.groupSubtitle} ($childCount) • ${(group.opacity * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            IconButton(onClick = onToggleVisibility, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = if (group.isVisible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                    contentDescription = stringResource(R.string.toggle_visibility),
                    modifier = Modifier.size(18.dp),
                    tint = if (group.isVisible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                )
            }
        }
    }
}

@Composable
private fun LayerRowItem(
    layer: LayerModel,
    thumbnail: Bitmap?,
    maskThumbnail: Bitmap?,
    isSelected: Boolean,
    isEditingMask: Boolean,
    isInGroup: Boolean,
    labels: LayersPanelLabels,
    onSelectLayer: () -> Unit,
    onSelectMask: () -> Unit,
    onToggleVisibility: () -> Unit,
) {
    val bg = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (isInGroup) 14.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Group nesting accent line
        if (isInGroup) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(38.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
            )
            Spacer(Modifier.width(6.dp))
        }

        // Clipping mask downward-pointing bent arrow indicator
        if (layer.clippingMask) {
            ClippingArrowIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(end = 5.dp)
                    .size(width = 12.dp, height = 22.dp),
            )
        }

        Surface(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .border(
                    width = if (isSelected) 1.5.dp else 1.dp,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(12.dp),
                )
                .clickable(onClick = onSelectLayer),
            color = bg,
            shape = RoundedCornerShape(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                // Live Layer Preview Thumbnail over checkerboard
                val validThumb = thumbnail?.takeIf { !it.isRecycled }
                val thumbImage = remember(validThumb) { validThumb?.asImageBitmap() }
                Box(
                    modifier = Modifier
                        .size(width = 38.dp, height = 30.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .border(
                            width = if (isSelected && !isEditingMask) 1.5.dp else 1.dp,
                            color = if (isSelected && !isEditingMask) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
                            },
                            shape = RoundedCornerShape(6.dp),
                        )
                        .clickable(onClick = onSelectLayer),
                    contentAlignment = Alignment.Center,
                ) {
                    ThumbnailCheckerboard(modifier = Modifier.fillMaxSize())
                    if (thumbImage != null) {
                        Image(
                            bitmap = thumbImage,
                            contentDescription = layer.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Text(
                            text = layer.blendMode.displayName.take(1),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color(0xFF424854),
                        )
                    }
                }

                // Secondary Clickable Layer Mask Thumbnail (shown when layer has a mask)
                if (layer.hasLayerMask) {
                    val validMask = maskThumbnail?.takeIf { !it.isRecycled }
                    val maskImage = remember(validMask) { validMask?.asImageBitmap() }
                    Box(
                        modifier = Modifier
                            .size(width = 28.dp, height = 30.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White)
                            .border(
                                width = if (isEditingMask) 2.dp else 1.dp,
                                color = if (isEditingMask) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                },
                                shape = RoundedCornerShape(6.dp),
                            )
                            .clickable(onClick = onSelectMask),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (maskImage != null) {
                            Image(
                                bitmap = maskImage,
                                contentDescription = labels.maskShort,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Contrast,
                                contentDescription = labels.maskShort,
                                modifier = Modifier.size(14.dp),
                                tint = if (isEditingMask) MaterialTheme.colorScheme.tertiary else Color(0xFF282B32),
                            )
                        }
                    }
                }

                // Layer Name + Metadata Badges
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = layer.name,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (layer.isReference) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                            ) {
                                Text(
                                    text = labels.refBadge,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = "${layer.blendMode.displayName} • ${(layer.opacity * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (layer.alphaLock) {
                            Text(
                                text = "α",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (isEditingMask) {
                            Text(
                                text = labels.maskShort,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        if (layer.isLocked) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(11.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onToggleVisibility,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = if (layer.isVisible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        contentDescription = stringResource(R.string.toggle_visibility),
                        modifier = Modifier.size(17.dp),
                        tint = if (layer.isVisible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ClippingArrowIndicator(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 1.8.dp.toPx()
        // Bent arrow: starts at right-center, goes left, turns downward to point at base layer below
        val stemPath = Path().apply {
            moveTo(w, h * 0.28f)
            lineTo(w * 0.35f, h * 0.28f)
            lineTo(w * 0.35f, h * 0.85f)
        }
        drawPath(
            path = stemPath,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        // Downward arrowhead
        val head = Path().apply {
            moveTo(w * 0.05f, h * 0.62f)
            lineTo(w * 0.35f, h * 0.9f)
            lineTo(w * 0.65f, h * 0.62f)
        }
        drawPath(
            path = head,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun ThumbnailCheckerboard(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val cell = 5.dp.toPx()
        val cols = ceil(size.width / cell).toInt()
        val rows = ceil(size.height / cell).toInt()
        val light = Color(0xFFE2E5EC)
        val dark = Color(0xFFBDC3CE)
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

@Composable
private fun RenameLayerDialog(
    initialName: String,
    title: String,
    fieldLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(fieldLabel) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.trim().isNotEmpty(),
            ) {
                Text(stringResource(R.string.done))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun BackgroundLayerRow(
    backgroundColorArgb: Int,
    backgroundVisible: Boolean,
    onToggleVisible: () -> Unit,
    onSelectColor: (Int) -> Unit,
) {
    val bgPresets = listOf(
        AndroidColor.WHITE,
        0xFFF5F0E6.toInt(),
        0xFF8C93A0.toInt(),
        0xFF282B32.toInt(),
        0xFF111216.toInt(),
    )

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (backgroundVisible) Color(backgroundColorArgb) else MaterialTheme.colorScheme.surfaceVariant)
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (!backgroundVisible) {
                            Icon(Icons.Rounded.GridOn, null, modifier = Modifier.size(13.dp))
                        }
                    }
                    Text(
                        text = stringResource(R.string.background_label),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }

                IconButton(onClick = onToggleVisible, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = if (backgroundVisible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        contentDescription = stringResource(R.string.toggle_visibility),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                bgPresets.forEach { argb ->
                    val selected = backgroundVisible && backgroundColorArgb == argb
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color(argb))
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                shape = CircleShape,
                            )
                            .clickable { onSelectColor(argb) },
                    )
                }
            }
        }
    }
}
