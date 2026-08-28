package com.treesurvey.app.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.treesurvey.app.domain.model.CheckStatus
import com.treesurvey.app.domain.model.PreflightResult
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.DeviceCheckViewModel

@Composable
fun DeviceCheckScreen(
    viewModel: DeviceCheckViewModel,
    onReady: () -> Unit,
    onFailed: () -> Unit
) {
    val preflight by viewModel.preflight.collectAsState()
    val done      by viewModel.done.collectAsState()

    LaunchedEffect(done, preflight) {
        if (done) {
            if (preflight.allPassed) onReady() else {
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
        // Top glow blob
        Box(
            modifier = Modifier
                .size(260.dp)
                .align(Alignment.TopCenter)
                .offset(y = (-60).dp)
                .background(
                    Brush.radialGradient(listOf(ForestTeal.copy(alpha = 0.1f), Color.Transparent)),
                    CircleShape
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Header icon
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(listOf(ForestTeal, SensorBlue))
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Sensors,
                    contentDescription = null,
                    tint     = BgDeep,
                    modifier = Modifier.size(36.dp)
                )
            }

            Spacer(Modifier.height(20.dp))

            Text(
                "Checking Sensor Pod",
                style = MaterialTheme.typography.headlineMedium,
                color = TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Running preflight checks…",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )

            Spacer(Modifier.height(36.dp))

            // Check rows inside a card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .background(BgSurface)
                    .border(1.dp, OutlineSoft, MaterialTheme.shapes.large)
                    .padding(vertical = 8.dp)
            ) {
                Column {
                    CheckRow("External Camera",  Icons.Default.CameraAlt,  preflight.camera,      isLast = false)
                    CheckRow("Rangefinder",       Icons.Default.Straighten, preflight.rangefinder, isLast = false)
                    CheckRow("IMU / Motion",      Icons.Default.Speed,      preflight.imu,         isLast = false)
                    CheckRow("Calibration",       Icons.Default.Tune,       preflight.calibration, isLast = false)
                    CheckRow("Battery",           Icons.Default.BatteryFull, preflight.battery,    isLast = true)
                }
            }

            Spacer(Modifier.height(28.dp))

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
        }
    }
}

@Composable
private fun CheckRow(label: String, icon: ImageVector, status: CheckStatus, isLast: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Coloured icon pill
        val iconTint = when (status) {
            CheckStatus.PASS    -> SensorGreen
            CheckStatus.FAIL    -> SensorRed
            CheckStatus.CHECKING -> SensorAmber
            CheckStatus.PENDING -> TextSecondary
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
