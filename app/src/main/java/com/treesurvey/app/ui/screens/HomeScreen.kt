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
import androidx.compose.ui.unit.dp
import com.treesurvey.app.ui.viewmodels.HomeViewModel
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun HomeScreen(viewModel: HomeViewModel, onNavigateDbh: () -> Unit,
    onNavigateHeight: () -> Unit, onNavigateCrown: () -> Unit, onNavigateHistory: () -> Unit,
    onNavigateArTrack: () -> Unit, onNavigateCalibration: () -> Unit,
    onNavigateMap: () -> Unit, onNavigateProfile: () -> Unit, onNavigateTreeMeasurement: () -> Unit,
    onDisconnect: () -> Unit) {
    val handshake by viewModel.handshake.collectAsState()
    val records by viewModel.records.collectAsState()
    SurveyScaffold("TreeGrid", "FIELD SURVEY", SurveyTab.SURVEY, onMap = onNavigateMap, onRecords = onNavigateHistory,
        actions = {
            IconButton(onClick = onNavigateProfile) { Icon(Icons.Default.AccountCircle, "Profile and settings") }
        }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column { Text("Your field workspace", style = MaterialTheme.typography.headlineMedium)
                    Text(SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date()), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SummaryNumber("Accepted", records.count { it.accepted }.toString(), Modifier.weight(1f))
                SummaryNumber("Located", records.count { it.accepted && it.latitude != null }.toString(), Modifier.weight(1f))
                SummaryNumber("To review", records.count { !it.accepted }.toString(), Modifier.weight(1f))
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Default.CenterFocusStrong, null, Modifier.size(24.dp))
                        Text("NEW MEASUREMENT", style = MaterialTheme.typography.labelMedium)
                    }
                    Text("DBH calculation", style = MaterialTheme.typography.headlineMedium)
                    Text("Detect the trunk, calculate diameter and establish this tree's geotag.",
                        style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onNavigateDbh, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.primary)) {
                        Icon(Icons.Default.CameraAlt, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Start DBH calculation")
                    }
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                SurveyToolRow("Tree measurement", "Add height and crown width to the same tree", Icons.Default.Forest, onNavigateTreeMeasurement)
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                SurveyToolRow("Tree map", "View one location dot for every surveyed tree", Icons.Default.Map, onNavigateMap)
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("More tools", style = MaterialTheme.typography.titleLarge)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    SurveyToolRow("Live detection", "Frame a trunk and measure DBH", Icons.Default.ViewInAr, onNavigateArTrack)
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    SurveyToolRow("Calibration", "Review or update measurement calibration", Icons.Default.Tune, onNavigateCalibration)
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                SurveyToolRow(if (handshake == null) "Connect TreePod" else "TreePod connected",
                    handshake?.deviceSerial ?: "Optional sensor for height and crown surveys", Icons.Default.Sensors, onDisconnect)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Recent records", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onNavigateHistory) { Text("View all") }
            }
            if (records.isEmpty()) {
                Text("Your first measurement will appear here. Photos and records are kept on this phone.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                records.take(3).forEach { record ->
                    SurveyToolRow(record.mode.displayName, SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(record.timestampMs)) +
                        if (record.accepted) " - Accepted" else " - To review", Icons.Default.Description, onNavigateHistory)
                }
            }
        }
    }
}

@Composable
private fun SummaryNumber(label: String, value: String, modifier: Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(value, style = MaterialTheme.typography.headlineMedium)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
