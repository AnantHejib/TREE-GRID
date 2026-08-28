package com.treesurvey.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.treesurvey.app.R
import com.treesurvey.app.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun StartupSplashScreen(
    onEnterApp: () -> Unit
) {
    val context = LocalContext.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasCameraPermission = isGranted
    }

    // Auto-request permission on launch if not granted
    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var isLoading by remember { mutableStateOf(false) }
    var loadingText by remember { mutableStateOf("Initializing AR Engine...") }
    val scope = rememberCoroutineScope()

    // Glowing pulse animation for the logo
    val pulse = rememberInfiniteTransition(label = "splash_pulse")
    val glowScale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            tween(2000, easing = FastOutSlowInEasing),
            RepeatMode.Reverse
        ),
        label = "glowScale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDeep)
    ) {
        // Ambient background glow
        Box(
            modifier = Modifier
                .size(400.dp)
                .align(Alignment.Center)
                .blur(140.dp)
                .background(
                    Brush.radialGradient(
                        listOf(ForestTeal.copy(alpha = 0.25f), Color.Transparent)
                    ),
                    CircleShape
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(Modifier.height(20.dp))

            // Center Logo & Titles
            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 3D Product Emblem with halo
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(170.dp)
                            .scale(glowScale)
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    listOf(ForestTeal.copy(alpha = 0.3f), Color.Transparent)
                                )
                            )
                    )

                    Box(
                        modifier = Modifier
                            .size(130.dp)
                            .clip(CircleShape)
                            .background(BgSurface)
                            .border(3.dp, ForestTeal, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.logo_kinetics_treegrid),
                            contentDescription = "Kinetics TreeGrid Logo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                        )
                    }
                }

                Spacer(Modifier.height(32.dp))

                Text(
                    text = "KINETICS",
                    style = MaterialTheme.typography.displaySmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 5.sp
                )
                Text(
                    text = "TreeGrid",
                    style = MaterialTheme.typography.headlineMedium,
                    color = ForestTeal,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "Spatial AR Forestry & Precision Measurement Suite",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }

            // Bottom Actions & Permission Status
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Permission Status Chip
                Row(
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.medium)
                        .background(BgSurface)
                        .border(1.dp, if (hasCameraPermission) SensorGreen.copy(alpha = 0.5f) else SensorAmber.copy(alpha = 0.5f), MaterialTheme.shapes.medium)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (hasCameraPermission) Icons.Default.CheckCircle else Icons.Default.CameraAlt,
                        contentDescription = null,
                        tint = if (hasCameraPermission) SensorGreen else SensorAmber,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (hasCameraPermission) "Phone Camera Enabled" else "Camera Permission Required",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (hasCameraPermission) TextPrimary else SensorAmber
                    )
                }

                Spacer(Modifier.height(20.dp))

                // Loading State or Enter App Button
                if (isLoading) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().height(58.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(
                            color = ForestTeal,
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 3.dp
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = loadingText,
                            style = MaterialTheme.typography.labelMedium,
                            color = ForestTeal
                        )
                    }
                } else {
                    // Enter App Button
                    Button(
                        onClick = {
                            if (!hasCameraPermission) {
                                permissionLauncher.launch(Manifest.permission.CAMERA)
                            } else {
                                isLoading = true
                                scope.launch {
                                    loadingText = "Loading YOLO CV Models..."
                                    delay(800)
                                    loadingText = "Calibrating Sensors..."
                                    delay(700)
                                    loadingText = "Starting UI..."
                                    delay(500)
                                    onEnterApp()
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp),
                        shape = MaterialTheme.shapes.large,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ForestTeal,
                            contentColor = BgDeep
                        )
                    ) {
                        Text(
                            "Launch Kinetics TreeGrid",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Default.ArrowForward, contentDescription = null)
                    }
                }

                Spacer(Modifier.height(16.dp))

                Text(
                    text = "Version 2.0 · Kinetic Foundry",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextDisabled
                )
            }
        }
    }
}
