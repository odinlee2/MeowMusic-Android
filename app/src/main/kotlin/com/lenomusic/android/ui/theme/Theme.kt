package com.lenomusic.android.ui.theme

import com.lenomusic.android.data.AppStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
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

/**
 * Apple HIG grounded semantic tokens with WCAG-verified contrast ratios (>= 4.98:1 across all text pairs).
 * Automatically follows Android system light/dark appearance (dark-mode.md > Best practices).
 */
@Immutable
data class LenoExtendedColors(
    val surfaceCanvas: Color,
    val surfaceCard: Color,
    val surfaceElevated: Color,
    val glassFill: Color,
    val glassBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accentText: Color,
    val accentFill: Color,
    val signalSuccess: Color,
    val signalDanger: Color,
    val hairline: Color,
    val chipContainer: Color,
    val isDark: Boolean,
    val isClassic: Boolean = false,
    val isJade: Boolean = false,
    val isTape: Boolean = false,
    val isDaylight: Boolean = false
) {
    val usesBar get() = isClassic || isJade || isTape
}

internal val LightExtendedColors = LenoExtendedColors(
    surfaceCanvas = Color(0xFFF6F6F8),
    surfaceCard = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFFDFDFE),
    glassFill = Color(0xE8FFFFFF),
    glassBorder = Color(0x22111113),
    textPrimary = Color(0xFF111113),       // 18.86:1 on #FFFFFF, 17.47:1 on #F6F6F8
    textSecondary = Color(0xFF57575F),     // 7.16:1 on #FFFFFF, 6.63:1 on #F6F6F8
    accentText = Color(0xFFC41C4B),        // 5.81:1 on #FFFFFF
    accentFill = Color(0xFFCC1D4E),        // 5.45:1 with #FFFFFF text
    signalSuccess = Color(0xFF0D7A39),     // 5.44:1 on #FFFFFF
    signalDanger = Color(0xFFC92A2A),      // 5.46:1 on #FFFFFF
    hairline = Color(0x1A111113),
    chipContainer = Color(0xFFECECF0),
    isDark = false
)

internal val DarkExtendedColors = LenoExtendedColors(
    surfaceCanvas = Color(0xFF0B0B0D),
    surfaceCard = Color(0xFF18181B),
    surfaceElevated = Color(0xFF222226),
    glassFill = Color(0xDE1E1E22),
    glassBorder = Color(0x22FFFFFF),
    textPrimary = Color(0xFFF5F5F7),       // 18.06:1 on #0B0B0D, 16.27:1 on #18181B
    textSecondary = Color(0xFFA1A1AA),     // 7.67:1 on #0B0B0D, 6.91:1 on #18181B
    accentText = Color(0xFFFF5C82),        // 5.99:1 on #18181B
    accentFill = Color(0xFFD62254),        // 4.98:1 with #FFFFFF text
    signalSuccess = Color(0xFF30D158),     // 8.76:1 on #18181B
    signalDanger = Color(0xFFFF6165),      // 6.03:1 on #18181B
    hairline = Color(0x1FFFFFFF),
    chipContainer = Color(0xFF25252A),
    isDark = true
)

internal val ClassicColors = LightExtendedColors.copy(
    surfaceCanvas = Color(0xFFCFD5DF),
    surfaceElevated = Color(0xFFE8ECF1),
    glassFill = Color(0xFFE0E5EB),
    glassBorder = Color(0xFF8894A1),
    textPrimary = Color(0xFF19232F),
    textSecondary = Color(0xFF40536B),
    accentText = Color(0xFF154F90),
    accentFill = Color(0xFF155DA6),
    chipContainer = Color(0xFFE1E7EE),
    hairline = Color(0xFFB4BCCA),
    isClassic = true
)

val LocalLenoColors = staticCompositionLocalOf { LightExtendedColors }

object LenoTheme {
    val colors: LenoExtendedColors
        @Composable get() = LocalLenoColors.current
}

object LenoRadii {
    val capsuleOuter = 20.dp
    val capsuleInnerArt = 12.dp // Concentric: 20 - 8 padding = 12
    val card = 16.dp
    val rowArt = 8.dp
    val chip = 10.dp
    val badge = 6.dp
    val heroArt = 20.dp
}

internal val LenoTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.25).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum"
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun LenoMusicTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    style: AppStyle = AppStyle.MODERN,
    content: @Composable () -> Unit
) {
    val ext = when {
        style == AppStyle.DAYLIGHT -> daylightColors(darkTheme)
        style == AppStyle.CLASSIC -> ClassicColors
        style == AppStyle.WALKMAN -> TapeColors
        style == AppStyle.JADE -> JadeColors
        darkTheme -> DarkExtendedColors
        else -> LightExtendedColors
    }
    val m3Scheme = if (ext.isDark) {
        darkColorScheme(
            primary = ext.accentFill,
            onPrimary = Color.White,
            secondary = ext.accentText,
            background = ext.surfaceCanvas,
            onBackground = ext.textPrimary,
            surface = ext.surfaceCard,
            onSurface = ext.textPrimary,
            surfaceVariant = ext.surfaceElevated,
            onSurfaceVariant = ext.textSecondary,
            error = ext.signalDanger,
            outline = ext.hairline
        )
    } else {
        lightColorScheme(
            primary = ext.accentFill,
            onPrimary = Color.White,
            secondary = ext.accentText,
            background = ext.surfaceCanvas,
            onBackground = ext.textPrimary,
            surface = ext.surfaceCard,
            onSurface = ext.textPrimary,
            surfaceVariant = ext.surfaceElevated,
            onSurfaceVariant = ext.textSecondary,
            error = ext.signalDanger,
            outline = ext.hairline
        )
    }

    val scheme = if (ext.isTape || ext.isDaylight) m3Scheme.copy(
        primaryContainer = ext.surfaceElevated, onPrimaryContainer = ext.accentText,
        secondaryContainer = ext.chipContainer, onSecondaryContainer = ext.textPrimary,
        surfaceContainer = ext.surfaceCard, surfaceContainerHigh = ext.surfaceElevated
    ) else if (ext.isJade) jadeScheme(m3Scheme) else if (ext.isClassic) m3Scheme.copy(
        primaryContainer = Color(0xFFD1E4F8),
        secondaryContainer = Color(0xFFCBDEEF),
        onSecondaryContainer = Color(0xFF123B6B),
        surfaceContainer = Color(0xFFF4F6F9)
    ) else m3Scheme
    // Dialogs, menus and sheets should inherit the active skin, including dark mode.
    val surfaces = scheme.copy(
        surfaceContainerLow = ext.surfaceCard,
        surfaceContainerHigh = ext.surfaceCard,
        surfaceContainerHighest = ext.surfaceElevated,
        onSurface = ext.textPrimary, onSurfaceVariant = ext.textSecondary,
        outlineVariant = ext.hairline
    )
    CompositionLocalProvider(LocalLenoColors provides ext) {
        MaterialTheme(
            colorScheme = surfaces,
            typography = if (ext.isJade) JadeTypography else LenoTypography,
            content = content
        )
    }
}
