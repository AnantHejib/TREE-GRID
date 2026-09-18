package com.treesurvey.app.ui.screens

import androidx.compose.animation.core.*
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.treesurvey.app.domain.model.CheckStatus
import com.treesurvey.app.domain.model.PreflightResult
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.DeviceCheckViewModel
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun DeviceCheckScreen(
    viewModel: DeviceCheckViewModel,
    onReady: () -> Unit,
    onFailed: () -> Unit
) {
    val preflight by viewModel.preflight.collectAsState()
    val done      by viewModel.done.collectAsState()

    // Calculate dynamic progress based on completed preflight checks
    val passedCount = listOf(
        preflight.camera,
        preflight.rangefinder,
        preflight.imu,
        preflight.calibration,
        preflight.battery
    ).count { it == CheckStatus.PASS }

    val targetProgress = when {
        preflight.allPassed -> 1.0f
        done && preflight.anyFailed -> (passedCount * 0.18f + 0.10f).coerceAtMost(0.90f)
        else -> (passedCount * 0.18f + 0.10f).coerceIn(0.10f, 0.92f)
    }

    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
        label = "InitiationProgress"
    )

    LaunchedEffect(done, preflight) {
        if (done) {
            if (preflight.allPassed) {
                // Allow user to appreciate the completed 100% initiation scene
                kotlinx.coroutines.delay(1200)
                onReady()
            } else {
                kotlinx.coroutines.delay(1500)
                onFailed()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDeep)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            // TreePod Device Initiation Logo Animation Canvas
            TreePodInitiationLogo(
                isAllPassed = preflight.allPassed,
                progress = animatedProgress
            )

            // Initiation Subtitle and Hardware Status
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    if (preflight.allPassed) "TreePod Device Initialized" else "Initializing TreePod Device",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
                Text(
                    when {
                        preflight.allPassed -> "All Hardware Subsystems Synchronized · 100% Ready"
                        preflight.calibration == CheckStatus.CHECKING -> "STAGE 4: Validating Sensor Calibration & Zero-Offsets"
                        preflight.imu == CheckStatus.CHECKING -> "STAGE 3: Calibrating 6-Axis IMU & Gyro Zero-Point"
                        preflight.rangefinder == CheckStatus.CHECKING -> "STAGE 2: Testing TSD20 LiDAR Optical Rangefinder"
                        preflight.camera == CheckStatus.CHECKING -> "STAGE 1: Synchronizing External Camera Pipeline"
                        else -> "Calibrating LiDAR, IMU & Optics with OLED Telemetry"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (preflight.allPassed) SensorGreen else TextSecondary
                )
            }

            // Progress Bar & Percentage Capsule
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (preflight.allPassed) "SYSTEM BOOT COMPLETE" else "INITIATION SEQUENCE",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = if (preflight.allPassed) SensorGreen else Color(0xFF38BDF8),
                        letterSpacing = 1.sp
                    )
                    Text(
                        "${(animatedProgress * 100).toInt()}%",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        color = if (preflight.allPassed) SensorGreen else Color(0xFFF1F5F9)
                    )
                }

                // Smooth Capsule Progress Track
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFF1E293B))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedProgress)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        Color(0xFF0D9488),
                                        Color(0xFF10B981),
                                        Color(0xFF34D399)
                                    )
                                )
                            )
                    )
                }
            }

            // Diagnostic Check Rows inside Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .background(BgSurface)
                    .border(1.dp, OutlineSoft, MaterialTheme.shapes.large)
                    .padding(vertical = 4.dp)
            ) {
                Column {
                    CheckRow("External Camera",  Icons.Default.CameraAlt,  preflight.camera,      isLast = false)
                    CheckRow("Rangefinder (LiDAR)", Icons.Default.Straighten, preflight.rangefinder, isLast = false)
                    CheckRow("IMU / Motion Sensors", Icons.Default.Speed,      preflight.imu,         isLast = false)
                    CheckRow("Factory Calibration",  Icons.Default.Tune,       preflight.calibration, isLast = false)
                    CheckRow("Battery & Power Pod",  Icons.Default.BatteryFull, preflight.battery,    isLast = true)
                }
            }

            // Error banner
            if (done && preflight.anyFailed) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(SensorRed.copy(alpha = 0.1f))
                        .border(1.dp, SensorRed.copy(alpha = 0.35f), MaterialTheme.shapes.medium)
                        .padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Error, null, tint = SensorRed, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "One or more checks failed.\nCheck the sensor pod and reconnect.",
                            color = SensorRed,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

