package com.ltm.dynamichyper.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// iOS Dark Palette & Ocean Blue Liquid Glass Colors
val DeepBlack = Color(0xFF000000)
val DarkBackground = Color(0xFF050A12)
val OceanGlowPrimary = Color(0xFF0A84FF)
val OceanGlowCyan = Color(0xFF00C2FF)
val OceanGlowDeep = Color(0xFF004E92)

val GlassSurfaceDark = Color(0x280D1B2A)
val GlassSurfaceLight = Color(0x3D1C3352)
val GlassFillTop = Color(0x248CC8FF)
val GlassFillBottom = Color(0x140A1628)
val GlassHairlineTop = Color(0x52A8D8FF)
val GlassHairlineBottom = Color(0x10FFFFFF)
val GlassBorder = Color(0x38A0D2FF)
val GlassBorderSubtle = Color(0x1C88C4FF)

// Apple Accent Colors
val AppleBlue = Color(0xFF0A84FF)
val AppleTeal = Color(0xFF30D158)
val AppleGreen = Color(0xFF34C759)
val AppleIndigo = Color(0xFF5E5CE6)
val ApplePurple = Color(0xFFBF5AF2)
val ApplePink = Color(0xFFFF375F)
val AppleOrange = Color(0xFFFF9F0A)
val AppleYellow = Color(0xFFFFD60A)

// Text Colors
val TextPrimary = Color(0xFFFFFFFF)
val TextSecondary = Color(0x99EBEBF5)
val TextTertiary = Color(0x4DEBEBF5)

// Gradients
val LiquidGlassGradient = Brush.linearGradient(
    colors = listOf(
        Color(0x33FFFFFF),
        Color(0x0DFFFFFF),
        Color(0x05000000)
    )
)

val LiquidGlowGradient = Brush.horizontalGradient(
    colors = listOf(
        Color(0xFF0A84FF),
        Color(0xFF5E5CE6),
        Color(0xFFBF5AF2)
    )
)

