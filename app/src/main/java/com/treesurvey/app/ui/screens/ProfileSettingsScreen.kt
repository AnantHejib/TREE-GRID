package com.treesurvey.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.treesurvey.app.network.CloudSyncManager
import com.treesurvey.app.ui.components.GlassButton
import com.treesurvey.app.ui.components.GlassCard
import com.treesurvey.app.ui.components.GlassDivider
import com.treesurvey.app.ui.theme.AppSettings
import com.treesurvey.app.ui.theme.NeonCyan
import com.treesurvey.app.ui.theme.NeonGreen
import com.treesurvey.app.ui.theme.ThemeState
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileSettingsScreen(onBack: () -> Unit) {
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

    SurveyScaffold("Profile & Settings", "Account and field preferences", onBack = onBack) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Profile Header
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = NeonGreen.copy(alpha = 0.20f)
                    ) {
                        Icon(
                            Icons.Default.Person,
                            null,
                            Modifier.padding(16.dp).size(28.dp),
                            tint = NeonGreen
                        )
                    }
                    Column {
                        Text(
                            AppSettings.profileName,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            AppSettings.profileEmail.ifBlank { "Offline Surveyor Profile" },
                            color = NeonCyan.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            Text(
                "Cloud Synchronization",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    serverUrl,
                    { serverUrl = it },
                    label = { Text("TreeGrid Cloud HTTPS URL") },
                    supportingText = { Text("Synchronize surveyed trees and evidence photos") },
                    singleLine = true,
                    enabled = !syncing,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(10.dp))

                if (!signedIn) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("Sign in", "Sign up").forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = accountMode == mode,
                                onClick = { accountMode = mode; accountMessage = null },
                                shape = SegmentedButtonDefaults.itemShape(index, 2)
                            ) { Text(mode) }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (accountMode == "Sign up") {
                        OutlinedTextField(name, { name = it }, label = { Text("Full name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                    }
                    OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        password,
                        { password = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        enabled = !syncing,
                        onClick = {
                            if (serverUrl.startsWith("https://") && email.contains('@') && password.length >= 8) {
                                scope.launch {
                                    accountMessage = null
                                    try {
                                        CloudSyncManager.authenticate(accountMode, serverUrl, name, email, password)
                                        signedIn = true
                                        password = ""
                                        accountMessage = "Signed in. Shared trees and photos are synchronized."
                                    } catch (e: Exception) {
                                        accountMessage = e.message ?: "Could not connect to TreeGrid cloud"
                                    }
                                }
                            } else {
                                accountMessage = "Enter an HTTPS server, valid email, and at least 8 password characters."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (syncing) "Connecting..." else accountMode)
                    }
                } else {
                    Text(syncStatus, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
                    Spacer(Modifier.height(10.dp))
                    Button(
                        enabled = !syncing,
                        onClick = { scope.launch { runCatching { CloudSyncManager.syncNow() } } },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (syncing) "Syncing..." else "Sync All Data Now")
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        enabled = !syncing,
                        onClick = { CloudSyncManager.signOut(); signedIn = false },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Sign Out")
                    }
                }

                accountMessage?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = NeonCyan)
                }
            }

            Text(
                "Preferences",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                SettingSwitch(
                    "Dark Field Appearance",
                    "High-contrast OLED dark theme with Glassmorphism",
                    ThemeState.isDarkMode
                ) { ThemeState.setDarkMode(it) }

                GlassDivider(Modifier.padding(vertical = 12.dp))

                SettingSwitch(
                    "Require Tree Location",
                    "Prompt for GPS coordinates before saving measurement",
                    AppSettings.requireLocation,
                    AppSettings::updateRequireLocation
                )
            }

            Text(
                "About TreeSurveyApp",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            "App Version",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                        Text(
                            "TreeGrid Professional Survey Suite",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.65f)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = NeonCyan.copy(alpha = 0.15f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, NeonCyan.copy(alpha = 0.5f))
                    ) {
                        Text(
                            "v${com.treesurvey.app.BuildConfig.VERSION_NAME} (Build ${com.treesurvey.app.BuildConfig.VERSION_CODE})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = NeonCyan,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    detail: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.65f))
        }
        Switch(
            checked = checked,
            onCheckedChange = onChecked,
            colors = SwitchDefaults.colors(checkedThumbColor = NeonGreen, checkedTrackColor = NeonGreen.copy(alpha = 0.35f))
        )
    }
}
