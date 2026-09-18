package com.treesurvey.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.domain.model.MeasurementMode
import com.treesurvey.app.network.ConnectionManager
import com.treesurvey.app.network.TelemetryStore
import com.treesurvey.app.network.model.TelemetryFrame
import com.treesurvey.app.ui.theme.*
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

@Composable
fun TreeMeasurementScreen(
    records: List<MeasurementEntity>,
    treeId: String,
    onHeight: () -> Unit,
    onCrown: () -> Unit,
    onDbh: () -> Unit = {},
    onTwoPoint: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val connectionManager = remember { ConnectionManager.getInstance(context) }
    val handshake by connectionManager.handshake.collectAsState()

    val treeRecords = remember(records, treeId) {
        records.filter { it.sessionId == treeId && it.accepted }
    }
    val dbh = treeRecords.firstOrNull { it.mode == MeasurementMode.DBH }
    val height = treeRecords.firstOrNull { it.mode == MeasurementMode.HEIGHT }
    val crown = treeRecords.firstOrNull { it.mode == MeasurementMode.CROWN }
    val twoPoint = treeRecords.firstOrNull { it.mode == MeasurementMode.TWO_POINT }

    SurveyScaffold(
        title = "Tree Measurement",
        subtitle = "Tree ID ${treeId.take(8).uppercase()}",
        onBack = onBack
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ── 1. TreePod Connection & Live Link Badge ──────────────────────
            TreePodLinkBadge(handshake = handshake)

            // ── 2. Real-Time 0-Latency Angle & Inclinometer HUD ─────────────
            // Isolating telemetry state observation to this card prevents recomposing the whole screen
            InclinometerHudCard()

            // ── 3. Quick 2-Point Pythagorean Distance Tool Card ─────────────
            QuickTwoPointHudCard(
                connectionManager = connectionManager,
                treeId = treeId,
                onOpenWizard = onTwoPoint
            )

            // ── 4. TreePod Camera View (On-Demand to avoid Wi-Fi congestion) ─
            TreePodCameraFeedCard()

            // ── 5. Survey Tool Actions (Direct Access) ──────────────────────
            Text(
                "Tree Survey Measurements",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column {
                    SurveyToolRow(
                        title = "Tree Height (Inclinometer)",
                        detail = height?.let { "Measured: %.2f m".format(Locale.US, it.derivedValueCm / 100f) }
                            ?: "Capture base angle and top angle with live tilt inclinometer",
                        icon = Icons.Default.Height,
                        onClick = onHeight,
                        enabled = true
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SurveyToolRow(
                        title = "Crown Width (Spread)",
                        detail = crown?.let { "Measured: %.2f m".format(Locale.US, it.derivedValueCm / 100f) }
                            ?: "Measure left and right canopy spread sweep",
                        icon = Icons.Default.OpenWith,
                        onClick = onCrown,
                        enabled = true
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SurveyToolRow(
                        title = "Trunk DBH & Geotag",
                        detail = dbh?.let { "Measured: %.1f cm (Geotag linked)".format(Locale.US, it.derivedValueCm) }
                            ?: "Detect trunk boundary and establish tree geotag",
                        icon = Icons.Default.CameraAlt,
                        onClick = onDbh,
                        enabled = true
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SurveyToolRow(
                        title = "2-Point Distance (Pythagoras)",
                        detail = twoPoint?.let { "Measured: %.2f m (3D Distance)".format(Locale.US, it.derivedValueCm / 100f) }
                            ?: "Measure 3D distance between two points using pitch, roll & LiDAR",
                        icon = Icons.Default.Straighten,
                        onClick = onTwoPoint,
                        enabled = true
                    )
                }
            }

            // ── 6. Tree Summary Card ─────────────────────────────────────────
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (dbh != null) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        if (dbh != null) Icons.Default.CheckCircle else Icons.Default.Info,
                        contentDescription = null,
                        tint = if (dbh != null) SensorGreen else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column {
                        Text(
                            if (dbh != null) "Tree Record Active & Geotagged"
                            else "Tree Record Initialized",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            if (dbh != null) "DBH %.1f cm · %s".format(Locale.US, dbh.derivedValueCm, locationLabel(dbh))
                            else "Height and crown measurements will be linked to Tree ID ${treeId.take(8).uppercase()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/**
 * Prominent banner showing that TreePod is linked.
 */
@Composable
private fun TreePodLinkBadge(
    handshake: com.treesurvey.app.network.model.PodHandshake?
) {
    val isLinked = handshake != null
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isLinked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
            else MaterialTheme.colorScheme.surfaceVariant
        ),
        border = if (isLinked) androidx.compose.foundation.BorderStroke(1.5.dp, SensorGreen) else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(if (isLinked) SensorGreen else SensorAmber)
                )
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (isLinked) "TREEPOD LINKED" else "OFFLINE / DEMO",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isLinked) SensorGreen else SensorAmber
                        )
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                        ) {
                            Text(
                                "0-LATENCY DIRECT",
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Text(
                        if (isLinked) "${handshake?.deviceSerial ?: "Treepod_V3"} · SoftAP: ${handshake?.ssid ?: "Treepod_V3"}"
                        else "Connect TreePod for hardware LiDAR and Inclinometer",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * High-precision CUT-TO-CUT Real-Time Inclinometer & Angle HUD Card.
 * Directly binds to telemetry StateFlow with ZERO animation lag.
 */
@Composable
private fun InclinometerHudCard() {
    val telemetry by TelemetryStore.instance.latest.collectAsState()
    val pitchDeg = telemetry.pitchDeg
    val rollDeg = telemetry.rollDeg

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Explore, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Text("LIVE INCLINOMETER & ANGLE", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                }
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = if (abs(rollDeg) < 2.0f) SensorGreen.copy(alpha = 0.15f) else SensorAmber.copy(alpha = 0.15f)
                ) {
                    Text(
                        if (abs(rollDeg) < 2.0f) "● LEVEL" else "TILTED ${String.format(Locale.US, "%.1f°", rollDeg)}",
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (abs(rollDeg) < 2.0f) SensorGreen else SensorAmber
                    )
                }
            }

            // Inclinometer Canvas Display (CUT-TO-CUT: direct pitch & roll without interpolation)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(130.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0F172A))
                    .border(1.dp, Color(0xFF334155), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                InclinometerGaugeDirect(pitchDeg = pitchDeg, rollDeg = rollDeg)

                // Foreground Digital Readout Overlay (Immediate 0ms update)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Pitch and Yaw Readout
                    Column {
                        Text("3-AXIS ORIENTATION", fontSize = 9.sp, color = Color(0xFF94A3B8), letterSpacing = 1.sp)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                "${if (pitchDeg >= 0) "+" else ""}${String.format(Locale.US, "%.1f°", pitchDeg)}",
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = if (abs(pitchDeg) < 0.5f) SensorGreen else Color(0xFF38BDF8)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "R:${String.format(Locale.US, "%+.1f°", rollDeg)}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFF94A3B8),
                                modifier = Modifier.padding(bottom = 3.dp)
                            )
                        }
                        Text(
                            "Yaw: ${String.format(Locale.US, "%+.1f°", telemetry.yawDeg)}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFFFBBF24)
                        )
                    }

                    // LiDAR Range Readout
                    Column(horizontalAlignment = Alignment.End) {
                        Text("LIDAR DISTANCE", fontSize = 9.sp, color = Color(0xFF94A3B8), letterSpacing = 1.sp)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                if (telemetry.rangeValid) String.format(Locale.US, "%.3f", telemetry.rangeM)
                                else if (!telemetry.rangeM.isNaN() && telemetry.rangeM > 0f) String.format(Locale.US, "%.3f", telemetry.rangeM)
                                else "—",
                                fontSize = 30.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = if (telemetry.rangeValid) SensorGreen else Color(0xFFF1F5F9)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("m", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFF94A3B8), modifier = Modifier.padding(bottom = 4.dp))
                        }
                    }
                }
            }

            // Quick Telemetry Status Badges
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                QuickTelemetryPill("ROLL", "${String.format(Locale.US, "%.1f", rollDeg)}°", abs(rollDeg) < 3.0f)
                QuickTelemetryPill("YAW", "${String.format(Locale.US, "%+.1f", telemetry.yawDeg)}°", true)
                QuickTelemetryPill("BATTERY", "${telemetry.batteryPercent}%", telemetry.batteryPercent > 20)
                QuickTelemetryPill("LOCK", if (telemetry.rangeValid) "LOCKED" else "AIMING", telemetry.rangeValid)
            }
        }
    }
}

