package com.jottix.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.jottix.app.domain.model.ThemeMode

private val StudioDarkColors = darkColorScheme(
    primary = Color(0xFF64A2FF),
    onPrimary = Color(0xFF07162B),
    primaryContainer = Color(0xFF1C355E),
    onPrimaryContainer = Color(0xFFDCEBFF),
    secondary = Color(0xFF8FB8FF),
    onSecondary = Color(0xFF0D1E38),
    secondaryContainer = Color(0xFF252B38),
    onSecondaryContainer = Color(0xFFE5EAF4),
    tertiary = Color(0xFFA78BFA),
    onTertiary = Color(0xFF1D1040),
    tertiaryContainer = Color(0xFF2D234A),
    onTertiaryContainer = Color(0xFFEDE4FF),
    background = Color(0xFF111318),
    onBackground = Color(0xFFF2F4F8),
    surface = Color(0xFF191C24),
    onSurface = Color(0xFFF2F4F8),
    surfaceVariant = Color(0xFF232834),
    onSurfaceVariant = Color(0xFFA2AAB8),
    surfaceContainerLowest = Color(0xFF0C0E13),
    surfaceContainerLow = Color(0xFF151820),
    surfaceContainer = Color(0xFF1C202A),
    surfaceContainerHigh = Color(0xFF232834),
    surfaceContainerHighest = Color(0xFF2C3241),
    outline = Color(0xFF434B5E),
    outlineVariant = Color(0xFF2A303E),
    error = Color(0xFFFF6B7A),
    onError = Color(0xFF2F090E),
)

private val StudioLightColors = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF16357A),
    secondary = Color(0xFF475569),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3E8F1),
    onSecondaryContainer = Color(0xFF1C2638),
    tertiary = Color(0xFF7C3AED),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEDE9FE),
    onTertiaryContainer = Color(0xFF3B1A7A),
    background = Color(0xFFEDF0F5),
    onBackground = Color(0xFF12151C),
    surface = Color(0xFFFAFBFE),
    onSurface = Color(0xFF12151C),
    surfaceVariant = Color(0xFFE4E8F0),
    onSurfaceVariant = Color(0xFF4F5868),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F6FA),
    surfaceContainer = Color(0xFFECEFF5),
    surfaceContainerHigh = Color(0xFFE3E7F0),
    surfaceContainerHighest = Color(0xFFD8DEE9),
    outline = Color(0xFFB3BCCB),
    outlineVariant = Color(0xFFD5DCE7),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
)

private val JottixTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.5).sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp,
    ),
)

@Composable
fun isDarkStudioTheme(themeMode: ThemeMode): Boolean = when (themeMode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
}

@Composable
fun JottixTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    content: @Composable () -> Unit,
) {
    val dark = isDarkStudioTheme(themeMode)
    MaterialTheme(
        colorScheme = if (dark) StudioDarkColors else StudioLightColors,
        typography = JottixTypography,
        content = content,
    )
}
