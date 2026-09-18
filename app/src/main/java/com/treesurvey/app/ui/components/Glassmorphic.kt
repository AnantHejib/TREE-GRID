package com.treesurvey.app.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.treesurvey.app.ui.theme.*

/**
 * Premium Glassmorphism UI Component Suite.
 *
 * Provides sleek frosted-glass containers, luminous specular borders,
 * glowing neon accents, and responsive touch feedback.
 */

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(20.dp),
    border: BorderStroke? = null,
    borderColor: Color? = null,
    backgroundColor: Color? = null,
    containerColor: Color = if (ThemeState.isDarkMode) Color(0x28182E26) else Color(0x65FFFFFF),
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val actualBorder = border ?: if (borderColor != null) {
        BorderStroke(1.2.dp, borderColor)
    } else {
        BorderStroke(
            1.dp,
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (ThemeState.isDarkMode) 0.35f else 0.60f),
                    Color.White.copy(alpha = if (ThemeState.isDarkMode) 0.10f else 0.20f)
                )
            )
        )
    }

    val actualContainerColor = backgroundColor ?: containerColor

    val cardModifier = modifier
        .clip(shape)
        .border(actualBorder, shape)
        .background(
            Brush.verticalGradient(
                listOf(
                    actualContainerColor,
                    actualContainerColor.copy(alpha = (actualContainerColor.alpha * 0.75f).coerceIn(0f, 1f))
                )
            )
        )
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(contentPadding)

    Column(modifier = cardModifier, content = content)
}

@Composable
fun GlassHeroCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    shape: Shape = RoundedCornerShape(24.dp),
    accentColor: Color = NeonGreen,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val borderBrush = Brush.linearGradient(
        listOf(
            accentColor.copy(alpha = 0.85f),
            NeonCyan.copy(alpha = 0.60f),
            Color.White.copy(alpha = 0.20f)
        )
    )

    val backgroundBrush = Brush.verticalGradient(
        listOf(
            if (ThemeState.isDarkMode) Color(0x35123A2E) else Color(0x80E8F5EE),
            if (ThemeState.isDarkMode) Color(0x200C221B) else Color(0x60D2EBE0)
        )
    )

    val cardModifier = modifier
        .clip(shape)
        .border(BorderStroke(1.5.dp, borderBrush), shape)
        .background(backgroundBrush)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(20.dp)

    Column(modifier = cardModifier) {
        if (title != null) {
            Text(
                text = title.uppercase(),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = accentColor,
                letterSpacing = 1.sp,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }
        content()
    }
}

@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    accentColor: Color = NeonGreen,
    shape: Shape = RoundedCornerShape(16.dp)
) {
    val borderBrush = if (enabled) {
        Brush.horizontalGradient(
            listOf(
                accentColor.copy(alpha = 0.85f),
                NeonCyan.copy(alpha = 0.70f)
            )
        )
    } else {
        Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.15f), Color.White.copy(alpha = 0.05f)))
    }

    val backgroundBrush = if (enabled) {
        Brush.verticalGradient(
            listOf(
                accentColor.copy(alpha = 0.25f),
                accentColor.copy(alpha = 0.12f)
            )
        )
    } else {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.05f), Color.White.copy(alpha = 0.02f)))
    }

    Box(
        modifier = modifier
            .clip(shape)
            .border(BorderStroke(1.2.dp, borderBrush), shape)
            .background(backgroundBrush)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) accentColor else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
            }
            Text(
                text = text,
                color = if (enabled) Color.White else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                letterSpacing = 0.5.sp
            )
        }
    }
}

@Composable
fun GlassBadge(
    text: String,
    modifier: Modifier = Modifier,
    color: Color? = null,
    indicatorColor: Color = color ?: NeonGreen,
    icon: ImageVector? = null
) {
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.5f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    Row(
        modifier = modifier
            .clip(CircleShape)
            .border(
                BorderStroke(1.dp, indicatorColor.copy(alpha = 0.5f)),
                CircleShape
            )
            .background(
                Brush.horizontalGradient(
                    listOf(
                        indicatorColor.copy(alpha = 0.18f),
                        Color.Black.copy(alpha = 0.30f)
                    )
                )
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(indicatorColor.copy(alpha = alpha))
        )
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = indicatorColor,
                modifier = Modifier.size(13.dp)
            )
        }
        Text(
            text = text,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
fun GlassIconButton(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    tint: Color = Color.White,
    shape: Shape = CircleShape,
    size: Dp = 44.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .border(
                BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                shape
            )
            .background(Color(0x3510221B))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
fun GlassDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(
                Brush.horizontalGradient(
                    listOf(
                        Color.Transparent,
                        Color.White.copy(alpha = 0.20f),
                        Color.Transparent
                    )
                )
            )
    )
}
