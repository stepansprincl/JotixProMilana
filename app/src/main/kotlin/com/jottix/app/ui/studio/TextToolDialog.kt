package com.jottix.app.ui.studio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FormatAlignCenter
import androidx.compose.material.icons.rounded.FormatAlignLeft
import androidx.compose.material.icons.rounded.FormatAlignRight
import androidx.compose.material.icons.rounded.FormatBold
import androidx.compose.material.icons.rounded.FormatItalic
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jottix.app.domain.text.TextAlignOption
import com.jottix.app.domain.text.TextFontFamily
import com.jottix.app.domain.text.TextLayerConfig
import kotlin.math.roundToInt

/**
 * Optional localized labels for [TextToolDialog].
 */
data class TextToolDialogLabels(
    val title: String = "Add Text",
    val placeholder: String = "Enter text…",
    val fontSans: String = "Sans",
    val fontSerif: String = "Serif",
    val fontMono: String = "Mono",
    val fontCursive: String = "Script",
    val bold: String = "Bold",
    val italic: String = "Italic",
    val fontSize: String = "Size",
    val letterSpacing: String = "Spacing",
    val cancel: String = "Cancel",
    val commit: String = "Add to Canvas",
)

/**
 * Clean tablet dialog for authoring & styling a [TextLayerConfig] before committing to canvas.
 */
@Composable
fun TextToolDialog(
    initialConfig: TextLayerConfig,
    onDismiss: () -> Unit,
    onCommit: (TextLayerConfig) -> Unit,
    labels: TextToolDialogLabels = TextToolDialogLabels(),
) {
    var config by remember(initialConfig) { mutableStateOf(initialConfig) }

    val previewFontFamily = when (config.fontFamily) {
        TextFontFamily.SANS -> FontFamily.SansSerif
        TextFontFamily.SERIF -> FontFamily.Serif
        TextFontFamily.MONOSPACE -> FontFamily.Monospace
        TextFontFamily.CURSIVE -> FontFamily.Cursive
    }
    val previewAlign = when (config.align) {
        TextAlignOption.LEFT -> TextAlign.Start
        TextAlignOption.CENTER -> TextAlign.Center
        TextAlignOption.RIGHT -> TextAlign.End
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .padding(24.dp)
                .widthIn(min = 340.dp, max = 520.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 8.dp,
            shadowElevation = 16.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = labels.title,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    // Active text color indicator swatch
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(config.colorArgb)),
                    )
                }

                // Live styled text input
                OutlinedTextField(
                    value = config.text,
                    onValueChange = { config = config.copy(text = it) },
                    placeholder = { Text(labels.placeholder) },
                    minLines = 2,
                    maxLines = 5,
                    textStyle = TextStyle(
                        fontFamily = previewFontFamily,
                        fontWeight = if (config.isBold) FontWeight.Bold else FontWeight.Normal,
                        fontStyle = if (config.isItalic) FontStyle.Italic else FontStyle.Normal,
                        textAlign = previewAlign,
                        fontSize = 18.sp,
                        letterSpacing = config.letterSpacing.em,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                // Font family chips
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val fonts = listOf(
                        TextFontFamily.SANS to labels.fontSans,
                        TextFontFamily.SERIF to labels.fontSerif,
                        TextFontFamily.MONOSPACE to labels.fontMono,
                        TextFontFamily.CURSIVE to labels.fontCursive,
                    )
                    for ((family, label) in fonts) {
                        val selected = config.fontFamily == family
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                                )
                                .clickable { config = config.copy(fontFamily = family) }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                    }
                }

                // Bold / Italic + Alignment row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StyleToggleChip(
                            icon = Icons.Rounded.FormatBold,
                            contentDescription = labels.bold,
                            selected = config.isBold,
                            onClick = { config = config.copy(isBold = !config.isBold) },
                        )
                        StyleToggleChip(
                            icon = Icons.Rounded.FormatItalic,
                            contentDescription = labels.italic,
                            selected = config.isItalic,
                            onClick = { config = config.copy(isItalic = !config.isItalic) },
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StyleToggleChip(
                            icon = Icons.Rounded.FormatAlignLeft,
                            contentDescription = "Left",
                            selected = config.align == TextAlignOption.LEFT,
                            onClick = { config = config.copy(align = TextAlignOption.LEFT) },
                        )
                        StyleToggleChip(
                            icon = Icons.Rounded.FormatAlignCenter,
                            contentDescription = "Center",
                            selected = config.align == TextAlignOption.CENTER,
                            onClick = { config = config.copy(align = TextAlignOption.CENTER) },
                        )
                        StyleToggleChip(
                            icon = Icons.Rounded.FormatAlignRight,
                            contentDescription = "Right",
                            selected = config.align == TextAlignOption.RIGHT,
                            onClick = { config = config.copy(align = TextAlignOption.RIGHT) },
                        )
                    }
                }

                // Font size slider
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = labels.fontSize,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${config.fontSizePx.roundToInt()} px",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Slider(
                        value = config.fontSizePx.coerceIn(16f, 320f),
                        onValueChange = { config = config.copy(fontSizePx = it) },
                        valueRange = 16f..320f,
                    )
                }

                // Letter spacing slider
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = labels.letterSpacing,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = String.format("%.2f em", config.letterSpacing),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Slider(
                        value = config.letterSpacing.coerceIn(-0.05f, 0.4f),
                        onValueChange = { config = config.copy(letterSpacing = it) },
                        valueRange = -0.05f..0.4f,
                    )
                }

                // Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(labels.cancel)
                    }
                    Button(
                        onClick = { onCommit(config) },
                        enabled = config.text.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(labels.commit)
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleToggleChip(
    icon: ImageVector,
    contentDescription: String,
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
            .size(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = fg,
            modifier = Modifier.size(19.dp),
        )
    }
}
