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
import com.treesurvey.app.ui.theme.SensorGreen
import com.treesurvey.app.ui.viewmodels.HeightStep
import com.treesurvey.app.ui.viewmodels.HeightViewModel

@Composable
fun HeightScreen(
    viewModel: HeightViewModel,
    onAccept: () -> Unit,
    onBack: () -> Unit
) {
    val wizardState by viewModel.wizardState.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val context = LocalContext.current
    val handshake by ConnectionManager.getInstance(context).handshake.collectAsState()

    Scaffold(
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Tree Height") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Step indicator
            StepIndicator(currentStep = wizardState.step.ordinal, totalSteps = 3)
            Spacer(Modifier.height(32.dp))

            when (wizardState.step) {
                HeightStep.LOCK_RANGE -> {
                    WizardStep(
                        stepNumber = 1,
                        title = "Step 1: Lock Range",
                        hint = "Aim at a clear trunk point and press Capture",
                        icon = Icons.Default.Straighten,
                        liveTelemetry = "Range: ${String.format("%.2f", telemetry.rangeM)} m  ·  Pitch: ${String.format("%.1f", telemetry.pitchDeg)}°",
                        isReady = telemetry.rangeValid,
                        buttonLabel = "Capture Range",
                        onCapture = { viewModel.captureRange() }
                    )
                }
                HeightStep.AIM_BASE -> {
                    WizardStep(
                        stepNumber = 2,
                        title = "Step 2: Base Angle",
                        hint = "Aim at the tree base and press Capture",
                        icon = Icons.Default.ArrowDownward,
                        liveTelemetry = "Pitch: ${String.format("%.1f", telemetry.pitchDeg)}°  ·  Locked range: ${String.format("%.2f", wizardState.lockedRangeM ?: 0f)} m",
                        isReady = true,
                        buttonLabel = "Capture Base",
                        onCapture = { viewModel.captureBase() }
                    )
                }
                HeightStep.AIM_TOP -> {
                    WizardStep(
                        stepNumber = 3,
                        title = "Step 3: Top Angle",
                        hint = "Aim at the highest visible top and press Capture",
                        icon = Icons.Default.ArrowUpward,
                        liveTelemetry = "Pitch: ${String.format("%.1f", telemetry.pitchDeg)}°  ·  Base: ${String.format("%.1f", wizardState.baseAngleDeg ?: 0f)}°",
                        isReady = true,
                        buttonLabel = "Capture Top",
                        onCapture = { viewModel.captureTop() }
                    )
                }
                HeightStep.RESULT -> {
                    val r = wizardState.result
                    if (r != null) {
                        Spacer(Modifier.height(24.dp))
                        Text(
                            String.format("%.1f m", r.heightM),
                            style = MaterialTheme.typography.displayLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text("Tree Height", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(24.dp))
                        ResultTable(
                            listOf(
                                "Horizontal Range" to "${String.format("%.2f", r.horizontalRangeM)} m",
                                "Base Angle" to "${String.format("%.1f", r.baseAngleDeg)}°",
                                "Top Angle" to "${String.format("%.1f", r.topAngleDeg)}°"
                            )
                        )
                        Spacer(Modifier.weight(1f))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = { viewModel.retake(); }, modifier = Modifier.weight(1f).height(56.dp)) {
                                Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Retake")
                            }
                            Button(
                                onClick = {
                                    viewModel.accept(
                                        handshake?.deviceSerial ?: "DEMO",
                                        handshake?.calibration?.calibrationId ?: "DEMO",
                                        handshake?.firmwareVersion ?: "0.0.0",
                                        onSaved = onAccept
                                    )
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
private fun WizardStep(
    stepNumber: Int,
    title: String,
    hint: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    liveTelemetry: String,
    isReady: Boolean,
    buttonLabel: String,
    onCapture: () -> Unit
) {
    Icon(icon, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(16.dp))
    Text(title, style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(8.dp))
    Text(hint, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(32.dp))

    Card(modifier = Modifier.fillMaxWidth()) {
        Text(
            liveTelemetry,
            modifier = Modifier.padding(20.dp),
            style = MaterialTheme.typography.titleMedium,
            color = if (isReady) SensorGreen else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Spacer(Modifier.height(32.dp))
    Button(
        onClick = onCapture,
        enabled = isReady,
        modifier = Modifier.fillMaxWidth().height(60.dp)
    ) {
        Icon(Icons.Default.Camera, null)
        Spacer(Modifier.width(8.dp))
        Text(buttonLabel, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun StepIndicator(currentStep: Int, totalSteps: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(totalSteps) { i ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = if (i <= currentStep) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(if (i == currentStep) 12.dp else 8.dp)
            ) {}
        }
    }
}

@Composable
private fun ResultTable(rows: List<Pair<String, String>>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            rows.forEachIndexed { idx, (label, value) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value, style = MaterialTheme.typography.titleMedium)
                }
                if (idx < rows.size - 1) HorizontalDivider(Modifier.padding(vertical = 8.dp))
            }
        }
    }
}
