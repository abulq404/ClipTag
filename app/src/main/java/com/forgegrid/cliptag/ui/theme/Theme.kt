package com.forgegrid.cliptag.ui.theme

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
import androidx.compose.ui.unit.dp

@Immutable
data class ClipTagExtendedColors(
    val cardBorder: Color,
    val infoPillBg: Color,
    val infoPillText: Color,
    val progressTrack: Color,
    val navInactivePill: Color,
    val success: Color,
    val successSoft: Color,
    val error: Color,
    val errorSoft: Color,
    val warning: Color,
    val textMuted: Color,
    val amber: Color,
    val onAmber: Color,
    val isDark: Boolean
)

val LocalClipTagColors = staticCompositionLocalOf {
    ClipTagExtendedColors(
        cardBorder = ClipTagBorderLight,
        infoPillBg = ClipTagIndigoSoft,
        infoPillText = ClipTagIndigo,
        progressTrack = ClipTagTrackLight,
        navInactivePill = ClipTagNavInactivePillLight,
        success = ClipTagSuccess,
        successSoft = ClipTagSuccessSoft,
        error = ClipTagError,
        errorSoft = ClipTagErrorSoft,
        warning = ClipTagWarning,
        textMuted = ClipTagTextMutedLight,
        amber = ClipTagAmber,
        onAmber = ClipTagTextPrimaryLight,
        isDark = false
    )
}

private val LightColorScheme = lightColorScheme(
    primary = ClipTagIndigo,
    onPrimary = Color.White,
    primaryContainer = ClipTagIndigoSoft,
    onPrimaryContainer = ClipTagIndigo,
    secondary = ClipTagAmber,
    onSecondary = ClipTagTextPrimaryLight,
    background = ClipTagLightSurfaceBg,
    onBackground = ClipTagTextPrimaryLight,
    surface = ClipTagCardLight,
    onSurface = ClipTagTextPrimaryLight,
    surfaceVariant = ClipTagLightSurfaceBg,
    onSurfaceVariant = ClipTagTextSecondaryLight,
    outline = ClipTagBorderLight,
    error = ClipTagError,
    onError = Color.White
)

private val DarkColorScheme = darkColorScheme(
    primary = ClipTagIndigo,
    onPrimary = Color.White,
    primaryContainer = ClipTagIndigoSoftDark,
    onPrimaryContainer = Color(0xFFBFC1FF),
    secondary = ClipTagAmber,
    onSecondary = ClipTagTextPrimaryLight,
    background = ClipTagDarkSurfaceBg,
    onBackground = ClipTagTextPrimaryDark,
    surface = ClipTagCardDark,
    onSurface = ClipTagTextPrimaryDark,
    surfaceVariant = Color(0xFF22243D),
    onSurfaceVariant = ClipTagTextSecondaryDark,
    outline = ClipTagBorderDark,
    error = ClipTagError,
    onError = Color.White
)

val ClipTagShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun ClipTagTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extendedColors = if (darkTheme) {
        ClipTagExtendedColors(
            cardBorder = ClipTagBorderDark,
            infoPillBg = ClipTagIndigoSoftDark,
            infoPillText = Color(0xFFB7B9FF),
            progressTrack = ClipTagTrackDark,
            navInactivePill = ClipTagNavInactivePillDark,
            success = ClipTagSuccess,
            successSoft = Color(0xFF10342A),
            error = ClipTagError,
            errorSoft = Color(0xFF3A1D21),
            warning = ClipTagAmber,
            textMuted = ClipTagTextMutedDark,
            amber = ClipTagAmber,
            onAmber = ClipTagTextPrimaryLight,
            isDark = true
        )
    } else {
        ClipTagExtendedColors(
            cardBorder = ClipTagBorderLight,
            infoPillBg = ClipTagIndigoSoft,
            infoPillText = ClipTagIndigo,
            progressTrack = ClipTagTrackLight,
            navInactivePill = ClipTagNavInactivePillLight,
            success = ClipTagSuccess,
            successSoft = ClipTagSuccessSoft,
            error = ClipTagError,
            errorSoft = ClipTagErrorSoft,
            warning = ClipTagWarning,
            textMuted = ClipTagTextMutedLight,
            amber = ClipTagAmber,
            onAmber = ClipTagTextPrimaryLight,
            isDark = false
        )
    }

    CompositionLocalProvider(LocalClipTagColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ClipTagTypography,
            shapes = ClipTagShapes,
            content = content
        )
    }
}

object ClipTagTokens {
    val colors: ClipTagExtendedColors
        @Composable get() = LocalClipTagColors.current
}
