package com.treesurvey.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Park
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp

@Composable
fun StartupSplashScreen(onConnectPod: () -> Unit, onContinueWithPhone: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
        MaterialTheme.colorScheme.primary.copy(alpha = 0.95f), MaterialTheme.colorScheme.background
    ))).safeDrawingPadding().padding(24.dp)) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.16f)) {
                Icon(Icons.Default.Park, null, Modifier.padding(22.dp).size(54.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
            Text("TreeGrid", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onPrimary)
            Text("Measure. Locate. Protect.", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.82f))
            Spacer(Modifier.height(32.dp))
            Button(onClick = onConnectPod, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.primary)) {
                Icon(Icons.Default.Sensors, null); Spacer(Modifier.width(10.dp)); Text("Connect TreePod")
            }
            OutlinedButton(onClick = onContinueWithPhone, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onPrimary)) {
                Text("Continue with phone")
            }
            Text("TreePod uses a local ESP32 Wi-Fi connection. You can connect it later from the Survey screen.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.72f))
        }
    }
}
