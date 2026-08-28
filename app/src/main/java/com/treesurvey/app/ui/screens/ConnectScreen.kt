package com.treesurvey.app.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.treesurvey.app.R
import com.treesurvey.app.domain.model.AppState
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.ConnectViewModel

@Composable
fun ConnectScreen(
    viewModel: ConnectViewModel,
    onConnected: () -> Unit
) {
    val appState    by viewModel.appState.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    var ssidInput   by remember { mutableStateOf("") }
    var showSsidField by remember { mutableStateOf(false) }

    LaunchedEffect(appState) {
        if (appState == AppState.CHECKING) onConnected()
    }

    // Pulsing halo animation for the logo ring
    val pulse = rememberInfiniteTransition(label = "pulse")
    val haloScale by pulse.animateFloat(
        initialValue = 1f, targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            tween(1800, easing = FastOutSlowInEasing),
            RepeatMode.Reverse
        ),
        label = "halo"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDeep)
    ) {
        // ── Ambient glow blobs ──────────────────────────────────────────
        Box(
            modifier = Modifier
                .size(360.dp)
                .offset(x = (-80).dp, y = (-60).dp)
                .blur(120.dp)
                .background(
                    Brush.radialGradient(listOf(ForestTeal.copy(alpha = 0.18f), Color.Transparent)),
                    CircleShape
                )
        )
        Box(
            modifier = Modifier
                .size(280.dp)
                .align(Alignment.BottomEnd)
                .offset(x = 60.dp, y = 60.dp)
                .blur(100.dp)
                .background(
                    Brush.radialGradient(listOf(SensorBlue.copy(alpha = 0.12f), Color.Transparent)),
                    CircleShape
                )
        )

        // ── Top Theme Switcher Bar ──────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(16.dp),
            horizontalArrangement = Arrangement.End
        ) {
            IconButton(
                onClick = { ThemeState.toggleTheme() },
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(BgSurface)
                    .border(1.dp, OutlineSoft, CircleShape)
            ) {
                Icon(
                    imageVector = if (ThemeState.isDarkMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                    contentDescription = "Toggle Light/Dark Theme",
                    tint = if (ThemeState.isDarkMode) SensorAmber else ForestTeal
                )
            }
        }

        // ── Main content ────────────────────────────────────────────────
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {

            // Logo ring with pulse + Kinetics TreeGrid Emblem
            Box(contentAlignment = Alignment.Center) {
                // Outer halo ring
                Box(
                    modifier = Modifier
                        .size(140.dp)
                        .scale(haloScale)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(ForestTeal.copy(alpha = 0.25f), Color.Transparent)
                            )
                        )
                )
                // 3D Kinetics TreeGrid Logo image container
                Box(
                    modifier = Modifier
                        .size(100.dp)
                        .clip(CircleShape)
                        .background(BgSurface)
                        .border(2.5.dp, ForestTeal, CircleShape),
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

            Spacer(Modifier.height(24.dp))

            // Brand Titles
            Text(
                text = "KINETICS",
                style = MaterialTheme.typography.displaySmall,
                color = TextPrimary,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 4.sp
            )
            Text(
                text = "TreeGrid",
                style = MaterialTheme.typography.titleLarge,
                color = ForestTeal,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Spatial Forestry & Sensor Survey Platform",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )

            Spacer(Modifier.height(36.dp))

            // ── Error Banner ─────────────────────────────────────────────
            if (errorMessage != null) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = errorMessage ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            // ── Action Buttons ───────────────────────────────────────────
            val isConnecting = appState == AppState.CONNECTING

            if (isConnecting) {
                CircularProgressIndicator(
                    color = ForestTeal,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "Connecting to Sensor Pod…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            } else {
                // Demo Mode Button (Primary)
                Button(
                    onClick = { viewModel.connectDemo() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    shape = MaterialTheme.shapes.large,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ForestTeal,
                        contentColor = BgDeep
                    )
                ) {
                    Icon(Icons.Default.Science, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Launch Demo Mode", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                }

                Spacer(Modifier.height(14.dp))

                // Wi-Fi SSID button
                OutlinedButton(
                    onClick = { showSsidField = !showSsidField },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    shape = MaterialTheme.shapes.large,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ForestTeal),
                    border = androidx.compose.foundation.BorderStroke(1.5.dp, OutlineBright)
                ) {
                    Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Connect via Wi-Fi Pod", style = MaterialTheme.typography.labelLarge)
                }

                // Expandable SSID field
                if (showSsidField) {
                    Spacer(Modifier.height(16.dp))
                    OutlinedTextField(
                        value = ssidInput,
                        onValueChange = { ssidInput = it },
                        label = { Text("TreePod SSID (e.g. TREEPOD-A3F2)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor   = ForestTeal,
                            unfocusedBorderColor = OutlineBright,
                            focusedLabelColor    = ForestTeal,
                            unfocusedLabelColor  = TextSecondary,
                            focusedTextColor     = TextPrimary,
                            unfocusedTextColor   = TextPrimary,
                            cursorColor          = ForestTeal
                        )
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { viewModel.connectToSsid(ssidInput) },
                        enabled = ssidInput.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = MaterialTheme.shapes.medium,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AccentBlue,
                            contentColor   = BgDeep
                        )
                    ) {
                        Text("Connect", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            Spacer(Modifier.height(32.dp))

            // Version footer
            Text(
                text = "Kinetics TreeGrid V2.0 · Spatial Engine",
                style = MaterialTheme.typography.labelSmall,
                color = TextDisabled
            )
        }
    }
}
