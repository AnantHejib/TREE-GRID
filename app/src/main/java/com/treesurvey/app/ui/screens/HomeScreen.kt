package com.treesurvey.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.treesurvey.app.network.TelemetryStore
import com.treesurvey.app.ui.components.*
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.HomeViewModel
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onNavigateDbh: () -> Unit,
    onNavigateHeight: () -> Unit,
    onNavigateCrown: () -> Unit,
    onNavigateHistory: () -> Unit,
    onNavigateMap: () -> Unit,
    onNavigateProfile: () -> Unit,
    onNavigateTreeMeasurement: () -> Unit,
    onNavigateTwoPoint: () -> Unit = {},
    onDisconnect: () -> Unit
) {
    val handshake by viewModel.handshake.collectAsState()
    val records by viewModel.records.collectAsState()

    SurveyScaffold(
        title = "TreeGrid",
        subtitle = "FIELD SURVEY",
        selectedTab = SurveyTab.SURVEY,
        onMap = onNavigateMap,
        onRecords = onNavigateHistory,
        actions = {
            IconButton(onClick = onNavigateProfile) {
                Icon(
                    Icons.Default.AccountCircle,
                    "Profile and settings",
                    tint = Color.White
                )
            }
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Executive POC Greeting
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        "TreeSurvey Station",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "EXECUTIVE POC DEMO · AJAY RAO",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = NeonCyan,
                            letterSpacing = 1.sp
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = NeonGreen.copy(alpha = 0.15f),
                            border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.5f))
                        ) {
                            Text(
                                "v${com.treesurvey.app.BuildConfig.VERSION_NAME}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = NeonGreen,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            // ── 1. HARDWARE STATUS CARD (Glassmorphic) ────────────────────────
            if (handshake != null) {
                TreePodLiveBanner(onNavigateTreeMeasurement = onNavigateTwoPoint)
            } else {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(NeonAmber.copy(alpha = 0.20f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.Sensors,
                                    contentDescription = null,
                                    tint = NeonAmber,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Column {
                                Text(
                                    "TreePod Hardware",
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    fontSize = 15.sp
                                )
                                Text(
                                    "USB Cable or Wi-Fi Disconnected",
                                    color = Color.White.copy(alpha = 0.65f),
                                    fontSize = 12.sp
                                )
                            }
                        }
                        GlassButton(
                            text = "Connect",
                            icon = Icons.Default.Usb,
                            onClick = onDisconnect,
                            accentColor = NeonCyan
                        )
                    }
                }
            }

            // ── 2. DELIVERABLE 1: DBH CALCULATION HERO CARD ──────────────────
            GlassHeroCard(
                modifier = Modifier.fillMaxWidth(),
                accentColor = NeonGreen
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassBadge(
                        text = "POC DELIVERABLE 1",
                        indicatorColor = NeonGreen
                    )
                    Text(
                        "AR TRUNK SCANNER",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = NeonGreen
                    )
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    "DBH Calculation",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )

                Spacer(Modifier.height(4.dp))

                Text(
                    "ESP32-CAM captures high-res trunk photo over USB/Wi-Fi, receives live LiDAR telemetry, executes on-device AI bark segmentation, and projects cylindrical perspective DBH with AR caliper animation.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.75f)
                )

                Spacer(Modifier.height(16.dp))

                GlassButton(
                    text = "Launch DBH Mode (AR Scanner)",
                    icon = Icons.Default.CameraAlt,
                    onClick = onNavigateDbh,
                    modifier = Modifier.fillMaxWidth(),
                    accentColor = NeonGreen
                )
            }

            // ── 3. DELIVERABLE 2: HEIGHT & WIDTH CALCULATION HERO CARD ────────
            GlassHeroCard(
                modifier = Modifier.fillMaxWidth(),
                accentColor = NeonCyan
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassBadge(
                        text = "POC DELIVERABLE 2",
                        indicatorColor = NeonCyan
                    )
                    Text(
                        "3D P-TO-P AR VECTOR",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = NeonCyan
                    )
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    "Height & Width Calculation",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )

                Spacer(Modifier.height(4.dp))

                Text(
                    "Trigonometric Point-to-Point decomposition calculating Tree Height (ΔZ vertical delta) and Crown/Spread Width (ΔDh horizontal delta) with holographic AR beacons and dynamic laser vector.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.75f)
                )

                Spacer(Modifier.height(16.dp))

                GlassButton(
                    text = "Launch Height & Width Mode (AR P-to-P)",
                    icon = Icons.Default.Straighten,
                    onClick = onNavigateTwoPoint,
                    modifier = Modifier.fillMaxWidth(),
                    accentColor = NeonCyan
                )
            }

            // Recent Records
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Recent Records",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                TextButton(onClick = onNavigateHistory) {
                    Text("View all", color = NeonCyan, fontWeight = FontWeight.SemiBold)
                }
            }

            if (records.isEmpty()) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Your captured measurements will appear here. Photos and records are stored directly in Pictures/Treepod_Capture.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.65f)
                    )
                }
            } else {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(0.dp)
                ) {
                    records.take(3).forEachIndexed { index, record ->
                        if (index > 0) {
                            GlassDivider(Modifier.padding(horizontal = 16.dp))
                        }
                        SurveyToolRow(
                            record.mode.displayName,
                            SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(record.timestampMs)) +
                                    if (record.accepted) " · Accepted" else " · To review",
                            Icons.Default.Description,
                            onNavigateHistory
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassSummaryNumber(
    label: String,
    value: String,
    accentColor: Color,
    modifier: Modifier
) {
    GlassCard(
        modifier = modifier,
        contentPadding = PaddingValues(14.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = accentColor
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.65f)
        )
    }
}

@Composable
private fun TreePodLiveBanner(onNavigateTreeMeasurement: () -> Unit) {
    val telemetry by TelemetryStore.instance.latest.collectAsState()

    val isLive = telemetry.timestampMs > 0L && (System.currentTimeMillis() - telemetry.timestampMs < 3000L)

    GlassHeroCard(
        modifier = Modifier.fillMaxWidth(),
        accentColor = if (isLive) NeonGreen else NeonCyan
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassBadge(
                text = if (isLive) "LIVE TELEMETRY ACTIVE (USB)" else "TREEPOD LINKED & READY",
                indicatorColor = if (isLive) NeonGreen else NeonCyan
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color.White.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f))
            ) {
                Text(
                    if (telemetry.batteryPercent > 0) "🔋 ${telemetry.batteryPercent}%" else "⚡ USB PWR",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text(
                    "LIVE ORIENTATION (P / R / Y)",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.60f)
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "${if (telemetry.pitchDeg >= 0) "+" else ""}${String.format(Locale.US, "%.1f°", telemetry.pitchDeg)}",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = NeonCyan
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        String.format(Locale.US, "R:%+.1f° · Y:%+.1f°", telemetry.rollDeg, telemetry.yawDeg),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.70f),
                        modifier = Modifier.padding(bottom = 3.dp)
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    "LIDAR DISTANCE",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.60f)
                )
                val distText = when {
                    telemetry.rangeValid -> String.format(Locale.US, "%.2f m", telemetry.rangeM)
                    !telemetry.rangeM.isNaN() && telemetry.rangeM > 0f -> String.format(Locale.US, "%.2f m", telemetry.rangeM)
                    telemetry.timestampMs > 0L -> "Aiming..."
                    else -> "Ready"
                }
                Text(
                    distText,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (telemetry.rangeValid || (!telemetry.rangeM.isNaN() && telemetry.rangeM > 0f)) NeonGreen else Color.White
                )
            }
        }
    }
}
