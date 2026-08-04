package com.cypher.nexflock.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val NexflockColorScheme = darkColorScheme(
    primary = Amber,
    onPrimary = BgSlate,
    primaryContainer = AmberDim,
    onPrimaryContainer = BgSlate,
    secondary = Cyan,
    onSecondary = BgSlate,
    tertiary = CandidatePurple,
    onTertiary = BgSlate,
    background = BgSlate,
    onBackground = TextPrimary,
    surface = SurfaceSlate,
    onSurface = TextPrimary,
    surfaceVariant = ElevatedSlate,
    onSurfaceVariant = TextSecondary,
    outline = Divider,
    error = ErrorRed,
    onError = BgSlate,
)

/** Dark-technical Nexflock theme. Single scheme (no dynamic color) for brand
 *  consistency across devices. */
@Composable
fun NexflockTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NexflockColorScheme,
        typography = AppTypography,
        content = content,
    )
}
