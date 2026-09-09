package com.treesurvey.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.domain.model.MeasurementMode
import com.treesurvey.app.ui.viewmodels.HistoryViewModel
import com.treesurvey.app.network.CloudSyncManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun HistoryScreen(viewModel: HistoryViewModel, onBack: () -> Unit, onMap: () -> Unit) {
    val measurements by viewModel.measurements.collectAsState()
    val error by viewModel.errorMessage.collectAsState()
    val filter by viewModel.filterMode.collectAsState()
    val syncing by CloudSyncManager.syncing.collectAsState()
    val syncStatus by CloudSyncManager.status.collectAsState()
    var deleteTarget by remember { mutableStateOf<MeasurementEntity?>(null) }
    SurveyScaffold("Records", "Saved on this phone", SurveyTab.RECORDS, onSurvey = onBack, onMap = onMap) { padding ->
        Column(Modifier.padding(padding).padding(horizontal = 20.dp)) {
            if (CloudSyncManager.isSignedIn()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(syncStatus, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(enabled = !syncing, onClick = CloudSyncManager::requestSync) {
                        Text(if (syncing) "Syncing" else "Sync")
                    }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(selected = filter == null, onClick = { viewModel.setFilter(null) }, label = { Text("All") }) }
                items(MeasurementMode.values().toList()) { mode ->
                    FilterChip(selected = filter == mode, onClick = { viewModel.setFilter(mode) }, label = { Text(mode.displayName) })
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (measurements.isEmpty()) Text("No saved measurements in this category.", modifier = Modifier.padding(vertical = 24.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
                items(measurements, key = { it.measurementId }) { entity ->
                    var expanded by remember(entity.measurementId) { mutableStateOf(false) }
                    var exporting by remember { mutableStateOf(false) }
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val value = if (entity.mode == MeasurementMode.DBH) "%.1f cm DBH".format(Locale.US, entity.derivedValueCm)
                                else "%.1f m %s".format(Locale.US, entity.derivedValueCm / 100, entity.mode.displayName)
                            Text(value, style = MaterialTheme.typography.titleLarge)
                            Text(SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault()).format(Date(entity.timestampMs)))
                            SurveyStatus(if (entity.accepted) "Accepted" else "To review", entity.accepted)
                            Text(locationLabel(entity), style = MaterialTheme.typography.bodySmall)
                            TextButton(enabled = !exporting, onClick = { expanded = !expanded }) { Text(if (expanded) "Hide details" else "Photo, location and exports") }
                            if (expanded) {
                            if (entity.jpegPath.isNotBlank()) {
                                AsyncImage(File(entity.jpegPath), "Detected tree and saved DBH evidence", contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxWidth().height(if (expanded) 320.dp else 160.dp))
                                SurveyEvidenceActions(entity, onBusyChanged = { exporting = it })
                                TreeCoordinateEditor(entity, enabled = !exporting, onSave = { lat, lon -> viewModel.setCoordinates(entity, lat, lon) })
                            } else Text(locationLabel(entity), style = MaterialTheme.typography.bodySmall)
                            TextButton(enabled = !exporting, onClick = { deleteTarget = entity }) { Text("Delete from this phone") }
                            }
                        }
                    }
                }
            }
        }
    }
    deleteTarget?.let { entity ->
        AlertDialog(onDismissRequest = { deleteTarget = null }, title = { Text("Delete local measurement?") },
            text = { Text("The local record will be removed. Exported photos, PDFs and any shared server copy will remain.") },
            confirmButton = { TextButton(onClick = { viewModel.delete(entity.measurementId); deleteTarget = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } })
    }
}
