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
    val state by viewModel.appState.collectAsState()
    val error by viewModel.errorMessage.collectAsState()
    var ssid by remember { mutableStateOf("") }
    LaunchedEffect(state) { if (state == AppState.CHECKING) onConnected() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("Connect TreePod", style = MaterialTheme.typography.headlineMedium)
            Text("Turn on your sensor pod and enter its Wi-Fi network name. Your phone will ask to join the network.")
            OutlinedTextField(ssid, { ssid = it }, label = { Text("TreePod Wi-Fi name") },
                placeholder = { Text("TREEPOD-A3F2") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = { viewModel.connectToSsid(ssid.trim()) }, enabled = ssid.isNotBlank() && state != AppState.CONNECTING,
                modifier = Modifier.fillMaxWidth()) { Text(if (state == AppState.CONNECTING) "Connecting..." else "Connect") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            HorizontalDivider()
            Text("Testing without hardware", style = MaterialTheme.typography.titleMedium)
            Text("Demo mode uses simulated sensor readings. Do not use them as field measurements.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = viewModel::connectDemo, enabled = state != AppState.CONNECTING,
                modifier = Modifier.fillMaxWidth()) { Text("Open demo mode") }
        }
    }
}
