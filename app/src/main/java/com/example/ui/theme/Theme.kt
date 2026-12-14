package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.example.data.preferences.AppThemeMode
import com.example.data.preferences.AppThemeStyle

@Immutable
data class MediaSaverExtendedColors(
    val topBarContainer: Color,
    val topBarContent: Color,
    val isTopBarDark: Boolean,
    val cardContainer: Color,
    val cardBorder: Color,
    val success: Color
)

val LocalMediaSaverColors = staticCompositionLocalOf {
    MediaSaverExtendedColors(
        topBarContainer = ZomatoLightBg,
        topBarContent = ZomatoLightText,
        isTopBarDark = false,
        cardContainer = ZomatoLightCard,
        cardBorder = ZomatoLightOutline,
        success = StatusSuccessLight
    )
}

private val AmazonLightScheme = lightColorScheme(
    primary = AmazonOrange,
    onPrimary = AmazonOrangeDarkText,
    primaryContainer = Color(0xFFFFF0D6),
    onPrimaryContainer = AmazonNavy,
    secondary = AmazonNavy,
    onSecondary = PureWhite,
    secondaryContainer = Color(0xFFE7ECF2),
    onSecondaryContainer = AmazonNavy,
    background = PureWhite,
    onBackground = AmazonLightText,
    surface = PureWhite,
    onSurface = AmazonLightText,
    surfaceVariant = AmazonLightCard,
    onSurfaceVariant = AmazonLightMutedText,
    outline = AmazonLightOutline,
    outlineVariant = AmazonLightOutline,
    error = StatusErrorLight,
    onError = PureWhite
)

private val AmazonDarkScheme = darkColorScheme(
    primary = AmazonOrange,
    onPrimary = AmazonOrangeDarkText,
    primaryContainer = Color(0xFF3A2A0B),
    onPrimaryContainer = AmazonOrange,
    secondary = AmazonNavy,
    onSecondary = PureWhite,
    secondaryContainer = AmazonNavy,
    onSecondaryContainer = AmazonDarkText,
    background = AmazonDarkBg,
    onBackground = AmazonDarkText,
    surface = AmazonDarkBg,
    onSurface = AmazonDarkText,
    surfaceVariant = AmazonDarkCard,
    onSurfaceVariant = AmazonDarkMutedText,
    outline = AmazonDarkOutline,
    outlineVariant = AmazonDarkOutline,
    error = StatusErrorDark,
    onError = AmazonDarkBg
)

private val ZomatoLightScheme = lightColorScheme(
    primary = ZomatoRed,
    onPrimary = PureWhite,
    primaryContainer = Color(0xFFFDEBED),
    onPrimaryContainer = ZomatoRed,
    secondary = ZomatoRed,
    onSecondary = PureWhite,
    secondaryContainer = ZomatoLightCard,
    onSecondaryContainer = ZomatoLightText,
    background = ZomatoLightBg,
    onBackground = ZomatoLightText,
    surface = ZomatoLightBg,
    onSurface = ZomatoLightText,
    surfaceVariant = ZomatoLightCard,
    onSurfaceVariant = ZomatoLightMutedText,
    outline = ZomatoLightOutline,
    outlineVariant = ZomatoLightOutline,
    error = StatusErrorLight,
    onError = PureWhite
)

private val ZomatoDarkScheme = darkColorScheme(
    primary = ZomatoRed,
    onPrimary = PureWhite,
    primaryContainer = Color(0xFF3D1A1E),
    onPrimaryContainer = Color(0xFFFFB3B8),
    secondary = ZomatoRed,
    onSecondary = PureWhite,
    secondaryContainer = ZomatoDarkCard,
    onSecondaryContainer = ZomatoDarkText,
    background = ZomatoDarkBg,
    onBackground = ZomatoDarkText,
    surface = ZomatoDarkBg,
    onSurface = ZomatoDarkText,
    surfaceVariant = ZomatoDarkCard,
    onSurfaceVariant = ZomatoDarkMutedText,
    outline = ZomatoDarkOutline,
    outlineVariant = ZomatoDarkOutline,
    error = StatusErrorDark,
    onError = ZomatoDarkBg
)

@Composable
fun MediaSaverTheme(
    themeStyle: AppThemeStyle,
    themeMode: AppThemeMode,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val colorScheme = when (themeStyle) {
        AppThemeStyle.AMAZON -> if (isDark) AmazonDarkScheme else AmazonLightScheme
        AppThemeStyle.ZOMATO -> if (isDark) ZomatoDarkScheme else ZomatoLightScheme
    }

    val extended = when (themeStyle) {
        AppThemeStyle.AMAZON -> MediaSaverExtendedColors(
            topBarContainer = AmazonNavy,
            topBarContent = PureWhite,
            isTopBarDark = true,
            cardContainer = if (isDark) AmazonDarkCard else AmazonLightCard,
            cardBorder = if (isDark) AmazonDarkOutline else AmazonLightOutline,
            success = if (isDark) StatusSuccessDark else StatusSuccessLight
        )
        AppThemeStyle.ZOMATO -> MediaSaverExtendedColors(
            topBarContainer = if (isDark) ZomatoDarkBg else ZomatoLightBg,
            topBarContent = if (isDark) ZomatoDarkText else ZomatoLightText,
            isTopBarDark = isDark,
            cardContainer = if (isDark) ZomatoDarkCard else ZomatoLightCard,
            cardBorder = if (isDark) ZomatoDarkOutline else ZomatoLightOutline,
            success = if (isDark) StatusSuccessDark else StatusSuccessLight
        )
    }

    CompositionLocalProvider(LocalMediaSaverColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MediaSaverTypography,
            content = content
        )
    }
}
