package com.treesurvey.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.treesurvey.app.ui.theme.AppSettings
import com.treesurvey.app.ui.theme.ThemeState
import com.treesurvey.app.network.CloudSyncManager
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileSettingsScreen(onBack: () -> Unit, onManualCalibration: () -> Unit) {
    var accountMode by remember { mutableStateOf("Sign in") }
    var name by remember { mutableStateOf(AppSettings.profileName.takeUnless { it == "Guest surveyor" } ?: "") }
    var email by remember { mutableStateOf(AppSettings.profileEmail) }
    var password by remember { mutableStateOf("") }
    var accountMessage by remember { mutableStateOf<String?>(null) }
    var serverUrl by remember { mutableStateOf(AppSettings.cloudServerUrl) }
    var signedIn by remember { mutableStateOf(CloudSyncManager.isSignedIn()) }
    val syncing by CloudSyncManager.syncing.collectAsState()
    val syncStatus by CloudSyncManager.status.collectAsState()
    val scope = rememberCoroutineScope()
    SurveyScaffold("Profile & settings", "Account and field preferences", onBack = onBack) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
                    Icon(Icons.Default.Person, null, Modifier.padding(18.dp).size(30.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Column { Text(AppSettings.profileName, style = MaterialTheme.typography.titleLarge)
                    Text(AppSettings.profileEmail.ifBlank { "Offline profile" }, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Text("Account", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(serverUrl, { serverUrl = it }, label = { Text("TreeGrid cloud HTTPS URL") },
                supportingText = { Text("Use the same server address on every phone") }, singleLine = true,
                enabled = !syncing, modifier = Modifier.fillMaxWidth())
            if (!signedIn) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("Sign in", "Sign up").forEachIndexed { index, mode ->
                    SegmentedButton(selected = accountMode == mode, onClick = { accountMode = mode; accountMessage = null },
                        shape = SegmentedButtonDefaults.itemShape(index, 2)) { Text(mode) }
                }
            }
            if (!signedIn && accountMode == "Sign up") OutlinedTextField(name, { name = it }, label = { Text("Full name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (!signedIn) OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (!signedIn) OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            if (!signedIn) Button(enabled = !syncing, onClick = {
                if (serverUrl.startsWith("https://") && email.contains('@') && password.length >= 8) {
                    scope.launch {
                        accountMessage = null
                        try {
                            CloudSyncManager.authenticate(accountMode, serverUrl, name, email, password)
                            signedIn = true
                            password = ""
                            accountMessage = "Signed in. Shared trees and photos are synchronized."
                        } catch (e: Exception) { accountMessage = e.message ?: "Could not connect to TreeGrid cloud" }
                    }
                } else accountMessage = "Enter an HTTPS server, valid email, and at least 8 password characters."
            }, modifier = Modifier.fillMaxWidth()) { Text(if (syncing) "Connecting..." else accountMode) }
            if (signedIn) {
                Text(syncStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(enabled = !syncing, onClick = { scope.launch { runCatching { CloudSyncManager.syncNow() } } },
                    modifier = Modifier.fillMaxWidth()) { Text(if (syncing) "Syncing..." else "Sync all phones now") }
                OutlinedButton(enabled = !syncing, onClick = { CloudSyncManager.signOut(); signedIn = false },
                    modifier = Modifier.fillMaxWidth()) { Text("Sign out") }
            }
            accountMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            HorizontalDivider()
            Text("Settings", style = MaterialTheme.typography.titleLarge)
            SettingSwitch("Dark appearance", "Use the high-contrast field theme", ThemeState.isDarkMode) { ThemeState.setDarkMode(it) }
            SettingSwitch("Automatic calibration", "Apply the active TreePod and camera calibration", AppSettings.autoCalibration, AppSettings::updateAutoCalibration)
            SettingSwitch("Require tree location", "Prompt for a geotag before completing DBH", AppSettings.requireLocation, AppSettings::updateRequireLocation)
            SettingSwitch("Advanced detection overlay", "Show branch boxes and live diameter diagnostics", AppSettings.showAdvancedOverlay, AppSettings::updateShowAdvancedOverlay)
            OutlinedButton(onClick = onManualCalibration, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Tune, null); Spacer(Modifier.width(8.dp)); Text("Manual calibration")
            }
        }
    }
}

@Composable private fun SettingSwitch(title: String, detail: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Switch(checked, onChecked)
    }
}
