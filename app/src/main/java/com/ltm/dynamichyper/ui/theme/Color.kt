package com.ltm.dynamichyper.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Deep Ocean Liquid Glass 2.0 Palette
val DeepBlack = Color(0xFF000000)
val DarkBackground = Color(0xFF030812)
val OceanDeepBg = Color(0xFF050D1A)
val OceanGlowPrimary = Color(0xFF0A84FF)
val OceanGlowCyan = Color(0xFF00D2FF)
val OceanGlowDeep = Color(0xFF004E92)
val OceanMist = Color(0xFF64B5F6)

val GlassSurfaceDark = Color(0x2B0C1C30)
val GlassSurfaceLight = Color(0x42193354)
val GlassFillTop = Color(0x2890D0FF)
val GlassFillBottom = Color(0x14081526)
val GlassHairlineTop = Color(0x58B4E0FF)
val GlassHairlineBottom = Color(0x12FFFFFF)
val GlassBorder = Color(0x3CA4D8FF)
val GlassBorderSubtle = Color(0x1E8CC8FF)

// Semantic & Accent Colors (minimal, refined)
val AppleBlue = Color(0xFF0A84FF)
val AppleTeal = Color(0xFF30D158)
val AppleGreen = Color(0xFF34C759)
val AppleIndigo = Color(0xFF5E5CE6)
val ApplePurple = Color(0xFFBF5AF2)
val ApplePink = Color(0xFFFF375F)
val AppleOrange = Color(0xFFFF9F0A)
val AppleYellow = Color(0xFFFFD60A)
val CoralRed = Color(0xFFFF453A)

// Text Colors
val TextPrimary = Color(0xFFFFFFFF)
val TextSecondary = Color(0xA6EBEBF5)
val TextTertiary = Color(0x5CEBEBF5)

// Liquid Gradients
val LiquidGlassGradient = Brush.linearGradient(
    colors = listOf(
        Color(0x3690D4FF),
        Color(0x120A84FF),
        Color(0x08030812)
    )
)

val LiquidGlowGradient = Brush.horizontalGradient(
    colors = listOf(
        Color(0xFF0A84FF),
        Color(0xFF00C2FF)
    )
)
