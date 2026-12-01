package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.example.core.model.AccentPalette
import com.example.core.model.ThemeMode

@Immutable
data class SoftphoneExtendedColors(
    val sim1Accent: Color,
    val sim2Accent: Color,
    val esimAccent: Color,
    val sipAccent: Color,
    val callActive: Color,
    val callEnd: Color,
    val callHold: Color,
    val callMissed: Color,
    val dialKeyBackground: Color,
    val dialKeyBorder: Color,
    val cardBorder: Color,
    val isDark: Boolean,
)

val LocalSoftphoneColors = staticCompositionLocalOf {
    SoftphoneExtendedColors(
        sim1Accent = Sim1Sapphire,
        sim2Accent = Sim2Amber,
        esimAccent = EsimViolet,
        sipAccent = SipEmerald,
        callActive = CallActiveGreen,
        callEnd = CallEndCrimson,
        callHold = CallHoldAmber,
        callMissed = CallMissedCoral,
        dialKeyBackground = AmoledSurfaceElevated,
        dialKeyBorder = AmoledOutline,
        cardBorder = AmoledOutline,
        isDark = true,
    )
}

private fun buildAmoledColorScheme(accent: Color) = darkColorScheme(
    primary = accent,
    onPrimary = Color(0xFF001A14),
    primaryContainer = lerp(AmoledSurfaceElevated, accent, 0.25f),
    onPrimaryContainer = lerp(Color.White, accent, 0.45f),
    secondary = Sim1Sapphire,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF102446),
    onSecondaryContainer = Color(0xFFBFDBFE),
    tertiary = EsimViolet,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF231747),
    onTertiaryContainer = Color(0xFFDDD6FE),
    background = AmoledBlack,
    onBackground = TextPrimaryDark,
    surface = AmoledSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = AmoledSurfaceElevated,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = AmoledBlack,
    surfaceContainerLow = AmoledSurface,
    surfaceContainer = AmoledSurfaceElevated,
    surfaceContainerHigh = AmoledSurfaceHigh,
    surfaceContainerHighest = Color(0xFF202A38),
    outline = AmoledOutline,
    outlineVariant = Color(0xFF1A2230),
    error = CallEndCrimson,
    onError = Color.White,
    errorContainer = Color(0xFF3F1219),
    onErrorContainer = Color(0xFFFECACA),
)

private fun buildGraphiteDarkColorScheme(accent: Color) = darkColorScheme(
    primary = accent,
    onPrimary = Color(0xFF001A14),
    primaryContainer = lerp(DarkSurfaceElevated, accent, 0.28f),
    onPrimaryContainer = lerp(Color.White, accent, 0.45f),
    secondary = Sim1Sapphire,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF172C52),
    onSecondaryContainer = Color(0xFFBFDBFE),
    tertiary = EsimViolet,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF2C1E57),
    onTertiaryContainer = Color(0xFFDDD6FE),
    background = DarkCanvas,
    onBackground = TextPrimaryDark,
    surface = DarkSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = DarkSurfaceElevated,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = DarkCanvas,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurfaceElevated,
    surfaceContainerHigh = DarkSurfaceHigh,
    surfaceContainerHighest = Color(0xFF2C3B54),
    outline = DarkOutline,
    outlineVariant = Color(0xFF1E293B),
    error = CallEndCrimson,
    onError = Color.White,
    errorContainer = Color(0xFF45121B),
    onErrorContainer = Color(0xFFFECACA),
)

private fun buildPorcelainLightColorScheme(accent: Color) = lightColorScheme(
    primary = accent,
    onPrimary = Color.White,
    primaryContainer = lerp(Color.White, accent, 0.16f),
    onPrimaryContainer = lerp(Color.Black, accent, 0.55f),
    secondary = Color(0xFF1D4ED8),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = Color(0xFF1E3A8A),
    tertiary = Color(0xFF6D28D9),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEDE9FE),
    onTertiaryContainer = Color(0xFF4C1D95),
    background = LightCanvas,
    onBackground = TextPrimaryLight,
    surface = LightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = LightSurfaceElevated,
    surfaceContainerHigh = LightSurfaceHigh,
    surfaceContainerHighest = Color(0xFFD5DEE8),
    outline = LightOutline,
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
)

val SoftphoneShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun UniversalSoftphoneTheme(
    themeMode: ThemeMode = ThemeMode.AMOLED,
    accentPalette: AccentPalette = AccentPalette.SIGNAL_TEAL,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val resolvedMode = when (themeMode) {
        ThemeMode.SYSTEM -> if (systemDark) ThemeMode.DARK else ThemeMode.LIGHT
        else -> themeMode
    }

    val darkAccent = Color(accentPalette.darkPrimaryHex)
    val lightAccent = Color(accentPalette.lightPrimaryHex)

    val colorScheme = when (resolvedMode) {
        ThemeMode.AMOLED -> buildAmoledColorScheme(darkAccent)
        ThemeMode.DARK -> buildGraphiteDarkColorScheme(darkAccent)
        ThemeMode.LIGHT -> buildPorcelainLightColorScheme(lightAccent)
        ThemeMode.SYSTEM -> buildGraphiteDarkColorScheme(darkAccent)
    }

    val extended = when (resolvedMode) {
        ThemeMode.AMOLED -> SoftphoneExtendedColors(
            sim1Accent = Sim1Sapphire,
            sim2Accent = Sim2Amber,
            esimAccent = EsimViolet,
            sipAccent = darkAccent,
            callActive = CallActiveGreen,
            callEnd = CallEndCrimson,
            callHold = CallHoldAmber,
            callMissed = CallMissedCoral,
            dialKeyBackground = AmoledSurfaceElevated,
            dialKeyBorder = Color(0xFF1D2634),
            cardBorder = Color(0xFF1A2332),
            isDark = true,
        )
        ThemeMode.DARK -> SoftphoneExtendedColors(
            sim1Accent = Sim1Sapphire,
            sim2Accent = Sim2Amber,
            esimAccent = EsimViolet,
            sipAccent = darkAccent,
            callActive = CallActiveGreen,
            callEnd = CallEndCrimson,
            callHold = CallHoldAmber,
            callMissed = CallMissedCoral,
            dialKeyBackground = DarkSurfaceElevated,
            dialKeyBorder = DarkOutline,
            cardBorder = Color(0xFF253247),
            isDark = true,
        )
        ThemeMode.LIGHT -> SoftphoneExtendedColors(
            sim1Accent = Color(0xFF2563EB),
            sim2Accent = Color(0xFFD97706),
            esimAccent = Color(0xFF7C3AED),
            sipAccent = lightAccent,
            callActive = Color(0xFF059669),
            callEnd = Color(0xFFDC2626),
            callHold = Color(0xFFD97706),
            callMissed = Color(0xFFE11D48),
            dialKeyBackground = Color.White,
            dialKeyBorder = Color(0xFFE2E8F0),
            cardBorder = Color(0xFFE2E8F0),
            isDark = false,
        )
        ThemeMode.SYSTEM -> LocalSoftphoneColors.current
    }

    CompositionLocalProvider(LocalSoftphoneColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = SoftphoneShapes,
            content = content,
        )
    }
}

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    UniversalSoftphoneTheme(
        themeMode = if (darkTheme) ThemeMode.AMOLED else ThemeMode.LIGHT,
        content = content,
    )
}
