package com.jottix.app.ui.gallery

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jottix.app.R
import com.jottix.app.domain.model.CanvasMemoryCalculator
import com.jottix.app.domain.model.CanvasPreset
import com.jottix.app.domain.model.CanvasPresets
import com.jottix.app.ui.theme.JottixLogoMark
import java.util.Locale

@Composable
fun NewCanvasDialog(
    screenWidthPx: Int,
    screenHeightPx: Int,
    onDismiss: () -> Unit,
    onCreate: (title: String, width: Int, height: Int, dpi: Int, bgColorArgb: Int, bgVisible: Boolean) -> Unit,
) {
    val isCzech = LocalConfiguration.current.locales[0].language.equals("cs", ignoreCase = true)
    val presets = remember(screenWidthPx, screenHeightPx) {
        CanvasPresets.builtIn(screenWidthPx, screenHeightPx)
    }

    val defaultUntitled = stringResource(R.string.untitled_artwork)
    var title by remember { mutableStateOf(defaultUntitled) }
    var selectedPresetId by remember { mutableStateOf(presets.getOrNull(2)?.id ?: presets.first().id) }
    var widthText by remember { mutableStateOf((presets.getOrNull(2)?.width ?: 2048).toString()) }
    var heightText by remember { mutableStateOf((presets.getOrNull(2)?.height ?: 2048).toString()) }
    var dpiText by remember { mutableStateOf("300") }
    var bgColorArgb by remember { mutableIntStateOf(AndroidColor.WHITE) }
    var bgVisible by remember { mutableStateOf(true) }

    val parsedW = widthText.toIntOrNull() ?: 0
    val parsedH = heightText.toIntOrNull() ?: 0
    val parsedDpi = (dpiText.toIntOrNull() ?: 300).coerceIn(72, 1200)
    val isValid = CanvasMemoryCalculator.isValidDimensions(parsedW, parsedH)
    val maxLayers = remember(parsedW, parsedH) {
        if (isValid) CanvasMemoryCalculator.estimateMaxLayers(parsedW, parsedH) else 0
    }
    val layerMb = remember(parsedW, parsedH) {
        if (isValid) CanvasMemoryCalculator.megabytesPerLayer(parsedW, parsedH) else 0f
    }

    val dialogShape = RoundedCornerShape(24.dp)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .widthIn(min = 340.dp, max = 780.dp)
                .fillMaxWidth(0.92f)
                .heightIn(max = 650.dp)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f), dialogShape),
            shape = dialogShape,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    JottixLogoMark(size = 30.dp)
                    Text(
                        text = stringResource(R.string.new_canvas_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    // Left column: Built-in presets
                    Column(modifier = Modifier.weight(1f)) {
                        SectionHeader(text = stringResource(R.string.presets_label))
                        Spacer(Modifier.height(10.dp))
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 370.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(presets, key = { it.id }) { preset ->
                                PresetRow(
                                    preset = preset,
                                    isCzech = isCzech,
                                    selected = selectedPresetId == preset.id,
                                    onClick = {
                                        selectedPresetId = preset.id
                                        widthText = preset.width.toString()
                                        heightText = preset.height.toString()
                                        dpiText = preset.dpi.toString()
                                    },
                                )
                            }
                        }
                    }

                    // Right column: Custom dimensions, title, background & memory info
                    Column(
                        modifier = Modifier
                            .weight(1.15f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it },
                            label = { Text(stringResource(R.string.canvas_name_label)) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = widthText,
                                onValueChange = {
                                    widthText = it.filter(Char::isDigit).take(4)
                                    selectedPresetId = "custom"
                                },
                                label = { Text(stringResource(R.string.width_px)) },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    val tmp = widthText
                                    widthText = heightText
                                    heightText = tmp
                                    selectedPresetId = "custom"
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SwapHoriz,
                                    contentDescription = stringResource(R.string.swap_dimensions),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedTextField(
                                value = heightText,
                                onValueChange = {
                                    heightText = it.filter(Char::isDigit).take(4)
                                    selectedPresetId = "custom"
                                },
                                label = { Text(stringResource(R.string.height_px)) },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                        }

                        OutlinedTextField(
                            value = dpiText,
                            onValueChange = { dpiText = it.filter(Char::isDigit).take(4) },
                            label = { Text("DPI") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(0.5f),
                        )

                        // Background presets with visual swatch rings
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SectionHeader(text = stringResource(R.string.background_label))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val swatches = listOf(
                                    AndroidColor.WHITE to true,
                                    0xFFF5F0E6.toInt() to true,
                                    0xFF2C2F36.toInt() to true,
                                    0xFF111216.toInt() to true,
                                    AndroidColor.TRANSPARENT to false,
                                )
                                val transparentDesc = stringResource(R.string.transparent)
                                swatches.forEach { (argb, visible) ->
                                    val selected = bgVisible == visible && (!visible || bgColorArgb == argb)
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .border(
                                                width = if (selected) 2.dp else 1.dp,
                                                color = if (selected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    Color.Transparent
                                                },
                                                shape = CircleShape,
                                            )
                                            .clickable {
                                                bgColorArgb = argb
                                                bgVisible = visible
                                            }
                                            .semantics {
                                                if (!visible) contentDescription = transparentDesc
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(CircleShape)
                                                .background(if (visible) Color(argb) else Color.Transparent)
                                                .border(
                                                    width = 1.dp,
                                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                                                    shape = CircleShape,
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (!visible) {
                                                SwatchCheckerboard(modifier = Modifier.fillMaxSize())
                                                if (selected) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(18.dp)
                                                            .clip(CircleShape)
                                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Check,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(12.dp),
                                                            tint = MaterialTheme.colorScheme.onPrimary,
                                                        )
                                                    }
                                                }
                                            } else if (selected) {
                                                val lum = (
                                                    AndroidColor.red(argb) * 0.299 +
                                                        AndroidColor.green(argb) * 0.587 +
                                                        AndroidColor.blue(argb) * 0.114
                                                    )
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp),
                                                    tint = if (lum > 140) Color.Black else Color.White,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Memory / layer capacity summary
                        val infoShape = RoundedCornerShape(14.dp)
                        Surface(
                            shape = infoShape,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    width = 1.dp,
                                    color = if (isValid) {
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                    } else {
                                        MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                                    },
                                    shape = infoShape,
                                ),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                if (isValid) {
                                    Text(
                                        text = stringResource(R.string.max_layers_estimate, maxLayers),
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "%d × %d px • %.1f MB / %s",
                                            parsedW,
                                            parsedH,
                                            layerMb,
                                            stringResource(R.string.layer_unit),
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    Text(
                                        text = stringResource(
                                            R.string.invalid_dimensions_hint,
                                            CanvasMemoryCalculator.MIN_CANVAS_DIM,
                                            CanvasMemoryCalculator.MAX_CANVAS_DIM,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.cancel))
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = isValid,
                        shape = RoundedCornerShape(12.dp),
                        onClick = {
                            onCreate(
                                title.ifBlank { defaultUntitled },
                                parsedW,
                                parsedH,
                                parsedDpi,
                                bgColorArgb,
                                bgVisible,
                            )
                        },
                    ) {
                        Text(stringResource(R.string.create_canvas))
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text.uppercase(Locale.getDefault()),
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp,
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PresetRow(
    preset: CanvasPreset,
    isCzech: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val bg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }
    val borderWidth = if (selected) 1.5.dp else 1.dp

    // Proportional mini aspect-ratio icon
    val ratio = (preset.width.toFloat() / preset.height.coerceAtLeast(1).toFloat()).coerceIn(0.45f, 2.2f)
    val maxBox = 24f
    val iconW = if (ratio >= 1f) maxBox else maxBox * ratio
    val iconH = if (ratio >= 1f) maxBox / ratio else maxBox

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(borderWidth, borderColor, shape)
            .clickable(onClick = onClick),
        color = bg,
        shape = shape,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(30.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = iconW.dp, height = iconH.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                            },
                        )
                        .border(
                            width = 1.25.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.75f)
                            },
                            shape = RoundedCornerShape(4.dp),
                        ),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isCzech) preset.nameCs else preset.nameEn,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${preset.width} × ${preset.height} px • ${preset.dpi} DPI",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
private fun SwatchCheckerboard(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val cell = 6.dp.toPx()
        val cols = (size.width / cell).toInt() + 1
        val rows = (size.height / cell).toInt() + 1
        val light = Color(0xFFE2E6EE)
        val dark = Color(0xFFB3BCCB)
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
