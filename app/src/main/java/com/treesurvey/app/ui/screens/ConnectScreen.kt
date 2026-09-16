package com.treesurvey.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.treesurvey.app.domain.model.AppState
import com.treesurvey.app.ui.viewmodels.ConnectViewModel

@Composable
fun ConnectScreen(viewModel: ConnectViewModel, onConnected: () -> Unit, onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val requiredPermission = if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.NEARBY_WIFI_DEVICES else android.Manifest.permission.ACCESS_FINE_LOCATION
    var permissionError by remember { mutableStateOf<String?>(null) }
    var pendingCredentials by remember { mutableStateOf<Pair<String, String>?>(null) }
    val permission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[requiredPermission] == true
        val credentials = pendingCredentials
        pendingCredentials = null
        if (granted && credentials != null) viewModel.connectToSsid(credentials.first, credentials.second)
        else permissionError = "Wi-Fi connection permission is required to connect TreePod."
    }
    val state by viewModel.appState.collectAsState()
    val error by viewModel.errorMessage.collectAsState()
    var ssid by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    LaunchedEffect(state) { if (state == AppState.CHECKING) onConnected() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("Connect TreePod", style = MaterialTheme.typography.headlineMedium)
            Text("Turn on your sensor pod and enter its Wi-Fi network name. Your phone will ask to join the network.")
            OutlinedTextField(ssid, { ssid = it }, label = { Text("TreePod Wi-Fi name") },
                placeholder = { Text("TREEPOD-A3F2") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text("TreePod Wi-Fi password") },
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                permissionError = null
                if (password.isNotEmpty() && (password.length !in 8..63 || password.any { it.code !in 32..126 })) {
                    permissionError = "Use the 8-63 character Wi-Fi password configured on your TreePod."
                } else if (androidx.core.content.ContextCompat.checkSelfPermission(context, requiredPermission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    viewModel.connectToSsid(ssid.trim(), password)
                } else {
                    pendingCredentials = ssid.trim() to password
                    permission.launch(if (android.os.Build.VERSION.SDK_INT >= 33) arrayOf(requiredPermission)
                        else arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
                }
            }, enabled = ssid.isNotBlank() && state != AppState.CONNECTING,
                modifier = Modifier.fillMaxWidth()) { Text(if (state == AppState.CONNECTING) "Connecting..." else "Connect") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            permissionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            HorizontalDivider()
            Text("Testing without hardware", style = MaterialTheme.typography.titleMedium)
            Text("Demo mode uses simulated sensor readings. Do not use them as field measurements.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = viewModel::connectDemo, enabled = state != AppState.CONNECTING,
                modifier = Modifier.fillMaxWidth()) { Text("Open demo mode") }
        }
    }
}
