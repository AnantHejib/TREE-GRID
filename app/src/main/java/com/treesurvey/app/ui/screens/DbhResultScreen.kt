package com.treesurvey.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.treesurvey.app.domain.model.MeasurementResult
import com.treesurvey.app.network.ConnectionManager
import com.treesurvey.app.ui.theme.AppSettings
import com.treesurvey.app.ui.viewmodels.DbhViewModel
import java.io.File
import java.util.Locale

@Composable
fun DbhResultScreen(viewModel: DbhViewModel, onAccept: () -> Unit, onRetake: () -> Unit) {
    val result by viewModel.result.collectAsState()
    val saving by viewModel.isSaving.collectAsState()
    val entity by viewModel.measurement.collectAsState()
    val error by viewModel.errorMessage.collectAsState()
    var exporting by remember { mutableStateOf(false) }
    val busy = saving || exporting
    val dbh = result as? MeasurementResult.Dbh
    val context = LocalContext.current
    val handshake by ConnectionManager.getInstance(context).handshake.collectAsState()
    val locationRequired = AppSettings.requireLocation
    val hasLocation = entity?.let { it.latitude != null && it.longitude != null } == true
    BackHandler { if (!busy) { viewModel.retake(); onRetake() } }
    SurveyScaffold("Trunk measurement", "Review capture", onBack = { if (!busy) { viewModel.retake(); onRetake() } }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (dbh != null) {
                AsyncImage(File(dbh.processedJpegPath), contentDescription = "Detected trunk area and DBH measurement line",
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().height(260.dp))
                Text("%.1f cm DBH".format(Locale.US, dbh.dbhCm), style = MaterialTheme.typography.headlineLarge)
                Text("Range %.2f m | Consistent band rows %d/%d".format(Locale.US, dbh.rangeM, dbh.validEdgeRows, dbh.sampledEdgeRows))
                Text("Propagated estimate +/- %.1f cm (assumed distance error %.3f m; optics %.1f%%). Not field-validated accuracy.".format(Locale.US, dbh.uncertaintyCm, dbh.assumedRangeStdM, dbh.assumedFocalRelativeStd * 100f))
                val warnings = buildList {
                    if (dbh.qualityFlags and 0x01 != 0) add("Trunk edge is clipped")
                    if (dbh.qualityFlags and 0x02 != 0) add("Low edge confidence")
                    if (dbh.qualityFlags and 0x04 != 0) add("Multiple trunks detected")
                    if (dbh.qualityFlags and 0x08 != 0) add("Camera optics are estimated")
                    if (dbh.qualityFlags and 0x10 != 0) add("Classical detection used; trained model unavailable")
                    if (dbh.qualityFlags and 0x20 != 0) add("High uncertainty; verify range and calibration")
                }
                if (warnings.isNotEmpty()) Text(warnings.joinToString(". "), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
            entity?.let { record ->
                Text("Photo and report", style = MaterialTheme.typography.titleMedium)
                SurveyEvidenceActions(record, enabled = !busy, onBusyChanged = { exporting = it })
                TreeCoordinateEditor(record, enabled = !busy, onSave = viewModel::setTreeCoordinates)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (locationRequired && entity != null && !hasLocation) {
                Text("Add the tree location before accepting this measurement.", color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
            Text(if (saving) "Saving measurement..." else if (entity != null) "Evidence saved on this phone. Accept to include this tree in the survey map."
                else "Save the measurement before exporting.", style = MaterialTheme.typography.bodySmall)
            Button(enabled = !busy && dbh != null && (!locationRequired || hasLocation), modifier = Modifier.fillMaxWidth(), onClick = {
                viewModel.accept(handshake?.deviceSerial ?: "PHONE", handshake?.calibration?.calibrationId ?: "PHONE",
                    handshake?.firmwareVersion ?: "PHONE", onSaved = onAccept)
            }) { Text(if (saving) "Saving..." else "Accept measurement") }
            OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = { viewModel.retake(); onRetake() }) { Text("Retake") }
        }
    }
}