/**
 * Direct Inclinometer Canvas: instant 1:1 hardware draw with zero damping delay.
 */
@Composable
private fun InclinometerGaugeDirect(pitchDeg: Float, rollDeg: Float) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f

        // Pitch scale: 1 degree = 2.2 pixels vertical offset
        val pitchOffset = (pitchDeg * 2.2f).coerceIn(-cy + 15f, cy - 15f)

        // Rotate canvas according to roll
        rotate(degrees = -rollDeg, pivot = Offset(cx, cy)) {
            // Moving Artificial Horizon Line
            val horizonY = cy - pitchOffset
            drawLine(
                color = Color(0xFF38BDF8).copy(alpha = 0.7f),
                start = Offset(cx - 100f, horizonY),
                end = Offset(cx + 100f, horizonY),
                strokeWidth = 3f,
                cap = StrokeCap.Round
            )

            // Pitch Angle Ticks: -45°, -30°, -15°, 15°, 30°, 45°
            listOf(-45f, -30f, -15f, 15f, 30f, 45f).forEach { angle ->
                val tickY = cy - (angle * 2.2f)
                if (tickY in 10f..(h - 10f)) {
                    val tickW = if (abs(angle) % 30f == 0f) 30f else 18f
                    drawLine(
                        color = Color.White.copy(alpha = 0.35f),
                        start = Offset(cx - tickW, tickY),
                        end = Offset(cx + tickW, tickY),
                        strokeWidth = 1.5f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
                    )
                }
            }
        }

        // Fixed Reticle (Crosshair & Level Guide)
        val reticleColor = if (abs(pitchDeg) < 0.8f && abs(rollDeg) < 1.5f) SensorGreen else Color.White.copy(alpha = 0.5f)
        drawCircle(
            color = reticleColor,
            radius = 6f,
            center = Offset(cx, cy),
            style = Stroke(2f)
        )
        drawLine(color = reticleColor, start = Offset(cx - 24f, cy), end = Offset(cx - 8f, cy), strokeWidth = 2f)
        drawLine(color = reticleColor, start = Offset(cx + 8f, cy), end = Offset(cx + 24f, cy), strokeWidth = 2f)
    }
}

