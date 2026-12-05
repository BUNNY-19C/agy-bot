package com.bunny.agybot.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.bunny.agybot.data.model.ThemeMode

@Immutable
data class AgyPalette(
    val isDark: Boolean,
    val canvas: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceGlass: Color,
    val userBubble: Color,
    val codeBg: Color,
    val codeHeader: Color,
    val border: Color,
    val borderSubtle: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val onAccent: Color,
    val accentGlow: Color,
    val chipBg: Color,
    val statusOnline: Color,
    val statusWorking: Color,
    val statusError: Color,
    val errorBg: Color,
)

private val DarkPalette = AgyPalette(
    isDark = true,
    canvas = Color(0xFF060608),
    surface = Color(0xFF0F0F13),
    surfaceElevated = Color(0xFF17171E),
    surfaceGlass = Color(0xE614141A),
    userBubble = Color(0xFF21212A),
    codeBg = Color(0xFF0D0D12),
    codeHeader = Color(0xFF171720),
    border = Color(0xFF292933),
    borderSubtle = Color(0xFF1B1B23),
    textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFFA6A6B2),
    textMuted = Color(0xFF72727F),
    accent = Color(0xFFFFFFFF),
    onAccent = Color(0xFF070709),
    accentGlow = Color(0xFF7DD3FC),
    chipBg = Color(0xFF15151C),
    statusOnline = Color(0xFF34D399),
    statusWorking = Color(0xFFFBBF24),
    statusError = Color(0xFFF87171),
    errorBg = Color(0xFF2A1417),
)

private val LightPalette = AgyPalette(
    isDark = false,
    canvas = Color(0xFFFBFBF9),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFF3F3F6),
    surfaceGlass = Color(0xEBFFFFFF),
    userBubble = Color(0xFFECECF1),
    codeBg = Color(0xFFF4F4F7),
    codeHeader = Color(0xFFEAEAEF),
    border = Color(0xFFE2E2E8),
    borderSubtle = Color(0xFFEEEEF3),
    textPrimary = Color(0xFF0A0A0D),
    textSecondary = Color(0xFF52525C),
    textMuted = Color(0xFF767682),
    accent = Color(0xFF0A0A0D),
    onAccent = Color(0xFFFFFFFF),
    accentGlow = Color(0xFF2563EB),
    chipBg = Color(0xFFF1F1F5),
    statusOnline = Color(0xFF10B981),
    statusWorking = Color(0xFFD97706),
    statusError = Color(0xFFDC2626),
    errorBg = Color(0xFFFEE2E2),
)

val LocalAgyColors = staticCompositionLocalOf { DarkPalette }

private val AgyTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 31.sp,
        letterSpacing = (-0.5).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.25).sp,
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
        fontSize = 15.5.sp,
        lineHeight = 24.5.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp,
    ),
)

@Composable
fun AgyTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> systemDark
    }

    val palette = if (useDark) DarkPalette else LightPalette
    val colorScheme = if (useDark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.canvas,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            outlineVariant = palette.borderSubtle,
            error = palette.statusError,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.canvas,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            outlineVariant = palette.borderSubtle,
            error = palette.statusError,
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !useDark
                controller.isAppearanceLightNavigationBars = !useDark
            }
        }
    }

    CompositionLocalProvider(LocalAgyColors provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AgyTypography,
            content = content,
        )
    }
}
