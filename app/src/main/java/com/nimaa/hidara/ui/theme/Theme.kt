package com.nimaa.hidara.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp

/** Radii: 6 for small artwork, 10 for cards and buttons, 14 for the big cover and grouped rows. */
val HidaraShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(22.dp),
)

/** Ease-out for entrances and state changes, and the three durations. */
object Motion {
    val easeOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    /** The sheet curve: quick to start, long soft landing. */
    val sheet = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
    const val SHORT = 120
    const val MEDIUM = 240
    const val LONG = 520
}

/** hidara is dark by default; the light appearance is the same layout on white. */
@Composable
fun HidaraTheme(colors: HidaraColors = HidaraColors(), content: @Composable () -> Unit) {
    val scheme = (if (colors.isLight) lightColorScheme() else darkColorScheme()).copy(
        primary = colors.fg0,
        onPrimary = colors.bg0,
        secondary = colors.accent,
        onSecondary = colors.bg0,
        tertiary = colors.accent2,
        onTertiary = colors.bg0,
        background = colors.bg0,
        onBackground = colors.fg0,
        surface = colors.bg0,
        onSurface = colors.fg0,
        surfaceVariant = colors.bg2,
        onSurfaceVariant = colors.fg1,
        surfaceContainerLowest = colors.bg0,
        surfaceContainerLow = colors.bg1,
        surfaceContainer = colors.bg1,
        surfaceContainerHigh = colors.bg2,
        surfaceContainerHighest = colors.bg3,
        outline = colors.fg2,
        outlineVariant = colors.line,
        error = colors.danger,
        onError = colors.bg0,
    )
    CompositionLocalProvider(LocalHidaraColors provides colors) {
        MaterialTheme(colorScheme = scheme, typography = HidaraType, shapes = HidaraShapes, content = content)
    }
}

/** Shorthand for the palette inside composables. */
val hidara: HidaraColors
    @Composable get() = LocalHidaraColors.current
