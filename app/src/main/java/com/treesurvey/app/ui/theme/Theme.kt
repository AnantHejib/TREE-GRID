package com.treesurvey.app.ui.theme

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary              = Color(0xFF00C9A7),
    onPrimary            = Color(0xFF090E0D),
    primaryContainer     = ForestTealDark,
    onPrimaryContainer   = Color(0xFF00C9A7),

    secondary            = Color(0xFFFFB830),
    onSecondary          = Color(0xFF090E0D),
    secondaryContainer   = SensorAmberDark,
    onSecondaryContainer = SensorAmberLight,

    tertiary             = SensorBlue,
    onTertiary           = Color(0xFF090E0D),

    background           = Color(0xFF090E0D),
    onBackground         = Color(0xFFF0FBF8),

    surface              = Color(0xFF101918),
    onSurface            = Color(0xFFF0FBF8),
    surfaceVariant       = Color(0xFF182421),
    onSurfaceVariant     = Color(0xFF7BA89F),

    outline              = Color(0xFF243430),
    outlineVariant       = Color(0xFF2E4E49),

    error                = SensorRed,
    onError              = White,
    errorContainer       = Color(0xFF3D0B15),
    onErrorContainer     = SensorRed
)

private val LightColorScheme = lightColorScheme(
    primary              = Color(0xFF00897B),
    onPrimary            = White,
    primaryContainer     = Color(0xFFC7ECE5),
    onPrimaryContainer   = Color(0xFF004D40),

    secondary            = Color(0xFFD97706),
    onSecondary          = White,
    secondaryContainer   = Color(0xFFFDE68A),
    onSecondaryContainer = Color(0xFF78350F),

    tertiary             = Color(0xFF2563EB),
    onTertiary           = White,

    background           = Color(0xFFF1F6F5),
    onBackground         = Color(0xFF0C1F1B),

    surface              = Color(0xFFFFFFFF),
    onSurface            = Color(0xFF0C1F1B),
    surfaceVariant       = Color(0xFFE5EEEB),
    onSurfaceVariant     = Color(0xFF4A6B64),

    outline              = Color(0xFFD0DFDC),
    outlineVariant       = Color(0xFFB4CCC6),

    error                = SensorRed,
    onError              = White,
    errorContainer       = Color(0xFFFFD8DC),
    onErrorContainer     = Color(0xFF900020)
)

@Composable
fun TreeSurveyTheme(
    darkTheme: Boolean = ThemeState.isDarkMode,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography  = TreeSurveyTypography,
        shapes      = SiviShapes,
        content     = content
    )
}
