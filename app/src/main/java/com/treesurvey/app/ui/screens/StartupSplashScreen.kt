package com.treesurvey.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Park
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.treesurvey.app.domain.SurveyLocationTracker
import com.treesurvey.app.ui.theme.SensorAmber
import com.treesurvey.app.ui.theme.SensorGreen

@Composable
fun StartupSplashScreen(onConnectPod: () -> Unit, onContinueWithPhone: () -> Unit) {
    val context = LocalContext.current

    var hasLocationPermission by remember {
        mutableStateOf(SurveyLocationTracker.hasPermission(context))
    }
    var isGpsEnabled by remember {
        mutableStateOf(SurveyLocationTracker.isGpsEnabled(context))
    }
    var showGpsDialog by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        hasLocationPermission = granted
        if (granted) {
            SurveyLocationTracker.start(context)
            if (!SurveyLocationTracker.isGpsEnabled(context)) {
                showGpsDialog = true
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!hasLocationPermission) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        } else {
            SurveyLocationTracker.start(context)
            if (!SurveyLocationTracker.isGpsEnabled(context)) {
                showGpsDialog = true
            }
        }
    }

    // Refresh GPS status when screen is viewed
    LaunchedEffect(hasLocationPermission) {
        if (hasLocationPermission) {
            isGpsEnabled = SurveyLocationTracker.isGpsEnabled(context)
            SurveyLocationTracker.start(context)
        }
    }

    fun proceed(action: () -> Unit) {
        if (!hasLocationPermission) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
            return
        }
        if (!SurveyLocationTracker.isGpsEnabled(context)) {
            showGpsDialog = true
            return
        }
        SurveyLocationTracker.start(context)
        action()
    }

    if (showGpsDialog) {
        AlertDialog(
            onDismissRequest = { showGpsDialog = false },
            icon = { Icon(Icons.Default.LocationOn, contentDescription = null, tint = SensorAmber, modifier = Modifier.size(32.dp)) },
            title = { Text("Turn On Location (GPS)", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "TreeGrid requires your device location to automatically tag and save your coordinates whenever a tree is measured.\n\nPlease enable Location in Settings to continue.",
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showGpsDialog = false
                        SurveyLocationTracker.openLocationSettings(context)
                    }
                ) {
                    Text("Turn On Location")
                }
            },
            dismissButton = {
                TextButton(onClick = { showGpsDialog = false }) {
                    Text("Later")
                }
            }
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.95f),
                        MaterialTheme.colorScheme.background
                    )
                )
            )
            .safeDrawingPadding()
            .padding(24.dp)
    ) {
        Column(
            Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.16f)
            ) {
                Icon(
                    Icons.Default.Park,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(22.dp)
                        .size(54.dp),
                    tint = MaterialTheme.colorScheme.onPrimary
                )
            }
            Text(
                "TreeGrid",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onPrimary
            )
            Text(
                "Measure. Locate. Protect.",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.82f)
            )

            // Location Status Pill
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.2f),
                modifier = Modifier.padding(vertical = 4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(
                        Icons.Default.LocationOn,
                        contentDescription = null,
                        tint = if (hasLocationPermission && isGpsEnabled) SensorGreen else SensorAmber,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = when {
                            !hasLocationPermission -> "Location Permission Needed"
                            !isGpsEnabled -> "GPS is Turned Off"
                            else -> "GPS Ready for Auto-Tagging"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }

            Spacer(Modifier.height(20.dp))

            Button(
                onClick = { proceed(onConnectPod) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.primary
                )
            ) {
                Icon(Icons.Default.Sensors, null)
                Spacer(Modifier.width(10.dp))
                Text("Connect TreePod")
            }

            OutlinedButton(
                onClick = { proceed(onContinueWithPhone) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onPrimary)
            ) {
                Text("Continue with phone")
            }

            Text(
                "TreePod uses a local ESP32 Wi-Fi connection. Your GPS location will be attached to every tree measurement automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.72f),
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }
    }
}