/**
 * High-tech TreePod Device Initiation Logo & Radar Animation.
 * Features:
 * 1. Concentric pulsing sonar rings radiating outward.
 * 2. Rotating LiDAR radar sweep beam.
 * 3. 3-tier geometric TreePod emblem with laser beacon apex.
 * 4. Vertical laser scanline wipe across the canopy.
 * 5. Outer compass reticle with cardinal ticks.
 */
@Composable
private fun TreePodInitiationLogo(
    isAllPassed: Boolean,
    progress: Float
) {
    val transition = rememberInfiniteTransition(label = "TreePodInitiation")

    // Radar pulse 1 (0 to 1)
    val pulse1 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "Pulse1"
    )

    // Radar pulse 2 (offset)
    val pulse2 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, delayMillis = 730, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "Pulse2"
    )

    // Radar pulse 3 (offset)
    val pulse3 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, delayMillis = 1460, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "Pulse3"
    )

    // Rotating Radar Sweep Angle (0 to 360 deg)
    val sweepAngleDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "SweepAngle"
    )

    // Vertical Laser Scanline Y position (-1f to 1f)
    val laserScanY by transition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "LaserScan"
    )

    // Apex Beacon Flare
    val beaconAlpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "BeaconFlare"
    )

    Box(
        modifier = Modifier
            .size(160.dp)
            .clip(CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val maxR = size.width * 0.46f

            // 1. Sonar pulse rings
            val pulses = listOf(pulse1, pulse2, pulse3)
            for (p in pulses) {
                val r = p * maxR
                val alpha = (1f - p) * 0.38f
                if (r > 6f && alpha > 0.01f) {
                    drawCircle(
                        color = Color(0xFF10B981).copy(alpha = alpha),
                        radius = r,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.8f)
                    )
                }
            }

            // 2. Outer compass reticle frame
            drawCircle(
                color = Color(0xFF334155),
                radius = maxR,
                center = Offset(cx, cy),
                style = Stroke(width = 2.0f)
            )

            // Cardinal tick marks
            val tickLen = 8f
            // North
            drawLine(Color(0xFF38BDF8), Offset(cx, cy - maxR), Offset(cx, cy - maxR + tickLen), 2.5f)
            // South
            drawLine(Color(0xFF38BDF8), Offset(cx, cy + maxR - tickLen), Offset(cx, cy + maxR), 2.5f)
            // West
            drawLine(Color(0xFF38BDF8), Offset(cx - maxR, cy), Offset(cx - maxR + tickLen, cy), 2.5f)
            // East
            drawLine(Color(0xFF38BDF8), Offset(cx + maxR - tickLen, cy), Offset(cx + maxR, cy), 2.5f)

            // Secondary circular reticle ring
            drawCircle(
                color = Color(0xFF1E293B),
                radius = maxR * 0.70f,
                center = Offset(cx, cy),
                style = Stroke(width = 1.2f)
            )

            // 3. Rotating Radar Scanner Beam
            val sweepRad = Math.toRadians(sweepAngleDeg.toDouble())
            val beamEnd = Offset(
                cx + (maxR * cos(sweepRad)).toFloat(),
                cy + (maxR * sin(sweepRad)).toFloat()
            )
            drawLine(
                color = Color(0xFF34D399).copy(alpha = 0.75f),
                start = Offset(cx, cy),
                end = beamEnd,
                strokeWidth = 2.0f,
                cap = StrokeCap.Round
            )

            // 4. Central Geometric TreePod Logo (3-Tier Canopy + Trunk)
            val treeH = maxR * 0.85f
            val treeTopY = cy - treeH * 0.52f
            val treeBottomY = cy + treeH * 0.38f

            // Tier 1: Top Triangle
            val t1Top = Offset(cx, treeTopY)
            val t1Left = Offset(cx - 16f, treeTopY + 22f)
            val t1Right = Offset(cx + 16f, treeTopY + 22f)

            // Tier 2: Middle Trapezoid
            val t2TopLeft = Offset(cx - 10f, treeTopY + 20f)
            val t2TopRight = Offset(cx + 10f, treeTopY + 20f)
            val t2Left = Offset(cx - 25f, treeTopY + 40f)
            val t2Right = Offset(cx + 25f, treeTopY + 40f)

            // Tier 3: Base Trapezoid
            val t3TopLeft = Offset(cx - 16f, treeTopY + 38f)
            val t3TopRight = Offset(cx + 16f, treeTopY + 38f)
            val t3Left = Offset(cx - 34f, treeTopY + 58f)
            val t3Right = Offset(cx + 34f, treeTopY + 58f)

            // Trunk
            val trunkLeft = cx - 5f
            val trunkRight = cx + 5f
            val trunkTop = treeTopY + 58f
            val trunkBottom = treeBottomY

            val canopyPath = Path().apply {
                // Tier 1
                moveTo(t1Top.x, t1Top.y)
                lineTo(t1Right.x, t1Right.y)
                lineTo(t2TopRight.x, t2TopRight.y)
                // Tier 2
                lineTo(t2Right.x, t2Right.y)
                lineTo(t3TopRight.x, t3TopRight.y)
                // Tier 3
                lineTo(t3Right.x, t3Right.y)
                // Base
                lineTo(trunkRight, trunkTop)
                lineTo(trunkRight, trunkBottom)
                lineTo(trunkLeft, trunkBottom)
                lineTo(trunkLeft, trunkTop)
                // Tier 3 left
                lineTo(t3Left.x, t3Left.y)
                lineTo(t3TopLeft.x, t3TopLeft.y)
                // Tier 2 left
                lineTo(t2Left.x, t2Left.y)
                lineTo(t2TopLeft.x, t2TopLeft.y)
                // Tier 1 left
                lineTo(t1Left.x, t1Left.y)
                close()
            }

            // Fill tree emblem with vibrant gradient
            drawPath(
                path = canopyPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF34D399),
                        Color(0xFF10B981),
                        Color(0xFF047857),
                        Color(0xFF064E3B)
                    ),
                    startY = treeTopY,
                    endY = trunkBottom
                ),
                style = Fill
            )

            // Tree outline stroke
            drawPath(
                path = canopyPath,
                color = Color(0xFF6EE7B7),
                style = Stroke(width = 1.8f)
            )

            // 5. Laser Scanline Effect (LiDAR wipe)
            val scanYPos = cy + (laserScanY * (treeH * 0.45f))
            val scanHalfW = 38f
            drawLine(
                brush = Brush.horizontalGradient(
                    listOf(
                        Color.Transparent,
                        Color(0xFF38BDF8).copy(alpha = 0.9f),
                        Color(0xFFE0F2FE),
                        Color(0xFF38BDF8).copy(alpha = 0.9f),
                        Color.Transparent
                    )
                ),
                start = Offset(cx - scanHalfW, scanYPos),
                end = Offset(cx + scanHalfW, scanYPos),
                strokeWidth = 2.5f,
                cap = StrokeCap.Round
            )

            // 6. Apex Laser Beacon Flare
            val beaconColor = if (isAllPassed) Color(0xFF10B981) else Color(0xFFEF4444)
            drawCircle(
                color = beaconColor.copy(alpha = beaconAlpha * 0.4f),
                radius = 7.0f,
                center = t1Top
            )
            drawCircle(
                color = Color.White,
                radius = 3.0f,
                center = t1Top
            )
        }
    }
}