@Composable
private fun QuickTelemetryPill(label: String, value: String, isOk: Boolean) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(label, fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                value,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (isOk) SensorGreen else SensorAmber
            )
        }
    }
}

/**
 * On-demand TreePod Camera Snapshot Card (avoids polling Wi-Fi to keep telemetry 0-latency).
 */
@Composable
private fun TreePodCameraFeedCard() {
    var imageTimestamp by remember { mutableLongStateOf(0L) }
    var snapBytes by remember { mutableStateOf<ByteArray?>(null) }
    var isSnapping by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.PhotoCamera, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Text("TREEPOD CAMERA SNAPSHOT", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                }

                Button(
                    onClick = {
                        scope.launch {
                            isSnapping = true
                            try {
                                val bytes = ConnectionManager.getInstance(context).triggerAndDownloadJpeg(java.util.UUID.randomUUID().toString())
                                if (bytes.isNotEmpty()) {
                                    snapBytes = bytes
                                    imageTimestamp = System.currentTimeMillis()
                                }
                            } catch (e: Exception) {
                                e.printStackTrace()
                            } finally {
                                isSnapping = false
                            }
                        }
                    },
                    enabled = !isSnapping,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    if (isSnapping) {
                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(4.dp))
                        Text("Snapping…", fontSize = 11.sp)
                    } else {
                        Icon(Icons.Default.Camera, null, Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Snap Photo", fontSize = 11.sp)
                    }
                }
            }

            // Image Display Box
            if (snapBytes != null || imageTimestamp > 0L) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF1E293B)),
                    contentAlignment = Alignment.Center
                ) {
                    val imageUrl = "http://192.168.4.1:8081/capture.jpg?ts=$imageTimestamp"

                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(snapBytes ?: imageUrl)
                            .memoryCachePolicy(CachePolicy.DISABLED)
                            .diskCachePolicy(CachePolicy.DISABLED)
                            .crossfade(false)
                            .build(),
                        contentDescription = "TreePod Live Camera Snapshot",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )

                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp),
                        shape = RoundedCornerShape(4.dp),
                        color = Color.Black.copy(alpha = 0.65f)
                    ) {
                        Text(
                            "Snapshot Captured",
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            fontSize = 9.sp,
                            color = Color.White
                        )
                    }
                }
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Text(
                            "Tap 'Snap Photo' above anytime to capture an instant image from the TreePod.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/**
 * Interactive 2-Point Pythagorean Distance Quick Card.
 * Allows triggering Point 1 and Point 2 directly from TreeMeasurementScreen,
 * synchronizing immediately with the hardware ESP32 OLED banners.
 */
@Composable
private fun QuickTwoPointHudCard(
    connectionManager: ConnectionManager,
    treeId: String,
    onOpenWizard: () -> Unit
) {
    val context = LocalContext.current
    val telemetry by TelemetryStore.instance.latest.collectAsState()
    val handshake by connectionManager.handshake.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    var localP1Dist by remember { mutableStateOf<Float?>(null) }
    var localP1Pitch by remember { mutableStateOf<Float?>(null) }
    var localP1Yaw by remember { mutableStateOf<Float?>(null) }
    var localP2Dist by remember { mutableStateOf<Float?>(null) }
    var localP2Pitch by remember { mutableStateOf<Float?>(null) }
    var localP2Yaw by remember { mutableStateOf<Float?>(null) }
    var calculatedDist by remember { mutableStateOf<Float?>(null) }
    var calculatedHoriz by remember { mutableStateOf<Float?>(null) }
    var calculatedDeltaZ by remember { mutableStateOf<Float?>(null) }
    var pointSavedNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(pointSavedNotice) {
        if (pointSavedNotice != null) {
            kotlinx.coroutines.delay(4000)
            pointSavedNotice = null
        }
    }

    // Synchronize with incoming hardware telemetry
    LaunchedEffect(telemetry.p1Saved, telemetry.p2Saved, telemetry.calcDistM) {
        if (telemetry.p1Saved && telemetry.p1DistM > 0f) {
            localP1Dist = telemetry.p1DistM
            localP1Pitch = telemetry.p1PitchDeg
            localP1Yaw = telemetry.p1YawDeg
        }
        if (telemetry.p2Saved && telemetry.p2DistM > 0f) {
            localP2Dist = telemetry.p2DistM
            localP2Pitch = telemetry.p2PitchDeg
            localP2Yaw = telemetry.p2YawDeg
            if (telemetry.calcDistM > 0f) {
                calculatedDist = telemetry.calcDistM
                calculatedHoriz = telemetry.calcHorizM
                calculatedDeltaZ = telemetry.calcDeltaZM
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        border = if (calculatedDist != null) androidx.compose.foundation.BorderStroke(1.5.dp, SensorGreen) else null
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Straighten, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Text("2-POINT DISTANCE (PYTHAGORAS)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                }
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = if (calculatedDist != null) SensorGreen.copy(alpha = 0.15f)
                    else if (localP1Dist != null) SensorAmber.copy(alpha = 0.15f)
                    else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        if (calculatedDist != null) "● RESULT READY"
                        else if (localP1Dist != null) "AIMING POINT 2"
                        else "READY",
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (calculatedDist != null) SensorGreen else if (localP1Dist != null) SensorAmber else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Calculation Result Banner
            if (calculatedDist != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f))
                        .border(1.dp, SensorGreen.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(14.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("3D PYTHAGOREAN DISTANCE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                String.format(Locale.US, "%.2f", calculatedDist),
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("m", fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
                        }
                        if (calculatedHoriz != null && calculatedDeltaZ != null) {
                            Text(
                                String.format(Locale.US, "Horiz ΔDh: %.2f m  ·  Vert ΔZ: %+.2f m", calculatedHoriz, calculatedDeltaZ),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "OLED Screen: POINT 2 SAVED + Distance Displayed",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = SensorGreen
                        )

                        Spacer(Modifier.height(10.dp))

                        // Save 2-Point Distance directly to Tree Record in App
                        Button(
                            onClick = {
                                val dist = calculatedDist ?: return@Button
                                val p1D = localP1Dist ?: 1f
                                val p1P = localP1Pitch ?: 0f
                                val p2D = localP2Dist ?: 1f
                                val p2P = localP2Pitch ?: 0f
                                coroutineScope.launch {
                                    val repo = com.treesurvey.app.data.repository.LocalRepository.getInstance(context)
                                    val anglesJson = String.format(
                                        Locale.US,
                                        """{"p1Dist":%.3f,"p1Pitch":%.1f,"p2Dist":%.3f,"p2Pitch":%.1f,"horizDist":%.3f,"deltaZ":%.3f,"calcMethod":"3D_PYTHAGORAS"}""",
                                        p1D, p1P, p2D, p2P, calculatedHoriz ?: 0f, calculatedDeltaZ ?: 0f
                                    )
                                    repo.saveMeasurement(
                                        MeasurementEntity(
                                            measurementId = java.util.UUID.randomUUID().toString(),
                                            sessionId = treeId,
                                            deviceSerial = handshake?.deviceSerial ?: "Treepod_V3",
                                            mode = MeasurementMode.TWO_POINT,
                                            timestampMs = System.currentTimeMillis(),
                                            calibrationId = handshake?.calibration?.calibrationId ?: "FACTORY_CAL",
                                            firmwareVersion = handshake?.firmwareVersion ?: "3.0.0",
                                            modelVersion = "n/a",
                                            rangeM = dist,
                                            rangeQuality = 1f,
                                            pitchDeg = p2P,
                                            rollDeg = 0f,
                                            batteryPercent = telemetry.batteryPercent,
                                            rawAnglesJson = anglesJson,
                                            derivedValueCm = dist * 100f,
                                            confidencePercent = 100,
                                            accepted = true
                                        )
                                    )
                                    com.treesurvey.app.network.CloudSyncManager.requestSync()
                                    pointSavedNotice = "2-Point Distance (%.2f m) Saved to Tree Record!".format(dist)
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = ForestTeal)
                        ) {
                            Icon(Icons.Default.Save, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("SAVE 2-POINT DISTANCE TO APP", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                // Live Aiming Readout Box
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF0F172A))
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                if (localP1Dist == null) "STEP 1: AIM POINT 1" else "STEP 2: AIM POINT 2",
                                fontSize = 9.sp,
                                color = Color(0xFF94A3B8),
                                letterSpacing = 1.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                if (telemetry.rangeValid) String.format(Locale.US, "%.3f m", telemetry.rangeM)
                                else if (telemetry.rangeM > 0f) String.format(Locale.US, "%.3f m", telemetry.rangeM)
                                else "Aiming LiDAR...",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = if (telemetry.rangeValid) SensorGreen else Color.White
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("PITCH / ROLL / YAW", fontSize = 9.sp, color = Color(0xFF94A3B8), letterSpacing = 1.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    String.format(Locale.US, "%+.1f°", telemetry.pitchDeg),
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFF38BDF8)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    String.format(Locale.US, "Y:%+.1f°", telemetry.yawDeg),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFFFBBF24)
                                )
                            }
                        }
                    }
                }
            }

            // Save Confirmation Banner
            if (pointSavedNotice != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    color = SensorGreen.copy(alpha = 0.2f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, SensorGreen)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, null, tint = SensorGreen, modifier = Modifier.size(18.dp))
                        Text(pointSavedNotice ?: "", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = SensorGreen)
                    }
                }
            }

            // Stored Points Status Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Point 1 Status
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(6.dp),
                    color = if (localP1Dist != null) SensorGreen.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ) {
                    Column(Modifier.padding(8.dp)) {
                        Text("POINT 1 (P1)", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = if (localP1Dist != null) SensorGreen else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            if (localP1Dist != null) String.format(Locale.US, "%.2f m | %+.1f°", localP1Dist, localP1Pitch ?: 0f)
                            else "Not locked",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                // Point 2 Status
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(6.dp),
                    color = if (localP2Dist != null) SensorGreen.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ) {
                    Column(Modifier.padding(8.dp)) {
                        Text("POINT 2 (P2)", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = if (localP2Dist != null) SensorGreen else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            if (localP2Dist != null) String.format(Locale.US, "%.2f m | %+.1f°", localP2Dist, localP2Pitch ?: 0f)
                            else "Not locked",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Save Individual Points Row
            if (localP1Dist != null || localP2Dist != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (localP1Dist != null) {
                        OutlinedButton(
                            onClick = {
                                val d = localP1Dist ?: 1f
                                val p = localP1Pitch ?: 0f
                                val r = telemetry.rollDeg
                                coroutineScope.launch {
                                    val repo = com.treesurvey.app.data.repository.LocalRepository.getInstance(context)
                                    repo.saveMeasurement(
                                        MeasurementEntity(
                                            measurementId = java.util.UUID.randomUUID().toString(),
                                            sessionId = treeId,
                                            deviceSerial = handshake?.deviceSerial ?: "Treepod_V3",
                                            mode = MeasurementMode.POINT,
                                            timestampMs = System.currentTimeMillis(),
                                            calibrationId = handshake?.calibration?.calibrationId ?: "FACTORY_CAL",
                                            firmwareVersion = handshake?.firmwareVersion ?: "3.0.0",
                                            modelVersion = "n/a",
                                            rangeM = d,
                                            rangeQuality = 1f,
                                            pitchDeg = p,
                                            rollDeg = r,
                                            batteryPercent = telemetry.batteryPercent,
                                            rawAnglesJson = """{"point":1,"slantM":$d,"pitchDeg":$p,"rollDeg":$r}""",
                                            derivedValueCm = d * 100f,
                                            confidencePercent = 100,
                                            accepted = true
                                        )
                                    )
                                    com.treesurvey.app.network.CloudSyncManager.requestSync()
                                    pointSavedNotice = "Point 1 (%.2f m) Saved in App!".format(d)
                                }
                            },
                            modifier = Modifier.weight(1f).height(36.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Icon(Icons.Default.BookmarkBorder, null, Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Save P1 in App", fontSize = 11.sp)
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }

                    if (localP2Dist != null) {
                        OutlinedButton(
                            onClick = {
                                val d = localP2Dist ?: 1f
                                val p = localP2Pitch ?: 0f
                                val r = telemetry.rollDeg
                                coroutineScope.launch {
                                    val repo = com.treesurvey.app.data.repository.LocalRepository.getInstance(context)
                                    repo.saveMeasurement(
                                        MeasurementEntity(
                                            measurementId = java.util.UUID.randomUUID().toString(),
                                            sessionId = treeId,
                                            deviceSerial = handshake?.deviceSerial ?: "Treepod_V3",
                                            mode = MeasurementMode.POINT,
                                            timestampMs = System.currentTimeMillis(),
                                            calibrationId = handshake?.calibration?.calibrationId ?: "FACTORY_CAL",
                                            firmwareVersion = handshake?.firmwareVersion ?: "3.0.0",
                                            modelVersion = "n/a",
                                            rangeM = d,
                                            rangeQuality = 1f,
                                            pitchDeg = p,
                                            rollDeg = r,
                                            batteryPercent = telemetry.batteryPercent,
                                            rawAnglesJson = """{"point":2,"slantM":$d,"pitchDeg":$p,"rollDeg":$r}""",
                                            derivedValueCm = d * 100f,
                                            confidencePercent = 100,
                                            accepted = true
                                        )
                                    )
                                    com.treesurvey.app.network.CloudSyncManager.requestSync()
                                    pointSavedNotice = "Point 2 (%.2f m) Saved in App!".format(d)
                                }
                            },
                            modifier = Modifier.weight(1f).height(36.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Icon(Icons.Default.BookmarkBorder, null, Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Save P2 in App", fontSize = 11.sp)
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }

            // Quick Control Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Save Point 1 Button
                Button(
                    onClick = {
                        val d = if (telemetry.rangeValid) telemetry.rangeM else if (telemetry.rangeM > 0f) telemetry.rangeM else 1.0f
                        localP1Dist = d
                        localP1Pitch = telemetry.pitchDeg
                        localP1Yaw = telemetry.yawDeg
                        localP2Dist = null
                        calculatedDist = null
                        coroutineScope.launch {
                            connectionManager.savePoint(1)
                        }
                    },
                    modifier = Modifier.weight(1.2f).height(44.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (localP1Dist == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                    )
                ) {
                    Icon(Icons.Default.Adjust, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (localP1Dist == null) "Save Point 1" else "Re-save P1", fontSize = 12.sp)
                }

                // Save Point 2 Button
                Button(
                    onClick = {
                        val p1D = localP1Dist ?: 1.0f
                        val p1P = localP1Pitch ?: 0f
                        val p1R = telemetry.rollDeg
                        val p1Y = localP1Yaw ?: 0f
                        val p2D = if (telemetry.rangeValid) telemetry.rangeM else if (telemetry.rangeM > 0f) telemetry.rangeM else 1.0f
                        val p2P = telemetry.pitchDeg
                        val p2R = telemetry.rollDeg
                        val p2Y = telemetry.yawDeg

                        localP2Dist = p2D
                        localP2Pitch = p2P
                        localP2Yaw = p2Y

                        val res = com.treesurvey.app.domain.TwoPointCalculator.calculate(
                            com.treesurvey.app.domain.TwoPointCalculator.Point(p1D, p1P, p1R, p1Y),
                            com.treesurvey.app.domain.TwoPointCalculator.Point(p2D, p2P, p2R, p2Y)
                        )
                        calculatedDist = res.directDistanceM
                        calculatedHoriz = res.horizontalDistanceM
                        calculatedDeltaZ = res.verticalHeightM

                        coroutineScope.launch {
                            connectionManager.savePoint(2)
                        }
                    },
                    enabled = localP1Dist != null,
                    modifier = Modifier.weight(1.2f).height(44.dp),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(Icons.Default.Check, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Save Point 2", fontSize = 12.sp)
                }

                // Reset Button
                IconButton(
                    onClick = {
                        localP1Dist = null
                        localP1Pitch = null
                        localP2Dist = null
                        localP2Pitch = null
                        calculatedDist = null
                        calculatedHoriz = null
                        calculatedDeltaZ = null
                        coroutineScope.launch {
                            connectionManager.resetPoints()
                        }
                    },
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reset Points", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // Full Wizard Navigation Button
            OutlinedButton(
                onClick = onOpenWizard,
                modifier = Modifier.fillMaxWidth().height(40.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Icon(Icons.Default.ArrowForward, null, Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open Full 3D Pythagoras Wizard", fontSize = 12.sp)
            }
        }
    }
}
