package com.treesurvey.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.treesurvey.app.ui.components.GlassCard
import com.treesurvey.app.ui.theme.*

enum class SurveyTab { SURVEY, MAP, RECORDS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SurveyScaffold(
    title: String,
    subtitle: String,
    selectedTab: SurveyTab? = null,
    onBack: (() -> Unit)? = null,
    onSurvey: () -> Unit = {},
    onMap: () -> Unit = {},
    onRecords: () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit
) {
    val bgBrush = Brush.verticalGradient(
        listOf(
            if (ThemeState.isDarkMode) Color(0xFF07120E) else Color(0xFFF3F7F5),
            if (ThemeState.isDarkMode) Color(0xFF0C1D17) else Color(0xFFE5EEEB)
        )
    )

    Box(modifier = Modifier.fillMaxSize().background(bgBrush)) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (ThemeState.isDarkMode) Color(0x350A1813) else Color(0x75FFFFFF)
                        )
                        .border(
                            BorderStroke(
                                1.dp,
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.White.copy(alpha = 0.15f))
                                )
                            )
                        )
                ) {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    title,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                                Text(
                                    subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (ThemeState.isDarkMode) NeonCyan.copy(alpha = 0.85f) else ForestTeal
                                )
                            }
                        },
                        navigationIcon = {
                            if (onBack != null) {
                                IconButton(onClick = onBack) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        "Back",
                                        tint = Color.White
                                    )
                                }
                            }
                        },
                        actions = actions,
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent
                        )
                    )
                }
            },
            bottomBar = {
                if (selectedTab != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (ThemeState.isDarkMode) Color(0x400A1813) else Color(0x80FFFFFF)
                            )
                            .border(
                                BorderStroke(
                                    1.dp,
                                    Brush.verticalGradient(
                                        listOf(Color.White.copy(alpha = 0.20f), Color.Transparent)
                                    )
                                )
                            )
                    ) {
                        NavigationBar(
                            containerColor = Color.Transparent,
                            tonalElevation = 0.dp
                        ) {
                            listOf(
                                Triple(SurveyTab.SURVEY, Icons.Default.Park, "Field Station"),
                                Triple(SurveyTab.RECORDS, Icons.Default.FolderOpen, "Records & Evidence")
                            ).forEach { (tab, icon, label) ->
                                NavigationBarItem(
                                    selected = selectedTab == tab,
                                    onClick = {
                                        if (selectedTab != tab) when (tab) {
                                            SurveyTab.SURVEY -> onSurvey()
                                            SurveyTab.MAP -> onSurvey()
                                            SurveyTab.RECORDS -> onRecords()
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            icon,
                                            contentDescription = null,
                                            tint = if (selectedTab == tab) NeonGreen else Color.White.copy(alpha = 0.6f)
                                        )
                                    },
                                    label = {
                                        Text(
                                            label,
                                            color = if (selectedTab == tab) NeonGreen else Color.White.copy(alpha = 0.6f),
                                            fontWeight = if (selectedTab == tab) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        indicatorColor = NeonGreen.copy(alpha = 0.18f)
                                    )
                                )
                            }
                        }
                    }
                }
            },
            content = content
        )
    }
}

@Composable
fun SurveyStatus(text: String, positive: Boolean = true) {
    val accent = if (positive) NeonGreen else NeonAmber
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .border(BorderStroke(1.dp, accent.copy(alpha = 0.45f)), CircleShape)
            .background(accent.copy(alpha = 0.15f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            if (positive) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = null,
            modifier = Modifier.size(13.dp),
            tint = accent
        )
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color.White
        )
    }
}

@Composable
fun SurveyToolRow(
    title: String,
    detail: String,
    icon: ImageVector,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .border(
                    BorderStroke(1.dp, if (enabled) NeonGreen.copy(alpha = 0.40f) else Color.White.copy(alpha = 0.10f)),
                    RoundedCornerShape(12.dp)
                )
                .background(if (enabled) NeonGreen.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.05f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = if (enabled) NeonGreen else Color.White.copy(alpha = 0.35f)
            )
        }

        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (enabled) Color.White else Color.White.copy(alpha = 0.35f)
            )
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.65f)
            )
        }

        Icon(
            Icons.Default.ChevronRight,
            contentDescription = null,
            tint = if (enabled) Color.White.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.2f)
        )
    }
}
