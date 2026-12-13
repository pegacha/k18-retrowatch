package io.github.pegacha.retrowatch.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import io.github.pegacha.retrowatch.appearance.Appearance
import io.github.pegacha.retrowatch.appearance.ColorStyle
import io.github.pegacha.retrowatch.appearance.ThemeMode

/** The colours of the gradient on highlight cards, left to right. Text on it is white. */
val LocalHighlightGradient = staticCompositionLocalOf { RetroGradient }

/** Whether panels and bars have a thin edge. */
val LocalOutlines = staticCompositionLocalOf { true }

/** Accent colours offered next to RetroWatch's own blue. */
val AccentColors = listOf(
    Color(0xFF7C4DFF),
    Color(0xFFE0569B),
    Color(0xFFE5484D),
    Color(0xFFF76B15),
    Color(0xFFFFB224),
    Color(0xFF30A46C),
    Color(0xFF12A594),
)

private val RetroGradient = listOf(Color(0xFF5B3FD1), Color(0xFF2563A8), Color(0xFF0E9384))
private val MonochromeGradient = listOf(Color(0xFF3A3A3A), Color(0xFF5C5C5C), Color(0xFF2E2E2E))

/** Material 3 theme following the user's [Appearance] choices. */
@Composable
fun RetroWatchTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val own = if (dark) DarkColors else LightColors
    val accent = appearance.accent?.let(::Color)

    var colors = when (appearance.colorStyle) {
        ColorStyle.RETROWATCH -> if (accent == null) own else own.withAccent(accent, dark)
        // Wallpaper colours exist from Android 12.
        ColorStyle.MATERIAL_YOU -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val context = LocalContext.current
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            own
        }
        ColorStyle.MONOCHROME -> if (dark) MonochromeDarkColors else MonochromeLightColors
    }
    if (dark && appearance.pureBlack) colors = colors.pureBlack()

    val gradient = when {
        appearance.colorStyle == ColorStyle.MONOCHROME -> MonochromeGradient
        appearance.colorStyle == ColorStyle.MATERIAL_YOU ->
            listOf(lerp(colors.primary, Color.Black, 0.5f), lerp(colors.tertiary, Color.Black, 0.5f))
        accent != null -> listOf(0.55f, 0.3f, 0.5f).map { lerp(accent, Color.Black, it) }
        else -> RetroGradient
    }

    // The system bar icons must contrast with the chosen theme, not the phone's.
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    CompositionLocalProvider(LocalHighlightGradient provides gradient, LocalOutlines provides appearance.outlines) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}

private fun ColorScheme.withAccent(accent: Color, dark: Boolean): ColorScheme = if (dark) {
    copy(
        primary = lerp(accent, Color.White, 0.45f),
        onPrimary = lerp(accent, Color.Black, 0.7f),
        primaryContainer = lerp(accent, Color.Black, 0.5f),
        onPrimaryContainer = lerp(accent, Color.White, 0.85f),
    )
} else {
    copy(
        primary = lerp(accent, Color.Black, 0.3f),
        onPrimary = Color.White,
        primaryContainer = lerp(accent, Color.White, 0.8f),
        onPrimaryContainer = lerp(accent, Color.Black, 0.7f),
    )
}

/** True black behind everything, with panels only just above it, for OLED screens. */
private fun ColorScheme.pureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF080808),
    surfaceContainer = Color(0xFF0C0C0C),
    surfaceContainerHigh = Color(0xFF141414),
    surfaceContainerHighest = Color(0xFF1C1C1C),
)

