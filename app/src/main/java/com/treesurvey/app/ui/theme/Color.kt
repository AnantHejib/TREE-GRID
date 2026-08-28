package com.treesurvey.app.ui.theme

import androidx.compose.ui.graphics.Color

// === Kinetics TreeGrid — Dual Theme Palette (Dark & Light) ===

// Static Base Brand Colors
val ForestTealDark      = Color(0xFF00322A)
val ForestTealDim       = Color(0xFF00A886)
val SensorAmberLight    = Color(0xFFFFD47A)
val SensorAmberDark     = Color(0xFF3D2B00)
val SensorGreen         = Color(0xFF39E079)
val SensorRed           = Color(0xFFFF4E6A)
val SensorBlue          = Color(0xFF4D9EFF)
val AccentBlue          = SensorBlue
val White               = Color(0xFFFFFFFF)
val Black               = Color(0xFF000000)
val GradientStart       = Color(0xFF00C9A7)
val GradientEnd         = Color(0xFF4D9EFF)

// Dynamic Colors (switch based on ThemeState.isDarkMode)
val ForestTeal: Color
    get() = if (ThemeState.isDarkMode) Color(0xFF00C9A7) else Color(0xFF00897B)

val SensorAmber: Color
    get() = if (ThemeState.isDarkMode) Color(0xFFFFB830) else Color(0xFFD97706)

val AccentAmber: Color
    get() = SensorAmber

val BgDeep: Color
    get() = if (ThemeState.isDarkMode) Color(0xFF090E0D) else Color(0xFFF1F6F5)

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
    get() = if (ThemeState.isDarkMode) Color(0xFFF0FBF8) else Color(0xFF0C1F1B)

val TextSecondary: Color
    get() = if (ThemeState.isDarkMode) Color(0xFF7BA89F) else Color(0xFF4A6B64)

val TextDisabled: Color
    get() = if (ThemeState.isDarkMode) Color(0xFF3D5550) else Color(0xFF94ABA6)

val TextTertiary: Color
    get() = TextDisabled
