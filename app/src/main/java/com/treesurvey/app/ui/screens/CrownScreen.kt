package com.treesurvey.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.treesurvey.app.network.ConnectionManager
import com.treesurvey.app.ui.theme.SensorAmber
import com.treesurvey.app.ui.theme.SensorGreen
import com.treesurvey.app.ui.viewmodels.CrownStep
import com.treesurvey.app.ui.viewmodels.CrownViewModel

@Composable
fun CrownScreen(
    viewModel: CrownViewModel,
    onAccept: () -> Unit,
    onBack: () -> Unit
) {
    val wizardState by viewModel.wizardState.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val context = LocalContext.current
    val handshake by ConnectionManager.getInstance(context).handshake.collectAsState()

    // Accumulated yaw for right edge sweep
    var accumulatedYaw by remember { mutableStateOf(0f) }

    // Simulate yaw accumulation from gyro in demo mode
    LaunchedEffect(wizardState.step) {
        if (wizardState.step == CrownStep.SET_RIGHT) {
            accumulatedYaw = 0f
        }
    }
    LaunchedEffect(telemetry, wizardState.step) {
        if (wizardState.step == CrownStep.SET_RIGHT) {
            accumulatedYaw += telemetry.yawRateDegPerSec * 0.05f // 20 Hz integration
        }
    }

    Scaffold(
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Crown Width") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Step indicator
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(3) { i ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (i <= wizardState.step.ordinal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(if (i == wizardState.step.ordinal) 12.dp else 8.dp)
                    ) {}
                }
            }
            Spacer(Modifier.height(32.dp))

            when (wizardState.step) {
                CrownStep.LOCK_DISTANCE -> {
                    Icon(Icons.Default.Straighten, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(16.dp))
                    Text("Step 1: Lock Distance", style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("Aim at trunk and press Capture to lock horizontal distance", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(32.dp))
                    TelemetryCard("Range: ${String.format("%.2f", telemetry.rangeM)} m  ·  Pitch: ${String.format("%.1f", telemetry.pitchDeg)}°", telemetry.rangeValid)
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = { viewModel.lockDistance() }, enabled = telemetry.rangeValid, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Icon(Icons.Default.Camera, null); Spacer(Modifier.width(8.dp)); Text("Lock Distance")
                    }
                }
                CrownStep.SET_LEFT -> {
                    Icon(Icons.Default.ArrowBack, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(16.dp))
                    Text("Step 2: Left Edge", style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("Aim at left crown edge and press Set Left", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(32.dp))
                    TelemetryCard("Distance locked: ${String.format("%.2f", wizardState.lockedDistanceM ?: 0f)} m", true)
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = { viewModel.setLeft() }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Icon(Icons.Default.ArrowBack, null); Spacer(Modifier.width(8.dp)); Text("Set Left Edge")
                    }
                }
                CrownStep.SET_RIGHT -> {
                    Icon(Icons.Default.ArrowForward, null, Modifier.size(56.dp), tint = SensorAmber)
                    Spacer(Modifier.height(16.dp))
                    Text("Step 3: Right Edge", style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("Sweep to right crown edge and press Set Right", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(32.dp))
                    TelemetryCard("Yaw sweep: ${String.format("%.1f", accumulatedYaw)}°", true)
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = { viewModel.setRight(accumulatedYaw.coerceAtLeast(5f)) },
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SensorGreen)
                    ) {
                        Icon(Icons.Default.ArrowForward, null); Spacer(Modifier.width(8.dp)); Text("Set Right Edge")
                    }
                }
                CrownStep.RESULT -> {
                    val r = wizardState.result
                    if (r != null) {
                        Text(String.format("%.1f m", r.crownWidthM), style = MaterialTheme.typography.displayLarge, color = MaterialTheme.colorScheme.primary)
                        Text("Crown Width", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(24.dp))
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                ResultRow("Distance", "${String.format("%.2f", r.distanceM)} m")
                                HorizontalDivider()
                                ResultRow("Left Angle", "${String.format("%.1f", r.leftAngleDeg)}°")
                                HorizontalDivider()
                                ResultRow("Right Angle", "${String.format("%.1f", r.rightAngleDeg)}°")
                                HorizontalDivider()
                                ResultRow("Angular Span", "${String.format("%.1f", r.rightAngleDeg - r.leftAngleDeg)}°")
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = { viewModel.retake() }, modifier = Modifier.weight(1f).height(56.dp)) {
                                Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Retake")
                            }
                            Button(
                                onClick = {
                                    viewModel.accept(handshake?.deviceSerial ?: "DEMO", handshake?.calibration?.calibrationId ?: "DEMO",
                                        handshake?.firmwareVersion ?: "0.0.0", onSaved = onAccept)
                                },
                                modifier = Modifier.weight(1f).height(56.dp)
                            ) {
                                Icon(Icons.Default.Check, null); Spacer(Modifier.width(8.dp)); Text("Accept")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryCard(text: String, good: Boolean) {
    Card(Modifier.fillMaxWidth()) {
        Text(
            text, Modifier.padding(20.dp),
            style = MaterialTheme.typography.titleMedium,
            color = if (good) SensorGreen else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ResultRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}
