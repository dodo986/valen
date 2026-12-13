/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

@Composable
private fun materialScheme(): ColorScheme {
    val scheme = ValenColors.scheme
    return remember(scheme) {
        darkColorScheme(
            primary = scheme.primary,
            onPrimary = scheme.onPrimary,
            primaryContainer = scheme.container,
            onPrimaryContainer = scheme.onContainer,
            secondary = ValenColors.Text2,
            onSecondary = scheme.background,
            secondaryContainer = scheme.surface2,
            onSecondaryContainer = ValenColors.Text,
            tertiary = scheme.primary,
            onTertiary = scheme.background,
            background = scheme.background,
            onBackground = ValenColors.Text,
            surface = scheme.surface,
            onSurface = ValenColors.Text,
            surfaceVariant = scheme.surface2,
            onSurfaceVariant = ValenColors.Text2,
            surfaceTint = Color.Transparent,
            outline = ValenColors.Hairline,
            outlineVariant = ValenColors.Hairline,
            error = ValenColors.Danger,
            onError = ValenColors.Text,
            scrim = Color.Black,
        )
    }
}

/**
 * The app's only theme. Dark, neutral, one accent supplied by the current artwork at the screen
 * that needs it — the theme itself never guesses a colour.
 */
@Composable
fun ValenTheme(
    reducedMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val typography = valenTypography()
    MaterialTheme(colorScheme = materialScheme(), typography = typography) {
        CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
            content()
        }
    }
}
