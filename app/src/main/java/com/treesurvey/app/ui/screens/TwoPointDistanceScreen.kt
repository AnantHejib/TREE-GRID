package com.treesurvey.app.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.treesurvey.app.network.ConnectionManager
import com.treesurvey.app.domain.TwoPointCalculator
import com.treesurvey.app.ui.components.*
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.TwoPointStep
import com.treesurvey.app.ui.viewmodels.TwoPointViewModel
import java.util.Locale
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TwoPointDistanceScreen(
    viewModel: TwoPointViewModel,
    onAccept: () -> Unit,
    onBack: () -> Unit
) {
    val wizardState by viewModel.wizardState.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val context = LocalContext.current
    val handshake by ConnectionManager.getInstance(context).handshake.collectAsState()
    var pointSavedNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(pointSavedNotice) {
        if (pointSavedNotice != null) {
            kotlinx.coroutines.delay(3500)
            pointSavedNotice = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Height & Width Mode", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Point-to-Point Pythagorean AR Trigonometry",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeonCyan.copy(alpha = 0.85f)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.reset() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reset Points")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Hardware Status Pill
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (handshake != null) SensorGreen.copy(alpha = 0.15f) else MaterialTheme.colorScheme.surfaceVariant,
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (handshake != null) SensorGreen.copy(alpha = 0.5f) else Color.Transparent
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (handshake != null) SensorGreen else SensorAmber)
                    )
                    Text(
                        if (handshake != null) "TreePod OLED Synced (Hardware 0-Latency)" else "Demo Mode / Internal Sensors",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (handshake != null) SensorGreen else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AxisModeSelector(
                selected = wizardState.axisMode,
                onSelected = viewModel::selectAxisMode
            )

            // Save Confirmation Notice Banner
            if (pointSavedNotice != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = SensorGreen.copy(alpha = 0.15f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, SensorGreen.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, null, tint = SensorGreen, modifier = Modifier.size(20.dp))
                        Text(
                            pointSavedNotice ?: "",
                            color = SensorGreen,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            // Error Message Banner (e.g. invalid laser range)
            if (wizardState.errorMessage != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = SensorRed.copy(alpha = 0.15f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, SensorRed.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.Warning, null, tint = SensorRed, modifier = Modifier.size(20.dp))
                        Text(
                            wizardState.errorMessage ?: "",
                            color = SensorRed,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            // Step Progress Indicator
            StepProgressRow(currentStep = wizardState.step.ordinal, totalSteps = 3)

            when (wizardState.step) {
                TwoPointStep.AIM_POINT_1 -> {
                    TwoPointAimCard(
                        pointNumber = 1,
                        title = if (wizardState.axisMode == TwoPointCalculator.AxisMode.HEIGHT_PITCH) "Point 1: Bottom Point" else "Point 1: Left Point",
                        hint = if (wizardState.axisMode == TwoPointCalculator.AxisMode.HEIGHT_PITCH)
                            "Aim at the bottom point. Pitch will be recorded."
                        else "Aim at the left point. Yaw will be recorded.",
                        oledFeedback = "OLED: POINT 1 SAVED",
                        rangeM = telemetry.rangeM,
                        pitchDeg = telemetry.pitchDeg,
                        rollDeg = telemetry.rollDeg,
                        yawDeg = telemetry.yawDeg,
                        rangeValid = telemetry.rangeValid,
                        buttonText = if (wizardState.axisMode == TwoPointCalculator.AxisMode.HEIGHT_PITCH) "Lock Bottom Point" else "Lock Left Point",
                        buttonIcon = Icons.Default.Adjust,
                        onCapture = { viewModel.capturePoint1() },
                        onZeroYaw = { viewModel.zeroYaw() },
                        onZeroLevel = { viewModel.zeroLevel() },
                        onSaveToApp = {
                            viewModel.saveSinglePoint(
                                1,
                                handshake?.deviceSerial ?: "Treepod_V3",
                                handshake?.calibration?.calibrationId ?: "FACTORY_CAL",
                                handshake?.firmwareVersion ?: "3.0.0"
                            ) {
                                pointSavedNotice = "Point 1 saved directly to App survey database!"
                            }
                        }
                    )
                }

                TwoPointStep.AIM_POINT_2 -> {
                    // Show locked Point 1 snapshot
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        borderColor = NeonGreen.copy(alpha = 0.5f),
                        backgroundColor = Color(0x300A2218)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Default.CheckCircle, null, tint = NeonGreen, modifier = Modifier.size(22.dp))
                                Column {
                                    Text("POINT 1 (BASE) LOCKED", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = NeonGreen)
                                    Text(
                                        String.format(Locale.US, "Dist: %.2f m  ·  Pitch: %+.1f°  ·  Roll: %+.1f°", wizardState.p1DistanceM ?: 0f, wizardState.p1PitchDeg ?: 0f, wizardState.p1RollDeg ?: 0f),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color.White
                                    )
                                }
                            }
                            TextButton(onClick = { viewModel.reset() }) {
                                Text("Re-aim", color = NeonCyan, fontSize = 12.sp)
                            }
                        }
                    }

                    // Live estimate uses only the selected sensor axis.
                    val p1Dist = wizardState.p1DistanceM ?: 0f
                    val curDist = if (telemetry.rangeValid) telemetry.rangeM else if (!telemetry.rangeM.isNaN() && telemetry.rangeM > 0f) telemetry.rangeM else p1Dist
                    val isHeightMode = wizardState.axisMode == TwoPointCalculator.AxisMode.HEIGHT_PITCH
                    val liveEstimate = runCatching {
                        TwoPointCalculator.calculate(
                            TwoPointCalculator.Point(
                                p1Dist,
                                wizardState.p1PitchDeg ?: 0f,
                                wizardState.p1RollDeg ?: 0f,
                                wizardState.p1YawDeg ?: 0f
                            ),
                            TwoPointCalculator.Point(curDist, telemetry.pitchDeg, telemetry.rollDeg, telemetry.yawDeg),
                            axisMode = wizardState.axisMode
                        ).directDistanceM
                    }.getOrDefault(0f)
                    val liveAngleDelta = if (isHeightMode)
                        abs(telemetry.pitchDeg - (wizardState.p1PitchDeg ?: 0f))
                    else abs(telemetry.yawDeg - (wizardState.p1YawDeg ?: 0f))
                    val modeColor = if (isHeightMode) NeonGreen else NeonCyan

                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        borderColor = NeonCyan.copy(alpha = 0.5f),
                        backgroundColor = Color(0x35081E22)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(if (isHeightMode) "LIVE HEIGHT · PITCH" else "LIVE WIDTH · YAW", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = modeColor)
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        String.format(Locale.US, "%.2f", liveEstimate),
                                        fontSize = 26.sp,
                                        fontWeight = FontWeight.Black,
                                        fontFamily = FontFamily.Monospace,
                                        color = modeColor
                                    )
                                    Text(" m", fontSize = 13.sp, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(bottom = 3.dp))
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(if (isHeightMode) "PITCH SWEEP" else "YAW SWEEP", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = modeColor)
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        String.format(Locale.US, "%.1f", liveAngleDelta),
                                        fontSize = 26.sp,
                                        fontWeight = FontWeight.Black,
                                        fontFamily = FontFamily.Monospace,
                                        color = modeColor
                                    )
                                    Text("°", fontSize = 13.sp, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(bottom = 3.dp))
                                }
                            }
                        }
                    }

                    TwoPointAimCard(
                        pointNumber = 2,
                        title = if (isHeightMode) "Point 2: Top Point" else "Point 2: Right Point",
                        hint = if (isHeightMode) "Aim at the top point. Height uses the pitch sweep." else "Aim at the right point. Width uses the yaw sweep.",
                        oledFeedback = "OLED: POINT 2 SAVED & 3D DISTANCE",
                        rangeM = telemetry.rangeM,
                        pitchDeg = telemetry.pitchDeg,
                        rollDeg = telemetry.rollDeg,
                        yawDeg = telemetry.yawDeg,
                        rangeValid = telemetry.rangeValid,
                        buttonText = if (isHeightMode) "Lock Top & Calculate Height" else "Lock Right & Calculate Width",
                        buttonIcon = Icons.Default.Check,
                        onCapture = { viewModel.capturePoint2() },
                        onZeroYaw = { viewModel.zeroYaw() },
                        onZeroLevel = { viewModel.zeroLevel() },
                        onSaveToApp = {
                            viewModel.saveSinglePoint(
                                2,
                                handshake?.deviceSerial ?: "Treepod_V3",
                                handshake?.calibration?.calibrationId ?: "FACTORY_CAL",
                                handshake?.firmwareVersion ?: "3.0.0"
                            ) {
                                pointSavedNotice = "Point 2 saved directly to App survey database!"
                            }
                        }
                    )
                }

                TwoPointStep.RESULT -> {
                    val r = wizardState.result
                    if (r != null) {
                        val isHeightResult = wizardState.axisMode == TwoPointCalculator.AxisMode.HEIGHT_PITCH
                        val resultColor = if (isHeightResult) NeonGreen else NeonCyan
                        val selectedAngleDelta = if (isHeightResult)
                            abs((wizardState.p2PitchDeg ?: 0f) - (wizardState.p1PitchDeg ?: 0f))
                        else abs((wizardState.p2YawDeg ?: 0f) - (wizardState.p1YawDeg ?: 0f))
                        GlassHeroCard(
                            modifier = Modifier.fillMaxWidth(),
                            accentColor = resultColor
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                GlassBadge(
                                    text = if (isHeightResult) "HEIGHT · PITCH" else "WIDTH · YAW",
                                    indicatorColor = resultColor
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    String.format(Locale.US, "%.3f m", r.directDistanceM),
                                    fontSize = 42.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = FontFamily.Monospace,
                                    color = resultColor
                                )
                                Text(
                                    if (isHeightResult) "Calculated only from the pitch sweep" else "Calculated only from the yaw sweep",
                                    fontSize = 12.sp,
                                    color = Color.White.copy(alpha = 0.72f)
                                )
                            }
                        }

                        // Preserve the full-vector visualization for legacy FULL_3D callers only.
                        if (wizardState.axisMode == TwoPointCalculator.AxisMode.FULL_3D) {
                            Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            GlassHeroCard(
                                modifier = Modifier.weight(1f),
                                accentColor = NeonGreen
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    GlassBadge(text = "TREE HEIGHT", indicatorColor = NeonGreen)
                                    Spacer(Modifier.height(8.dp))
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(
                                            String.format(Locale.US, "%.2f", r.verticalHeightM),
                                            fontSize = 38.sp,
                                            fontWeight = FontWeight.Black,
                                            fontFamily = FontFamily.Monospace,
                                            color = NeonGreen
                                        )
                                        Text(" m", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(bottom = 6.dp))
                                    }
                                    Text("Vertical Delta (ΔZ)", fontSize = 11.sp, color = Color.White.copy(alpha = 0.65f))
                                }
                            }

                            GlassHeroCard(
                                modifier = Modifier.weight(1f),
                                accentColor = NeonCyan
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    GlassBadge(text = "SPREAD WIDTH", indicatorColor = NeonCyan)
                                    Spacer(Modifier.height(8.dp))
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(
                                            String.format(Locale.US, "%.2f", r.horizontalDistanceM),
                                            fontSize = 38.sp,
                                            fontWeight = FontWeight.Black,
                                            fontFamily = FontFamily.Monospace,
                                            color = NeonCyan
                                        )
                                        Text(" m", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(bottom = 6.dp))
                                    }
                                    Text("Horizontal Delta (ΔDh)", fontSize = 11.sp, color = Color.White.copy(alpha = 0.65f))
                                }
                            }
                            }

                        // 3D Space Vector Direct Distance Card
                            GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("3D DIRECT DISTANCE (D₃ᴰ)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = NeonAmber, letterSpacing = 1.sp)
                                    Text(
                                        String.format(Locale.US, "%.2f m", r.directDistanceM),
                                        fontSize = 22.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                                GlassBadge(text = "PYTHAGOREAN VECTOR", indicatorColor = NeonAmber)
                            }
                            }

                        // Right-Triangle Pythagorean Canvas Diagram
                            GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            borderColor = NeonGreen.copy(alpha = 0.4f)
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    "Trigonometric Decomposition",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color.White
                                )
                                Text(
                                    "D² = ΔD_H² + ΔZ²",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = NeonCyan
                                )
                                Spacer(Modifier.height(12.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(150.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF07120E)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    PythagorasTriangleCanvas(
                                        hypotenuse = r.directDistanceM,
                                        horizontal = r.horizontalDistanceM,
                                        altitude = r.verticalHeightM
                                    )
                                }
                            }
                            }
                        }

                        // Details Breakdown Table
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                BreakdownRow("Horizontal Distance (ΔDh)", String.format(Locale.US, "%.3f m", r.horizontalDistanceM))
                                HorizontalDivider()
                                BreakdownRow("Vertical Delta (ΔZ)", String.format(Locale.US, "%+.3f m", r.verticalHeightM))
                                HorizontalDivider()
                                BreakdownRow("Point 1 (Dist / P / R / Y)", String.format(Locale.US, "%.2fm · %+.1f° · %+.1f° · %+.1f°", wizardState.p1DistanceM ?: 0f, wizardState.p1PitchDeg ?: 0f, wizardState.p1RollDeg ?: 0f, wizardState.p1YawDeg ?: 0f))
                                HorizontalDivider()
                                BreakdownRow("Point 2 (Dist / P / R / Y)", String.format(Locale.US, "%.2fm · %+.1f° · %+.1f° · %+.1f°", wizardState.p2DistanceM ?: 0f, wizardState.p2PitchDeg ?: 0f, wizardState.p2RollDeg ?: 0f, wizardState.p2YawDeg ?: 0f))
                                HorizontalDivider()
                                BreakdownRow(if (isHeightResult) "Pitch Sweep Angle" else "Yaw Sweep Angle", String.format(Locale.US, "%.1f°", selectedAngleDelta))
                            }
                        }

                        // Action Buttons
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { viewModel.retake() },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(54.dp),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.Refresh, null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Retake")
                                }

                                Button(
                                    onClick = {
                                        viewModel.accept(
                                            handshake?.deviceSerial ?: "Treepod_V3",
                                            handshake?.calibration?.calibrationId ?: "FACTORY_CAL",
                                            handshake?.firmwareVersion ?: "3.0.0",
                                            onSaved = onAccept
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1.2f)
                                        .height(54.dp),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.Check, null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Save to Tree")
                                }
                            }

                            // Secondary: Save Both Points to App records
                            OutlinedButton(
                                onClick = {
                                    viewModel.saveBothPoints(
                                        handshake?.deviceSerial ?: "Treepod_V3",
                                        handshake?.calibration?.calibrationId ?: "FACTORY_CAL",
                                        handshake?.firmwareVersion ?: "3.0.0"
                                    ) {
                                        pointSavedNotice = "Both Point 1 & Point 2 saved to App survey records!"
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = SensorGreen
                                ),
                                border = androidx.compose.foundation.BorderStroke(1.dp, SensorGreen.copy(alpha = 0.5f))
                            ) {
                                Icon(Icons.Default.BookmarkBorder, null, modifier = Modifier.size(18.dp), tint = SensorGreen)
                                Spacer(Modifier.width(8.dp))
                                Text("Save Points (P1 & P2) to App Records", color = SensorGreen, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AxisModeSelector(
    selected: TwoPointCalculator.AxisMode,
    onSelected: (TwoPointCalculator.AxisMode) -> Unit
) {
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColor = NeonCyan.copy(alpha = 0.45f)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("SELECT MEASUREMENT", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.75f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilterChip(
                    selected = selected == TwoPointCalculator.AxisMode.HEIGHT_PITCH,
                    onClick = { onSelected(TwoPointCalculator.AxisMode.HEIGHT_PITCH) },
                    label = { Text("HEIGHT · PITCH", fontWeight = FontWeight.Bold) },
                    leadingIcon = { Icon(Icons.Default.Height, null, Modifier.size(18.dp)) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = selected == TwoPointCalculator.AxisMode.WIDTH_YAW,
                    onClick = { onSelected(TwoPointCalculator.AxisMode.WIDTH_YAW) },
                    label = { Text("WIDTH · YAW", fontWeight = FontWeight.Bold) },
                    leadingIcon = { Icon(Icons.Default.SwapHoriz, null, Modifier.size(18.dp)) },
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                if (selected == TwoPointCalculator.AxisMode.HEIGHT_PITCH)
                    "Aim from the bottom point to the top point. Only pitch is used."
                else "Aim from the left point to the right point. Only yaw is used.",
                style = MaterialTheme.typography.bodySmall,
                color = if (selected == TwoPointCalculator.AxisMode.HEIGHT_PITCH) NeonGreen else NeonCyan
            )
        }
    }
}

@Composable
private fun TwoPointAimCard(
    pointNumber: Int,
    title: String,
    hint: String,
    oledFeedback: String,
    rangeM: Float,
    pitchDeg: Float,
    rollDeg: Float,
    yawDeg: Float,
    rangeValid: Boolean,
    buttonText: String,
    buttonIcon: androidx.compose.ui.graphics.vector.ImageVector,
    onCapture: () -> Unit,
    onZeroYaw: (() -> Unit)? = null,
    onZeroLevel: (() -> Unit)? = null,
    onSaveToApp: (() -> Unit)? = null
) {
    val infiniteTransition = rememberInfiniteTransition(label = "arReticleTransition")
    val sonarRadius by infiniteTransition.animateFloat(
        initialValue = 16f,
        targetValue = 64f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sonarRadius"
    )
    val sonarAlpha by infiniteTransition.animateFloat(
        initialValue = 0.70f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sonarAlpha"
    )
    val targetPulse by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "targetPulse"
    )

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColor = if (rangeValid) NeonGreen.copy(alpha = 0.5f) else NeonCyan.copy(alpha = 0.4f)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(hint, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.70f))
                }
                GlassBadge(
                    text = "TARGET $pointNumber",
                    indicatorColor = if (pointNumber == 1) NeonGreen else NeonCyan
                )
            }

            // Live Telemetry HUD Box with Animated AR Reticle
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(135.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF07120E))
                    .border(1.dp, if (rangeValid) NeonGreen.copy(alpha = 0.4f) else Color(0x35FFFFFF), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                // Background Animated AR Crosshairs & Radiating Sonar Ring
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f

                    // 1. Radiating Sonar Pulse Wave
                    drawCircle(
                        color = (if (rangeValid) NeonGreen else NeonCyan).copy(alpha = sonarAlpha),
                        radius = sonarRadius,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.5f)
                    )

                    // 2. Holographic Target Outer Ring
                    drawCircle(
                        color = (if (rangeValid) NeonGreen else NeonCyan).copy(alpha = 0.35f),
                        radius = 28f * targetPulse,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                    )

                    // 3. Precision Crosshair Reticle Lines
                    val reticleLen = 22f
                    val reticleColor = if (rangeValid) NeonGreen.copy(alpha = 0.85f) else NeonCyan.copy(alpha = 0.65f)
                    drawLine(reticleColor, Offset(cx - reticleLen, cy), Offset(cx + reticleLen, cy), strokeWidth = 2f)
                    drawLine(reticleColor, Offset(cx, cy - reticleLen), Offset(cx, cy + reticleLen), strokeWidth = 2f)

                    // 4. Center Aiming Dot
                    drawCircle(
                        color = if (rangeValid) NeonGreen else NeonAmber,
                        radius = 3.5f,
                        center = Offset(cx, cy)
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("3-AXIS INCLINOMETER", fontSize = 8.sp, color = NeonCyan.copy(alpha = 0.8f), letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                String.format(Locale.US, "%+.1f°", pitchDeg),
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = NeonCyan
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                String.format(Locale.US, "R:%+.1f°", rollDeg),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = Color.White.copy(alpha = 0.70f),
                                modifier = Modifier.padding(bottom = 3.dp)
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Yaw: ${String.format(Locale.US, "%+.1f°", yawDeg)}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = NeonAmber
                            )
                            if (onZeroYaw != null) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "[Tare Yaw]",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = NeonCyan,
                                    modifier = Modifier.clickable { onZeroYaw() }
                                )
                            }
                            if (onZeroLevel != null) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "[Tare Level]",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SensorGreen,
                                    modifier = Modifier.clickable { onZeroLevel() }
                                )
                            }
                        }
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Text("LIDAR DISTANCE", fontSize = 9.sp, color = Color.White.copy(alpha = 0.65f), letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                if (rangeValid) String.format(Locale.US, "%.3f", rangeM)
                                else if (rangeM > 0f) String.format(Locale.US, "%.3f", rangeM)
                                else "—",
                                fontSize = 32.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = if (rangeValid) NeonGreen else Color.White
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("m", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.70f), modifier = Modifier.padding(bottom = 4.dp))
                        }
                        Text(
                            if (rangeValid) "● TARGET LOCKED" else "AIMING...",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (rangeValid) NeonGreen else NeonAmber
                        )
                    }
                }
            }

            // Action Buttons
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GlassButton(
                    text = buttonText,
                    icon = buttonIcon,
                    onClick = onCapture,
                    modifier = Modifier.fillMaxWidth(),
                    accentColor = if (pointNumber == 1) NeonGreen else NeonCyan
                )

                if (onSaveToApp != null) {
                    OutlinedButton(
                        onClick = onSaveToApp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = NeonGreen
                        ),
                        border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.5f))
                    ) {
                        Icon(Icons.Default.Save, null, modifier = Modifier.size(18.dp), tint = NeonGreen)
                        Spacer(Modifier.width(8.dp))
                        Text("Save Point $pointNumber to App Database", color = NeonGreen, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun PythagorasTriangleCanvas(hypotenuse: Float, horizontal: Float, altitude: Float) {
    Canvas(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        val w = size.width
        val h = size.height

        // Coordinates for right triangle
        // P1 at bottom-left, P_corner at bottom-right, P2 at top-right (if altitude positive) or bottom-right
        val startX = 40f
        val endX = w - 40f
        val bottomY = h - 25f
        val topY = 25f

        val p1 = Offset(startX, bottomY)
        val pCorner = Offset(endX, bottomY)
        val p2 = Offset(endX, topY)

        // Draw horizontal leg (Width / delta Dh)
        drawLine(
            color = NeonCyan,
            start = p1,
            end = pCorner,
            strokeWidth = 3.5f,
            cap = StrokeCap.Round
        )

        // Draw vertical leg (Height / delta Z)
        drawLine(
            color = NeonGreen,
            start = pCorner,
            end = p2,
            strokeWidth = 4f,
            cap = StrokeCap.Round
        )

        // Draw hypotenuse (3D Direct Space Vector)
        drawLine(
            color = NeonAmber,
            start = p1,
            end = p2,
            strokeWidth = 4f,
            cap = StrokeCap.Round
        )

        // Right angle symbol at corner
        val sq = 18f
        drawPath(
            path = Path().apply {
                moveTo(endX - sq, bottomY)
                lineTo(endX - sq, bottomY - sq)
                lineTo(endX, bottomY - sq)
            },
            color = Color.White.copy(alpha = 0.6f),
            style = Stroke(1.5f)
        )

        // Point 1 (Base Target) Glowing AR Beacon
        drawCircle(NeonCyan, 6f, p1)
        drawCircle(NeonCyan.copy(alpha = 0.35f), 14f, p1, style = Stroke(1.5f))

        // Point 2 (Top/Tip Target) Glowing AR Beacon
        drawCircle(NeonGreen, 6f, p2)
        drawCircle(NeonGreen.copy(alpha = 0.35f), 14f, p2, style = Stroke(1.5f))
    }
}

@Composable
private fun BreakdownRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun StepProgressRow(currentStep: Int, totalSteps: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(totalSteps) { idx ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(
                        if (idx <= currentStep) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant
                    )
            )
        }
    }
}
