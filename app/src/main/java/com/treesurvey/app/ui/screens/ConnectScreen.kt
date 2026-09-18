package com.treesurvey.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.treesurvey.app.domain.SurveyLocationTracker
import com.treesurvey.app.domain.model.AppState
import com.treesurvey.app.ui.components.*
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.ConnectViewModel

@Composable
fun ConnectScreen(
    viewModel: ConnectViewModel,
    onConnected: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val state by viewModel.appState.collectAsState()
    val error by viewModel.errorMessage.collectAsState()
    var ssid by remember { mutableStateOf("Treepod_V3") }

    val hasLocationPermission = remember { SurveyLocationTracker.hasPermission(context) }
    var isGpsEnabled by remember { mutableStateOf(SurveyLocationTracker.isGpsEnabled(context)) }

    LaunchedEffect(Unit) {
        if (hasLocationPermission) {
            SurveyLocationTracker.start(context)
            isGpsEnabled = SurveyLocationTracker.isGpsEnabled(context)
        }
    }

    var isUsbAttached by remember { mutableStateOf(viewModel.isUsbDeviceAttached()) }
    LaunchedEffect(Unit) {
        while (true) {
            isUsbAttached = viewModel.isUsbDeviceAttached()
            kotlinx.coroutines.delay(1000)
        }
    }

    LaunchedEffect(state) {
        if (state == AppState.CHECKING || state == AppState.READY) onConnected()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDeep)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ── Top Glass Navigation Bar ─────────────────────────────
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                GlassIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    onClick = onBack
                )
                Column {
                    Text(
                        "Hardware Link",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Text(
                        "Connect to TreePod LiDAR & ESP-CAM · v${com.treesurvey.app.BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }

            // ── Direct USB OTG Cable Card (Glassmorphism) ─────────────
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = if (isUsbAttached) NeonGreen.copy(alpha = 0.8f) else Color(0x35FFFFFF),
                backgroundColor = if (isUsbAttached) Color(0x350A241A) else Color(0x25142820)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(if (isUsbAttached) Color(0x3000FF88) else Color(0x20FFFFFF)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Usb,
                                contentDescription = null,
                                tint = if (isUsbAttached) NeonGreen else TextSecondary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "USB Cable Direct (Zero Wi-Fi)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                            Text(
                                if (isUsbAttached) "● TreePod Hardware Detected on USB" else "Plug phone USB-C cable into TreePod",
                                fontSize = 12.sp,
                                color = if (isUsbAttached) NeonGreen else TextSecondary,
                                fontWeight = if (isUsbAttached) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                        GlassBadge(
                            text = if (isUsbAttached) "READY" else "PLUG IN",
                            color = if (isUsbAttached) NeonGreen else TextSecondary
                        )
                    }

                    Text(
                        "Instant real-time telemetry over cable. Automatically downloads captured images straight into phone's 'Treepod_Capture' folder.",
                        fontSize = 12.sp,
                        color = TextSecondary,
                        lineHeight = 17.sp
                    )

                    GlassButton(
                        text = when (state) {
                            AppState.CONNECTING -> "Connecting USB…"
                            AppState.READY -> "✓ Connected (Tap to Open)"
                            else -> "Connect via USB Cable"
                        },
                        onClick = {
                            if (state == AppState.READY) {
                                onConnected()
                            } else {
                                viewModel.connectUsb()
                            }
                        },
                        enabled = state != AppState.CONNECTING,
                        accentColor = NeonGreen,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // ── Divider ──────────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(modifier = Modifier.weight(1f).height(1.dp).background(Color(0x25FFFFFF)))
                Text(
                    "OR CONNECT VIA WI-FI",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextSecondary,
                    letterSpacing = 1.sp
                )
                Box(modifier = Modifier.weight(1f).height(1.dp).background(Color(0x25FFFFFF)))
            }

            // ── GPS Requirement Warning (if needed) ──────────────────
            if (!isGpsEnabled || !hasLocationPermission) {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = NeonAmber.copy(alpha = 0.6f),
                    backgroundColor = Color(0x3033220A)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.LocationOn, contentDescription = null, tint = NeonAmber)
                            Text(
                                "Location Access Required",
                                fontWeight = FontWeight.Bold,
                                color = NeonAmber,
                                fontSize = 13.sp
                            )
                        }
                        Text(
                            "Android requires Location enabled to connect to TreePod Wi-Fi and automatically tag DBH measurements with GPS coordinates.",
                            fontSize = 12.sp,
                            color = TextPrimary
                        )
                        GlassButton(
                            text = "Turn On Location Settings",
                            onClick = { SurveyLocationTracker.openLocationSettings(context) },
                            accentColor = NeonAmber,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // ── Wi-Fi Connection Card (Glassmorphism) ────────────────
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = Color(0x35FFFFFF)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Color(0x2000E5FF)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Wifi,
                                contentDescription = null,
                                tint = NeonCyan,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Column {
                            Text(
                                "Local Sensor Hotspot",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                            Text(
                                "Connect to ESP32 Wi-Fi access point",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                        }
                    }

                    OutlinedTextField(
                        value = ssid,
                        onValueChange = { ssid = it },
                        label = { Text("TreePod SSID", color = TextSecondary) },
                        placeholder = { Text("Treepod_V3", color = TextSecondary.copy(alpha = 0.5f)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = NeonCyan,
                            unfocusedBorderColor = OutlineSoft,
                            focusedLabelColor = NeonCyan,
                            cursorColor = NeonCyan,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        )
                    )

                    GlassButton(
                        text = if (state == AppState.CONNECTING) "Connecting Wi-Fi…" else "Connect via Wi-Fi",
                        onClick = { viewModel.connectToSsid(ssid.trim()) },
                        enabled = ssid.isNotBlank() && state != AppState.CONNECTING,
                        accentColor = NeonCyan,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Error notice
            if (error != null) {
                Text(
                    error!!,
                    color = SensorRed,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold
                )
            }

            GlassDivider()

            // ── Demo Mode ────────────────────────────────────────────
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                backgroundColor = Color(0x20142820)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Demo / Field Simulation Mode",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Text(
                        "Test camera alignment and DBH calculations with simulated TreePod telemetry when hardware is not nearby.",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                    GlassButton(
                        text = "Open Demo Mode",
                        onClick = viewModel::connectDemo,
                        enabled = state != AppState.CONNECTING,
                        accentColor = NeonAmber,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