@Composable
private fun CheckRow(label: String, icon: ImageVector, status: CheckStatus, isLast: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Coloured icon pill
        val iconTint = when (status) {
            CheckStatus.PASS     -> SensorGreen
            CheckStatus.FAIL     -> SensorRed
            CheckStatus.CHECKING -> SensorAmber
            CheckStatus.PENDING  -> TextSecondary
        }
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(MaterialTheme.shapes.small)
                .background(iconTint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = iconTint, modifier = Modifier.size(20.dp))
        }

        Spacer(Modifier.width(14.dp))
        Text(label, style = MaterialTheme.typography.titleSmall, color = TextPrimary, modifier = Modifier.weight(1f))

        // Status indicator
        when (status) {
            CheckStatus.PENDING  -> Icon(Icons.Default.RadioButtonUnchecked, null, tint = OutlineBright, modifier = Modifier.size(22.dp))
            CheckStatus.CHECKING -> CircularProgressIndicator(
                modifier    = Modifier.size(22.dp),
                strokeWidth = 2.dp,
                color       = SensorAmber
            )
            CheckStatus.PASS     -> Icon(Icons.Default.CheckCircle, null, tint = SensorGreen, modifier = Modifier.size(22.dp))
            CheckStatus.FAIL     -> Icon(Icons.Default.Cancel, null, tint = SensorRed, modifier = Modifier.size(22.dp))
        }
    }
    if (!isLast) HorizontalDivider(color = OutlineSoft, thickness = 1.dp)
}
