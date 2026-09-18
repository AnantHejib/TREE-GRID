package com.treesurvey.app.ui.theme

import androidx.compose.ui.graphics.Color

// === Kinetics TreeGrid — Dual Theme Palette (Dark & Light) ===

// Static Base Brand Colors
val ForestTealDark      = Color(0xFF00322A)
val ForestTealDim       = Color(0xFF00A886)
val SensorAmberLight    = Color(0xFFFFD47A)
val SensorAmberDark     = Color(0xFF3D2B00)
val SensorGreen: Color get() = if (ThemeState.isDarkMode) Color(0xFF39E079) else Color(0xFF23643B)
val SensorRed: Color get() = if (ThemeState.isDarkMode) Color(0xFFFF4E6A) else Color(0xFFB3261E)
val SensorBlue          = Color(0xFF4D9EFF)
val AccentBlue          = SensorBlue
val White               = Color(0xFFFFFFFF)
val Black               = Color(0xFF000000)
val GradientStart       = Color(0xFF00C9A7)
val GradientEnd         = Color(0xFF4D9EFF)

// Dynamic Colors (switch based on ThemeState.isDarkMode)
val ForestTeal: Color
    get() = if (ThemeState.isDarkMode) Color(0xFF00C9A7) else Color(0xFF245B45)

val SensorAmber: Color
    get() = if (ThemeState.isDarkMode) Color(0xFFFFB830) else Color(0xFFD97706)

val AccentAmber: Color
    get() = SensorAmber

val BgDeep: Color
    get() = if (ThemeState.isDarkMode) Color(0xFF090E0D) else Color(0xFFF5F6F7)

val BgSurface: Color
    get() = if (ThemeState.isDarkMode) Color(0xFF101918) else Color(0xFFFFFFFF)

val BgElevated: Color
    get() = if (ThemeState.isDarkMode) Color(0xFF182421) else Color(0xFFE5EEEB)

val BgOverlay: Color
    get() = if (ThemeState.isDarkMode) Color(0xFF1E2E2B) else Color(0xFFD8E5E1)

val OutlineSoft: Color
    get() = if (ThemeState.isDarkMode) Color(0xFF243430) else Color(0xFFD0DFDC)

val OutlineBright: Color
    get() = if (ThemeState.isDarkMode) Color(0xFF2E4E49) else Color(0xFFB4CCC6)

val TextPrimary: Color
    get() = if (ThemeState.isDarkMode) Color(0xFFF0FBF8) else Color(0xFF202B26)

val TextSecondary: Color
    get() = if (ThemeState.isDarkMode) Color(0xFF7BA89F) else Color(0xFF65716A)

val TextDisabled: Color
    get() = if (ThemeState.isDarkMode) Color(0xFF3D5550) else Color(0xFF94ABA6)

val TextTertiary: Color
    get() = TextDisabled

// === Glassmorphism Tokens ===
val GlassBackground: Color
    get() = if (ThemeState.isDarkMode) Color(0x1F223830) else Color(0x60FFFFFF)

val GlassBackgroundElevated: Color
    get() = if (ThemeState.isDarkMode) Color(0x332E4A40) else Color(0x85FFFFFF)

val GlassBorder: Color
    get() = if (ThemeState.isDarkMode) Color(0x38FFFFFF) else Color(0x3500322A)

val GlassBorderGlow: Color
    get() = if (ThemeState.isDarkMode) Color(0x6600FF88) else Color(0x5523643B)

val NeonGreen = Color(0xFF00FF88)
val NeonCyan  = Color(0xFF00E5FF)
val NeonAmber = Color(0xFFFFB830)
