package com.jottix.app.ui.studio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.jottix.app.R
import com.jottix.app.domain.model.ExportFormat
import com.jottix.app.domain.model.InputMode
import com.jottix.app.domain.model.ProjectMetadata
import com.jottix.app.domain.model.StudioSettings
import com.jottix.app.domain.model.ThemeMode
import kotlin.math.roundToInt

private enum class ExportChoice(val label: String, val imageFormat: ExportFormat?) {
    PNG("PNG", ExportFormat.PNG),
    JPEG("JPG", ExportFormat.JPEG),
    WEBP("WebP", ExportFormat.WEBP),
    PSD("PSD", null),
}

@Composable
fun ExportDialog(
    project: ProjectMetadata,
    timelapseFrameCount: Int = 0,
    isExportingTimelapse: Boolean = false,
    onDismiss: () -> Unit,
    onExport: (format: ExportFormat, includeBackground: Boolean, quality: Int) -> Unit,
    onExportPsd: () -> Unit = {},
    onExportTimelapse: () -> Unit = {},
) {
    var selectedChoice by remember { mutableStateOf(ExportChoice.PNG) }
    var includeBackground by remember { mutableStateOf(project.backgroundVisible) }
    var quality by remember { mutableIntStateOf(95) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.widthIn(min = 340.dp, max = 460.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier
                    .padding(22.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = stringResource(R.string.export_title),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = "${project.title} • ${project.width} × ${project.height} px (${project.dpi} DPI)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportChoice.entries.forEach { choice ->
                        FilterChip(
                            selected = selectedChoice == choice,
                            onClick = { selectedChoice = choice },
                            label = { Text(choice.label) },
                        )
                    }
                }

                if (selectedChoice == ExportChoice.PSD) {
                    Text(
                        text = stringResource(R.string.export_psd_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    if (selectedChoice != ExportChoice.JPEG) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.include_background),
                            subtitle = stringResource(R.string.include_background_hint),
                            checked = includeBackground,
                            onCheckedChange = { includeBackground = it },
                        )
                    }

                    if (selectedChoice != ExportChoice.PNG) {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(stringResource(R.string.export_quality), style = MaterialTheme.typography.bodyMedium)
                                Text("$quality%", style = MaterialTheme.typography.labelMedium)
                            }
                            Slider(
                                value = quality.toFloat(),
                                onValueChange = { quality = it.toInt() },
                                valueRange = 60f..100f,
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Timelapse MP4 Export section
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.timelapse_section),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = stringResource(R.string.timelapse_frames_count, timelapseFrameCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        onClick = onExportTimelapse,
                        enabled = timelapseFrameCount > 0 && !isExportingTimelapse,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Movie,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.timelapse_export_mp4))
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.cancel))
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val imgFmt = selectedChoice.imageFormat
                            if (imgFmt == null) {
                                onExportPsd()
                            } else {
                                onExport(imgFmt, includeBackground, quality)
                            }
                        },
                    ) {
                        Text(
                            text = if (selectedChoice == ExportChoice.PSD) {
                                stringResource(R.string.export_psd_button)
                            } else {
                                stringResource(R.string.export_save_button)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun StudioSettingsDialog(
    settings: StudioSettings,
    project: ProjectMetadata?,
    isFlippedHorizontal: Boolean = false,
    isFlippedVertical: Boolean = false,
    timelapseFrameCount: Int = 0,
    onUpdateSettings: ((StudioSettings) -> StudioSettings) -> Unit,
    onFlipHorizontal: () -> Unit = {},
    onFlipVertical: () -> Unit = {},
    onExportTimelapse: () -> Unit = {},
    onClearTimelapse: () -> Unit = {},
    onResetViewport: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.widthIn(min = 340.dp, max = 500.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier
                    .padding(22.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.studio_settings_title),
                    style = MaterialTheme.typography.titleLarge,
                )

                // Input mode
                Text(
                    text = stringResource(R.string.input_mode_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.inputMode == InputMode.STYLUS_ONLY_DRAW,
                        onClick = { onUpdateSettings { it.copy(inputMode = InputMode.STYLUS_ONLY_DRAW) } },
                        label = { Text(stringResource(R.string.input_stylus_only)) },
                    )
                    FilterChip(
                        selected = settings.inputMode == InputMode.STYLUS_AND_FINGER_DRAW,
                        onClick = { onUpdateSettings { it.copy(inputMode = InputMode.STYLUS_AND_FINGER_DRAW) } },
                        label = { Text(stringResource(R.string.input_stylus_and_finger)) },
                    )
                }

                // Theme mode
                Text(
                    text = stringResource(R.string.theme_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.themeMode == ThemeMode.DARK,
                        onClick = { onUpdateSettings { it.copy(themeMode = ThemeMode.DARK) } },
                        label = { Text(stringResource(R.string.theme_dark)) },
                    )
                    FilterChip(
                        selected = settings.themeMode == ThemeMode.LIGHT,
                        onClick = { onUpdateSettings { it.copy(themeMode = ThemeMode.LIGHT) } },
                        label = { Text(stringResource(R.string.theme_light)) },
                    )
                    FilterChip(
                        selected = settings.themeMode == ThemeMode.SYSTEM,
                        onClick = { onUpdateSettings { it.copy(themeMode = ThemeMode.SYSTEM) } },
                        label = { Text(stringResource(R.string.theme_system)) },
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsSwitchRow(
                    title = stringResource(R.string.left_handed_mode),
                    subtitle = stringResource(R.string.left_handed_mode_hint),
                    checked = settings.leftHandedMode,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(leftHandedMode = v) } },
                )

                SettingsSwitchRow(
                    title = stringResource(R.string.stylus_hover_cursor),
                    subtitle = stringResource(R.string.stylus_hover_cursor_hint),
                    checked = settings.showStylusHoverCursor,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(showStylusHoverCursor = v) } },
                )

                SettingsSwitchRow(
                    title = stringResource(R.string.quick_shape_enabled),
                    subtitle = stringResource(R.string.quick_shape_hint),
                    checked = settings.quickShapeEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(quickShapeEnabled = v) } },
                )

                SettingsSwitchRow(
                    title = stringResource(R.string.gesture_two_finger_undo),
                    subtitle = stringResource(R.string.gesture_three_finger_redo_hint),
                    checked = settings.twoFingerUndoEnabled,
                    onCheckedChange = { v ->
                        onUpdateSettings { it.copy(twoFingerUndoEnabled = v, threeFingerRedoEnabled = v) }
                    },
                )

                SettingsSwitchRow(
                    title = stringResource(R.string.gesture_long_press_eyedropper),
                    subtitle = stringResource(R.string.gesture_long_press_eyedropper_hint),
                    checked = settings.longPressEyedropperEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(longPressEyedropperEnabled = v) } },
                )

                SettingsSwitchRow(
                    title = stringResource(R.string.gesture_four_finger_zen),
                    subtitle = stringResource(R.string.gesture_four_finger_zen_hint),
                    checked = settings.fourFingerZenEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(fourFingerZenEnabled = v) } },
                )

                SettingsSwitchRow(
                    title = stringResource(R.string.gesture_three_finger_quickmenu),
                    subtitle = stringResource(R.string.gesture_three_finger_quickmenu_hint),
                    checked = settings.threeFingerQuickMenuEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(threeFingerQuickMenuEnabled = v) } },
                )

                SettingsSwitchRow(
                    title = stringResource(R.string.timelapse_enabled),
                    subtitle = stringResource(R.string.timelapse_enabled_hint),
                    checked = settings.timelapseEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(timelapseEnabled = v) } },
                )

                if (timelapseFrameCount > 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = {
                                onDismiss()
                                onExportTimelapse()
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Movie, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "${stringResource(R.string.timelapse_export_mp4)} ($timelapseFrameCount)",
                                maxLines = 1,
                            )
                        }
                        TextButton(onClick = onClearTimelapse) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.timelapse_clear))
                        }
                    }
                }

                // Fill / ColorDrop threshold slider
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.fill_tolerance_label),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "${(settings.fillTolerance.coerceIn(0.01f, 0.85f) * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = settings.fillTolerance.coerceIn(0.01f, 0.85f),
                        onValueChange = { v ->
                            onUpdateSettings { it.copy(fillTolerance = v.coerceIn(0.01f, 0.85f)) }
                        },
                        valueRange = 0.01f..0.85f,
                    )
                }

                // Canvas view flip actions
                Text(
                    text = stringResource(R.string.canvas_actions_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = isFlippedHorizontal,
                        onClick = onFlipHorizontal,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Flip,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = { Text(stringResource(R.string.flip_horizontal)) },
                    )
                    FilterChip(
                        selected = isFlippedVertical,
                        onClick = onFlipVertical,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Flip,
                                contentDescription = null,
                                modifier = Modifier
                                    .size(16.dp)
                                    .rotate(90f),
                            )
                        },
                        label = { Text(stringResource(R.string.flip_vertical)) },
                    )
                }

                if (project != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = stringResource(R.string.canvas_info_label),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${project.width} × ${project.height} px • ${project.dpi} DPI • ${project.layers.size} ${stringResource(R.string.layers_unit)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            onResetViewport()
                            onDismiss()
                        },
                    ) {
                        Text(stringResource(R.string.fit_canvas))
                    }
                    Button(onClick = onDismiss) {
                        Text(stringResource(R.string.done))
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
