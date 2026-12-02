package com.ltm.dynamichyper.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = OceanGlowPrimary,
    secondary = OceanGlowCyan,
    tertiary = AppleTeal,
    background = DarkBackground,
    surface = GlassSurfaceDark,
    onPrimary = TextPrimary,
    onSecondary = DeepBlack,
    onBackground = TextPrimary,
    onSurface = TextPrimary
)

@Composable
fun DynamicHyperTheme(
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }

    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = Typography,
        content = content
    )
}