private val MonochromeDarkColors = darkColorScheme(
    primary = Color(0xFFE6E6E6),
    onPrimary = Color(0xFF1B1B1B),
    primaryContainer = Color(0xFF474747),
    onPrimaryContainer = Color(0xFFF2F2F2),
    secondary = Color(0xFFC6C6C6),
    onSecondary = Color(0xFF2A2A2A),
    secondaryContainer = Color(0xFF3D3D3D),
    onSecondaryContainer = Color(0xFFE8E8E8),
    tertiary = Color(0xFFFFFFFF),
    onTertiary = Color(0xFF1B1B1B),
    background = Color(0xFF121212),
    onBackground = Color(0xFFE4E4E4),
    surface = Color(0xFF121212),
    onSurface = Color(0xFFE4E4E4),
    surfaceVariant = Color(0xFF474747),
    onSurfaceVariant = Color(0xFFC6C6C6),
    outline = Color(0xFF919191),
    outlineVariant = Color(0xFF474747),
    surfaceContainerLowest = Color(0xFF0D0D0D),
    surfaceContainerLow = Color(0xFF1A1A1A),
    surfaceContainer = Color(0xFF1F1F1F),
    surfaceContainerHigh = Color(0xFF2A2A2A),
    surfaceContainerHighest = Color(0xFF353535),
)

private val MonochromeLightColors = lightColorScheme(
    primary = Color(0xFF1F1F1F),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDADADA),
    onPrimaryContainer = Color(0xFF141414),
    secondary = Color(0xFF5C5C5C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE2E2E2),
    onSecondaryContainer = Color(0xFF1B1B1B),
    tertiary = Color(0xFF000000),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF1B1B1B),
    surface = Color(0xFFFAFAFA),
    onSurface = Color(0xFF1B1B1B),
    surfaceVariant = Color(0xFFE2E2E2),
    onSurfaceVariant = Color(0xFF474747),
    outline = Color(0xFF777777),
    outlineVariant = Color(0xFFC6C6C6),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F3F3),
    surfaceContainer = Color(0xFFEEEEEE),
    surfaceContainerHigh = Color(0xFFE8E8E8),
    surfaceContainerHighest = Color(0xFFE2E2E2),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA8C8FF),
    onPrimary = Color(0xFF06305F),
    primaryContainer = Color(0xFF26426E),
    onPrimaryContainer = Color(0xFFD6E3FF),
    secondary = Color(0xFFBDC7DC),
    onSecondary = Color(0xFF27313F),
    secondaryContainer = Color(0xFF3E4758),
    onSecondaryContainer = Color(0xFFD9E3F8),
    tertiary = Color(0xFF5DD9C9),
    onTertiary = Color(0xFF00372F),
    tertiaryContainer = Color(0xFF005046),
    onTertiaryContainer = Color(0xFF7CF6E5),
    background = Color(0xFF111318),
    onBackground = Color(0xFFE2E2E9),
    surface = Color(0xFF111318),
    onSurface = Color(0xFFE2E2E9),
    surfaceVariant = Color(0xFF44474E),
    onSurfaceVariant = Color(0xFFC4C6D0),
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF44474E),
    surfaceContainerLowest = Color(0xFF0C0E13),
    surfaceContainerLow = Color(0xFF191C21),
    surfaceContainer = Color(0xFF1D2026),
    surfaceContainerHigh = Color(0xFF282A30),
    surfaceContainerHighest = Color(0xFF33353B),
    surfaceBright = Color(0xFF37393F),
    surfaceDim = Color(0xFF111318),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF2B5EA7),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E3FF),
    onPrimaryContainer = Color(0xFF001B3E),
    secondary = Color(0xFF555F71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD9E3F8),
    onSecondaryContainer = Color(0xFF121C2B),
    tertiary = Color(0xFF006B5F),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF7CF6E5),
    onTertiaryContainer = Color(0xFF00201C),
    background = Color(0xFFF9F9FF),
    onBackground = Color(0xFF191C20),
    surface = Color(0xFFF9F9FF),
    onSurface = Color(0xFF191C20),
    surfaceVariant = Color(0xFFE0E2EC),
    onSurfaceVariant = Color(0xFF44474E),
    outline = Color(0xFF74777F),
    outlineVariant = Color(0xFFC4C6D0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F3FA),
    surfaceContainer = Color(0xFFEDEDF4),
    surfaceContainerHigh = Color(0xFFE7E8EE),
    surfaceContainerHighest = Color(0xFFE2E2E9),
    surfaceBright = Color(0xFFF9F9FF),
    surfaceDim = Color(0xFFD9D9E0),
)
