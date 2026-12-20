package io.extend.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.extend.android.core.storage.ThemePreference

@Immutable
data class ExtendPalette(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceSubtle: Color,
    val border: Color,
    val borderStrong: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val accentFill: Color,
    val accentContent: Color,
    val dangerSurface: Color,
    val dangerContent: Color,
    val isDark: Boolean,
)

private val DarkExtendPalette = ExtendPalette(
    background = Color(0xFF0A0A0A),
    surface = Color(0xFF131313),
    surfaceElevated = Color(0xFF1A1A1A),
    surfaceSubtle = Color(0xFF161616),
    border = Color(0xFF262626),
    borderStrong = Color(0xFF3A3A3A),
    inkPrimary = Color(0xFFFAFAFA),
    inkSecondary = Color(0xFFB3B3B3),
    inkMuted = Color(0xFF787878),
    accentFill = Color(0xFFFAFAFA),
    accentContent = Color(0xFF0A0A0A),
    dangerSurface = Color(0xFFF2F2F2),
    dangerContent = Color(0xFF0E0E0E),
    isDark = true,
)

private val LightExtendPalette = ExtendPalette(
    background = Color(0xFFF7F7F7),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFEFEFEF),
    border = Color(0xFFE2E2E2),
    borderStrong = Color(0xFFC8C8C8),
    inkPrimary = Color(0xFF0D0D0D),
    inkSecondary = Color(0xFF555555),
    inkMuted = Color(0xFF828282),
    accentFill = Color(0xFF0D0D0D),
    accentContent = Color(0xFFFAFAFA),
    dangerSurface = Color(0xFF141414),
    dangerContent = Color(0xFFFAFAFA),
    isDark = false,
)

val LocalExtendPalette = staticCompositionLocalOf { DarkExtendPalette }

private val DarkColorScheme = darkColorScheme(
    primary = DarkExtendPalette.accentFill,
    onPrimary = DarkExtendPalette.accentContent,
    secondary = DarkExtendPalette.surfaceElevated,
    onSecondary = DarkExtendPalette.inkPrimary,
    background = DarkExtendPalette.background,
    onBackground = DarkExtendPalette.inkPrimary,
    surface = DarkExtendPalette.surface,
    onSurface = DarkExtendPalette.inkPrimary,
    surfaceVariant = DarkExtendPalette.surfaceSubtle,
    onSurfaceVariant = DarkExtendPalette.inkSecondary,
    outline = DarkExtendPalette.border,
    outlineVariant = DarkExtendPalette.border,
    error = DarkExtendPalette.dangerSurface,
    onError = DarkExtendPalette.dangerContent,
)

private val LightColorScheme = lightColorScheme(
    primary = LightExtendPalette.accentFill,
    onPrimary = LightExtendPalette.accentContent,
    secondary = LightExtendPalette.surfaceSubtle,
    onSecondary = LightExtendPalette.inkPrimary,
    background = LightExtendPalette.background,
    onBackground = LightExtendPalette.inkPrimary,
    surface = LightExtendPalette.surface,
    onSurface = LightExtendPalette.inkPrimary,
    surfaceVariant = LightExtendPalette.surfaceSubtle,
    onSurfaceVariant = LightExtendPalette.inkSecondary,
    outline = LightExtendPalette.border,
    outlineVariant = LightExtendPalette.border,
    error = LightExtendPalette.dangerSurface,
    onError = LightExtendPalette.dangerContent,
)

private val ExtendTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-1.1).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.7).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.4).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.1).sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        fontFeatureSettings = "tnum",
    ),
)

private val ExtendShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(16.dp),
)

object ExtendTheme {
    val palette: ExtendPalette
        @Composable get() = LocalExtendPalette.current
}

@Composable
fun ExtendTheme(
    preference: ThemePreference = ThemePreference.SYSTEM,
    content: @Composable () -> Unit,
) {
    val useDark = when (preference) {
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
        ThemePreference.LIGHT -> false
        ThemePreference.DARK -> true
    }
    val palette = if (useDark) DarkExtendPalette else LightExtendPalette
    val colorScheme = if (useDark) DarkColorScheme else LightColorScheme

    CompositionLocalProvider(LocalExtendPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ExtendTypography,
            shapes = ExtendShapes,
            content = content,
        )
    }
}
