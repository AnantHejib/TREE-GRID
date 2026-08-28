package com.treesurvey.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.CalibrationStep
import com.treesurvey.app.ui.viewmodels.CalibrationViewModel

@Composable
fun CalibrationScreen(
    viewModel: CalibrationViewModel,
    onBack: () -> Unit
) {
    val currentStep by viewModel.currentStep.collectAsState()
    val calId by viewModel.calibrationId.collectAsState()
    val fx by viewModel.fx.collectAsState()
    val k1 by viewModel.k1.collectAsState()
    val k2 by viewModel.k2.collectAsState()
    val boresightX by viewModel.boresightX.collectAsState()
    val boresightY by viewModel.boresightY.collectAsState()
    val imuOffset by viewModel.imuOffsetDeg.collectAsState()
    val rangeOffset by viewModel.rangeOffsetM.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val savedSuccess by viewModel.savedSuccess.collectAsState()

    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDeep)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // ── Top App Bar ────────────────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(BgSurface)
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = TextPrimary
                )
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    text = "System Calibration",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Profile: $calId",
                    style = MaterialTheme.typography.labelSmall,
                    color = ForestTeal
                )
            }
        }

        // ── Step Progress Indicator ────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CalibrationStep.entries.forEachIndexed { index, step ->
                val isCompleted = index < currentStep.ordinal
                val isCurrent = index == currentStep.ordinal
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(
                            when {
                                isCurrent -> ForestTeal
                                isCompleted -> SensorGreen
                                else -> OutlineSoft
                            }
                        )
                )
            }
        }

        // Step Title Tag
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = currentStep.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = currentStep.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            Text(
                text = "${currentStep.ordinal + 1}/${CalibrationStep.entries.size}",
                style = MaterialTheme.typography.labelLarge,
                color = ForestTeal,
                fontWeight = FontWeight.Bold
            )
        }

        Divider(color = OutlineSoft, thickness = 1.dp)

        // ── Step Content ───────────────────────────────────────────────────────
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(scrollState)
                .padding(16.dp)
        ) {
            // Preset Buttons Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PresetChip("📱 Phone AR", onClick = { viewModel.loadPreset("PHONE_AR") })
                PresetChip("🌲 TreePod 5MP", onClick = { viewModel.loadPreset("TREEPOD_5MP") })
                PresetChip("🔭 Precision Zoom", onClick = { viewModel.loadPreset("PRECISION_ZOOM") })
            }

            Spacer(Modifier.height(16.dp))

            when (currentStep) {
                CalibrationStep.CAMERA_INTRINSICS -> {
                    CameraIntrinsicsStep(
                        fx = fx,
                        k1 = k1,
                        k2 = k2,
                        onFxChange = { viewModel.updateFx(it) },
                        onK1Change = { viewModel.updateK1(it) },
                        onK2Change = { viewModel.updateK2(it) }
                    )
                }
                CalibrationStep.LASER_BORESIGHT -> {
                    LaserBoresightStep(
                        boresightX = boresightX,
                        boresightY = boresightY,
                        onBoresightChange = { bx, by -> viewModel.updateBoresight(bx, by) }
                    )
                }
                CalibrationStep.IMU_HORIZON -> {
                    ImuHorizonStep(
                        imuOffset = imuOffset,
                        currentPitch = telemetry.pitchDeg,
                        currentRoll = telemetry.rollDeg,
                        onOffsetChange = { viewModel.updateImuOffset(it) },
                        onZeroCurrent = { viewModel.zeroImuFromCurrent() }
                    )
                }
                CalibrationStep.RANGEFINDER -> {
                    RangefinderStep(
                        rangeOffset = rangeOffset,
                        currentRawRange = telemetry.rangeM,
                        onOffsetChange = { viewModel.updateRangeOffset(it) }
                    )
                }
                CalibrationStep.VERIFY_SUMMARY -> {
                    SummaryStep(
                        calId = calId,
                        fx = fx,
                        k1 = k1,
                        boresightX = boresightX,
                        boresightY = boresightY,
                        imuOffset = imuOffset,
                        savedSuccess = savedSuccess,
                        onApply = { viewModel.saveAndApplyCalibration() }
                    )
                }
            }
        }

        // ── Bottom Navigation Buttons ──────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(BgSurface)
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (currentStep.ordinal > 0) {
                OutlinedButton(
                    onClick = { viewModel.prevStep() },
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = MaterialTheme.shapes.large,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                    border = androidx.compose.foundation.BorderStroke(1.dp, OutlineBright)
                ) {
                    Text("Previous")
                }
            }

            if (currentStep != CalibrationStep.VERIFY_SUMMARY) {
                Button(
                    onClick = { viewModel.nextStep() },
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = MaterialTheme.shapes.large,
                    colors = ButtonDefaults.buttonColors(containerColor = ForestTeal, contentColor = BgDeep)
                ) {
                    Text("Next Step", fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = {
                        viewModel.saveAndApplyCalibration()
                        onBack()
                    },
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = MaterialTheme.shapes.large,
                    colors = ButtonDefaults.buttonColors(containerColor = SensorGreen, contentColor = BgDeep)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Finish Calibration", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun PresetChip(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .background(BgSurface)
            .border(1.dp, OutlineSoft, MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = ForestTeal)
    }
}

// ── STEP 1: Camera Intrinsics ─────────────────────────────────────────────────
@Composable
private fun CameraIntrinsicsStep(
    fx: Float,
    k1: Float,
    k2: Float,
    onFxChange: (Float) -> Unit,
    onK1Change: (Float) -> Unit,
    onK2Change: (Float) -> Unit
) {
    Column {
        // Optical Grid Distortion Simulator Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
                .clip(MaterialTheme.shapes.large)
                .background(BgSurface)
                .border(1.dp, OutlineSoft, MaterialTheme.shapes.large)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val gridLines = 8

                // Draw barrel/pincushion distorted grid
                for (i in -gridLines..gridLines) {
                    val step = (size.width / (gridLines * 2f)) * i
                    val x = cx + step
                    val distRatio = (step / (size.width / 2f))
                    val bend = k1 * 30f * (distRatio * distRatio)

                    drawLine(
                        color = ForestTeal.copy(alpha = 0.35f),
                        start = Offset(x, 0f),
                        end = Offset(x + bend, size.height),
                        strokeWidth = 1.5f
                    )
                }
                for (j in -gridLines..gridLines) {
                    val step = (size.height / (gridLines * 2f)) * j
                    val y = cy + step
                    val distRatio = (step / (size.height / 2f))
                    val bend = k1 * 30f * (distRatio * distRatio)

                    drawLine(
                        color = ForestTeal.copy(alpha = 0.35f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y + bend),
                        strokeWidth = 1.5f
                    )
                }

                // Center optical axis
                drawCircle(color = AccentAmber, radius = 6f, center = Offset(cx, cy))
            }
            Text(
                "Optical Distortion Simulator",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                modifier = Modifier.padding(10.dp)
            )
        }

        Spacer(Modifier.height(16.dp))

        Text("Focal Length (fx / fy): ${fx.toInt()} px", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
        Slider(
            value = fx,
            onValueChange = onFxChange,
            valueRange = 800f..5000f,
            colors = SliderDefaults.colors(thumbColor = ForestTeal, activeTrackColor = ForestTeal)
        )

        Spacer(Modifier.height(8.dp))

        Text("Radial Barrel Distortion (k1): ${String.format("%.3f", k1)}", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
        Slider(
            value = k1,
            onValueChange = onK1Change,
            valueRange = -0.30f..0.30f,
            colors = SliderDefaults.colors(thumbColor = AccentBlue, activeTrackColor = AccentBlue)
        )
    }
}

// ── STEP 2: Laser Boresight ───────────────────────────────────────────────────
@Composable
private fun LaserBoresightStep(
    boresightX: Float,
    boresightY: Float,
    onBoresightChange: (Float, Float) -> Unit
) {
    Column {
        Text(
            "Drag the red laser dot onto the center of the calibrated target:",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
        Spacer(Modifier.height(12.dp))

        var dragOffset by remember { mutableStateOf(Offset(200f, 100f)) }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp)
                .clip(MaterialTheme.shapes.large)
                .background(BgSurface)
                .border(1.dp, OutlineSoft, MaterialTheme.shapes.large)
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        dragOffset = Offset(
                            (dragOffset.x + dragAmount.x).coerceIn(40f, size.width.toFloat() - 40f),
                            (dragOffset.y + dragAmount.y).coerceIn(40f, size.height.toFloat() - 40f)
                        )
                        val bx = (dragOffset.x / size.width.toFloat()) * 2592f
                        val by = (dragOffset.y / size.height.toFloat()) * 1944f
                        onBoresightChange(bx, by)
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f

                // Target rings
                drawCircle(color = OutlineBright, radius = 80f, center = Offset(cx, cy), style = Stroke(2f))
                drawCircle(color = OutlineBright, radius = 50f, center = Offset(cx, cy), style = Stroke(2f))
                drawCircle(color = ForestTeal, radius = 20f, center = Offset(cx, cy), style = Stroke(2.5f))

                // Target Crosshair
                drawLine(color = ForestTeal, start = Offset(cx - 100f, cy), end = Offset(cx + 100f, cy), strokeWidth = 2f)
                drawLine(color = ForestTeal, start = Offset(cx, cy - 100f), end = Offset(cx, cy + 100f), strokeWidth = 2f)

                // Laser Red Dot
                drawCircle(color = SensorRed, radius = 10f, center = dragOffset)
                drawCircle(color = Color.White, radius = 4f, center = dragOffset)
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Boresight X: ${boresightX.toInt()} px", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
            Text("Boresight Y: ${boresightY.toInt()} px", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
        }
    }
}

// ── STEP 3: IMU Horizon Level ─────────────────────────────────────────────────
@Composable
private fun ImuHorizonStep(
    imuOffset: Float,
    currentPitch: Float,
    currentRoll: Float,
    onOffsetChange: (Float) -> Unit,
    onZeroCurrent: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        // Spirit Bubble Level Canvas
        Box(
            modifier = Modifier
                .size(200.dp)
                .clip(CircleShape)
                .background(BgSurface)
                .border(2.dp, ForestTeal, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                // Center target
                drawCircle(color = OutlineBright, radius = 25f, center = center, style = Stroke(2f))

                // Bubble position based on pitch/roll
                val bx = center.x + (currentRoll * 3.5f).coerceIn(-70f, 70f)
                val by = center.y + ((currentPitch - imuOffset) * 3.5f).coerceIn(-70f, 70f)

                drawCircle(color = SensorGreen.copy(alpha = 0.8f), radius = 18f, center = Offset(bx, by))
                drawCircle(color = Color.White, radius = 6f, center = Offset(bx, by))
            }
        }

        Spacer(Modifier.height(16.dp))

        Text("Current Pod Pitch: ${String.format("%.2f", currentPitch)}°", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Text("IMU Zero Offset: ${String.format("%.2f", imuOffset)}°", style = MaterialTheme.typography.labelMedium, color = ForestTeal)

        Spacer(Modifier.height(12.dp))

        Button(
            onClick = onZeroCurrent,
            shape = MaterialTheme.shapes.large,
            colors = ButtonDefaults.buttonColors(containerColor = AccentAmber, contentColor = BgDeep)
        ) {
            Icon(Icons.Default.GpsFixed, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Zero Horizon at Current Position", fontWeight = FontWeight.Bold)
        }
    }
}

// ── STEP 4: Rangefinder ───────────────────────────────────────────────────────
@Composable
private fun RangefinderStep(
    rangeOffset: Float,
    currentRawRange: Float,
    onOffsetChange: (Float) -> Unit
) {
    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(BgSurface)
                .padding(18.dp)
        ) {
            Column {
                Text("CURRENT SENSOR READING", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Text(
                    "${String.format("%.3f", if (currentRawRange.isNaN()) 4.200f else currentRawRange)} m",
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    color = ForestTeal
                )
                Spacer(Modifier.height(6.dp))
                Text("Offset Adjustment: ${String.format("%+.3f", rangeOffset)} m", style = MaterialTheme.typography.labelMedium, color = AccentAmber)
            }
        }

        Spacer(Modifier.height(16.dp))

        Text("Distance Calibration Offset", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
        Slider(
            value = rangeOffset,
            onValueChange = onOffsetChange,
            valueRange = -0.50f..0.50f,
            colors = SliderDefaults.colors(thumbColor = ForestTeal, activeTrackColor = ForestTeal)
        )
    }
}

// ── STEP 5: Summary & Profile Apply ──────────────────────────────────────────
@Composable
private fun SummaryStep(
    calId: String,
    fx: Float,
    k1: Float,
    boresightX: Float,
    boresightY: Float,
    imuOffset: Float,
    savedSuccess: Boolean,
    onApply: () -> Unit
) {
    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(BgSurface)
                .border(1.dp, ForestTeal, MaterialTheme.shapes.large)
                .padding(16.dp)
        ) {
            Column {
                Text("CALIBRATION PROFILE SPECIFICATION", style = MaterialTheme.typography.labelSmall, color = ForestTeal, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                ParamRow("Profile ID", calId)
                ParamRow("Focal Length (fx/fy)", "${fx.toInt()} px")
                ParamRow("Radial Distortion (k1)", String.format("%.3f", k1))
                ParamRow("Boresight Center", "(${boresightX.toInt()}, ${boresightY.toInt()}) px")
                ParamRow("IMU Pitch Offset", "${String.format("%.2f", imuOffset)}°")
            }
        }

        Spacer(Modifier.height(16.dp))

        AnimatedVisibility(visible = savedSuccess) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(SensorGreen)
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Calibration Profile Active in Runtime!", color = BgDeep, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ParamRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Text(value, style = MaterialTheme.typography.bodySmall, color = TextPrimary, fontWeight = FontWeight.Bold)
    }
}
