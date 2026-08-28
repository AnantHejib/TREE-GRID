package com.treesurvey.app.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.treesurvey.app.R
import com.treesurvey.app.network.model.TelemetryFrame
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.HomeViewModel

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onNavigateDbh: () -> Unit,
    onNavigateHeight: () -> Unit,
    onNavigateCrown: () -> Unit,
    onNavigateHistory: () -> Unit,
    onNavigateArTrack: () -> Unit,
    onNavigateCalibration: () -> Unit,
    onDisconnect: () -> Unit
) {
    val handshake by viewModel.handshake.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val scrollState = rememberScrollState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDeep)
    ) {
        // Ambient glow
        Box(
            modifier = Modifier
                .size(300.dp)
                .align(Alignment.TopCenter)
                .offset(y = (-80).dp)
                .blur(100.dp)
                .background(
                    Brush.radialGradient(listOf(ForestTeal.copy(alpha = 0.14f), Color.Transparent)),
                    CircleShape
                )
        )

        Column(modifier = Modifier.fillMaxSize()) {

            // ── Top status bar ───────────────────────────────────────
            SiviTopBar(
                serial    = handshake?.deviceSerial ?: "–",
                telemetry = telemetry,
                onDisconnect = onDisconnect
            )

            // ── Main Scrollable Dashboard ─────────────────────────────
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text  = "Kinetics TreeGrid",
                            style = MaterialTheme.typography.headlineMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text  = "Spatial Forestry & Measurement Grid",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }

                    // Action Icons Row (Theme Switcher + Calibration)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Light / Dark Theme Switcher
                        IconButton(
                            onClick = { ThemeState.toggleTheme() },
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(BgSurface)
                                .border(1.dp, OutlineSoft, CircleShape)
                        ) {
                            Icon(
                                imageVector = if (ThemeState.isDarkMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                                contentDescription = "Toggle Light/Dark Theme",
                                tint = if (ThemeState.isDarkMode) SensorAmber else ForestTeal,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        // Calibration Quick Button
                        IconButton(
                            onClick = onNavigateCalibration,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(BgSurface)
                                .border(1.dp, OutlineSoft, CircleShape)
                        ) {
                            Icon(
                                Icons.Default.Tune,
                                contentDescription = "System Calibration",
                                tint = ForestTeal,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // ── ⭐ FEATURED V2: AR / VR 3D TREE TRACKER HERO CARD ───
                ArTreeHeroCard(onClick = onNavigateArTrack)

                Text(
                    text = "HARDWARE SENSOR POD MODES",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    letterSpacing = 1.1.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                )

                // ── Sensor Modes Cards ───────────────────────────────────
                MeasurementModeCard(
                    title       = "DBH Camera Shot",
                    subtitle    = "Diameter at Breast Height",
                    description = "Calibrated Pod Camera · AI Segmenter · Sub-pixel Edge Refinement",
                    icon        = Icons.Default.Circle,
                    gradient    = listOf(ForestTeal, Color(0xFF00A886)),
                    onClick     = onNavigateDbh
                )
                MeasurementModeCard(
                    title       = "Tree Height",
                    subtitle    = "Trigonometric Hypsometer",
                    description = "Laser Slant Range + Dual Pitch Angles (Base & Crown Tip)",
                    icon        = Icons.Default.Height,
                    gradient    = listOf(SensorBlue, Color(0xFF7B61FF)),
                    onClick     = onNavigateHeight
                )
                MeasurementModeCard(
                    title       = "Crown Width",
                    subtitle    = "Angular Sweep Span",
                    description = "Distance Lock + 6-Axis Gyro Horizontal Angular Sweep",
                    icon        = Icons.Default.OpenWith,
                    gradient    = listOf(SensorAmber, Color(0xFFFF8A00)),
                    onClick     = onNavigateCrown
                )

                Spacer(Modifier.height(4.dp))

                // ── System Machine Calibration Card ───────────────────────
                CalibrationBannerCard(onClick = onNavigateCalibration)

                // ── History button ───────────────────────────────────────
                OutlinedButton(
                    onClick  = onNavigateHistory,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape    = MaterialTheme.shapes.large,
                    border   = androidx.compose.foundation.BorderStroke(1.5.dp, OutlineBright),
                    colors   = ButtonDefaults.outlinedButtonColors(contentColor = ForestTeal)
                ) {
                    Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Measurement History & Logs", style = MaterialTheme.typography.labelLarge)
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun ArTreeHeroCard(onClick: () -> Unit) {
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.97f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessHigh),
        label = "hero_scale"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .scale(scale)
            .clip(MaterialTheme.shapes.extraLarge)
            .background(
                Brush.horizontalGradient(
                    if (ThemeState.isDarkMode)
                        listOf(Color(0xFF0D2822), Color(0xFF10332B), Color(0xFF091E1A))
                    else
                        listOf(Color(0xFFE0F2EE), Color(0xFFD3EBE5), Color(0xFFE8F6F2))
                )
            )
            .border(
                1.5.dp,
                Brush.horizontalGradient(listOf(ForestTeal, AccentBlue, ForestTeal.copy(alpha = 0.3f))),
                MaterialTheme.shapes.extraLarge
            )
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(20.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // V2 Badge
                Box(
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.small)
                        .background(ForestTeal.copy(alpha = 0.20f))
                        .border(1.dp, ForestTeal, MaterialTheme.shapes.small)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        "⭐ V2 SPATIAL AR / VR",
                        style = MaterialTheme.typography.labelSmall,
                        color = ForestTeal,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    )
                }

                Icon(
                    Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = ForestTeal,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(Modifier.height(12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(Brush.radialGradient(listOf(ForestTeal, Color(0xFF00755E))))
                        .padding(12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.ViewInAr,
                        contentDescription = null,
                        tint = if (ThemeState.isDarkMode) BgDeep else White,
                        modifier = Modifier.size(28.dp)
                    )
                }

                Spacer(Modifier.width(14.dp))

                Column {
                    Text(
                        text = "AR Trunk & Branch Tracker",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "3D Cylinder Mesh · Live Branch Angle · Wood Volume",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun CalibrationBannerCard(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(BgSurface)
            .border(1.dp, OutlineSoft, MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(SensorAmber.copy(alpha = 0.15f))
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, tint = SensorAmber, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Machine Calibration Suite", style = MaterialTheme.typography.labelLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
                    Text("Camera optics, laser reticle & IMU zeroing", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            }
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = TextSecondary)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SiviTopBar(
    serial: String,
    telemetry: TelemetryFrame?,
    onDisconnect: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgSurface)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Kinetics Logo in header
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .border(1.dp, ForestTeal, CircleShape)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.logo_kinetics_treegrid),
                    contentDescription = "Logo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text  = "Pod: $serial",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextPrimary
                )
                Text(
                    text  = "${String.format("%.1f", telemetry?.rangeM ?: 0f)} m  ·  ${telemetry?.batteryPercent ?: 0}%  ·  Connected",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
            IconButton(onClick = onDisconnect) {
                Icon(
                    Icons.Default.WifiOff,
                    contentDescription = "Disconnect",
                    tint = SensorRed.copy(alpha = 0.8f)
                )
            }
        }
    }
}

@Composable
private fun MeasurementModeCard(
    title: String,
    subtitle: String,
    description: String,
    icon: ImageVector,
    gradient: List<Color>,
    onClick: () -> Unit
) {
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.97f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessHigh),
        label = "scale"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .scale(scale)
            .clip(MaterialTheme.shapes.large)
            .background(BgSurface)
            .border(1.dp, OutlineSoft, MaterialTheme.shapes.large)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(Brush.linearGradient(gradient)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = White, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                Text(text = subtitle, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Text(text = description, style = MaterialTheme.typography.bodySmall, color = TextTertiary, fontSize = 11.sp)
            }
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = TextSecondary.copy(alpha = 0.5f))
        }
    }
}
