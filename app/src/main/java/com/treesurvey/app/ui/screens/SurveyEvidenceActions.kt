package com.treesurvey.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.data.repository.EvidenceExporter
import com.treesurvey.app.domain.SurveyLocation
import com.treesurvey.app.domain.SurveyLocationProvider
import com.treesurvey.app.ui.viewmodels.DbhViewModel
import com.treesurvey.app.ui.theme.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun CaptureLocationStatus(viewModel: DbhViewModel) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val locationManager = remember { context.getSystemService(LocationManager::class.java) }
    fun hasPermission() = ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_COARSE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED
    fun locationIsOn() = LocationManagerCompat.isLocationEnabled(locationManager)
    var permission by remember { mutableStateOf(hasPermission()) }
    var locationEnabled by remember { mutableStateOf(locationIsOn()) }
    var fix by remember { mutableStateOf<SurveyLocation?>(null) }
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtimeNanos()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permission = hasPermission()
        locationEnabled = locationIsOn()
    }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            permission = hasPermission()
            while (true) {
                permission = hasPermission()
                now = android.os.SystemClock.elapsedRealtimeNanos()
                locationEnabled = locationIsOn()
                delay(2000)
            }
        }
    }
    LaunchedEffect(permission, locationEnabled, lifecycle) {
        if (permission && locationEnabled) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                SurveyLocationProvider(context).observe().collect { fix = it; viewModel.updateLiveLocation(it) }
            } finally { viewModel.updateLiveLocation(null); fix = null }
        }
    }
    DisposableEffect(Unit) { onDispose { viewModel.updateLiveLocation(null) } }
    val fresh = fix?.takeIf { SurveyLocation.isFresh(now - it.elapsedRealtimeNanos, it.accuracyM ?: Float.MAX_VALUE) }
    TextButton(onClick = {
        when {
            !permission -> launcher.launch(arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ))
            !locationEnabled -> context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
    }) {
        Text(when {
            !permission -> if (AppSettings.requireLocation) "Enable geotagging (required)" else "Enable geotagging"
            !locationEnabled -> "Turn on phone location"
            fresh != null -> "Phone GPS: +/- %.0f m".format(Locale.US, fresh.accuracyM)
            else -> "Waiting for GPS - check phone location is on"
        }, style = MaterialTheme.typography.bodySmall)
    }
}

fun locationLabel(entity: MeasurementEntity): String {
    if (entity.latitude == null || entity.longitude == null) return "No location recorded"
    val coordinates = "%.6f, %.6f".format(Locale.US, entity.latitude, entity.longitude)
    return if (entity.locationSource == "manual") "$coordinates | Tree coordinates entered manually"
    else "$coordinates | Phone position, +/- %.0f m".format(Locale.US, entity.locationAccuracyM ?: 0f)
}

@Composable
fun SurveyEvidenceActions(entity: MeasurementEntity, enabled: Boolean = true, onBusyChanged: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val exporter = remember { EvidenceExporter(context.applicationContext) }
    var busy by remember { mutableStateOf(false) }
    var status by remember(entity) { mutableStateOf<String?>(null) }
    var pendingReport by remember { mutableStateOf<MeasurementEntity?>(null) }
    fun perform(message: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true; onBusyChanged(true)
        scope.launch {
            try { action(); status = message }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "Export failed. Check free space and that the evidence image is still available, then retry." }
            finally { busy = false; onBusyChanged(false) }
        }
    }
    val reportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val snapshot = pendingReport
        pendingReport = null
        if (uri != null && snapshot != null) perform("PDF report saved to your selected folder.") { exporter.saveReport(snapshot, uri) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(locationLabel(entity), style = MaterialTheme.typography.bodySmall)
        if (entity.latitude != null) TextButton(onClick = {
            val uri = Uri.parse("geo:${entity.latitude},${entity.longitude}?q=${entity.latitude},${entity.longitude}(TreeGrid)")
            try { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            catch (_: android.content.ActivityNotFoundException) { status = "No maps app is installed on this phone." }
        }) { Text("Open location in maps") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(modifier = Modifier.weight(1f), enabled = enabled && !busy, onClick = {
                perform("Photo saved to Pictures/TreeGrid. Find it in your Photos or Gallery app.") { exporter.savePhoto(entity) }
            }) { Text(if (busy) "Exporting..." else "Save to Photos") }
            OutlinedButton(modifier = Modifier.weight(1f), enabled = enabled && !busy, onClick = {
                pendingReport = entity
                reportLauncher.launch("TreeGrid_${entity.measurementId}.pdf")
            }) { Text("Save PDF report") }
        }
        if (entity.latitude != null) Text("Exports include these coordinates.", style = MaterialTheme.typography.bodySmall)
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
fun TreeCoordinateEditor(entity: MeasurementEntity, enabled: Boolean, onSave: (Double, Double) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var latitude by remember(entity.latitude) { mutableStateOf(entity.latitude?.toString() ?: "") }
    var longitude by remember(entity.longitude) { mutableStateOf(entity.longitude?.toString() ?: "") }
    TextButton(enabled = enabled, onClick = { open = true }) { Text("Set or correct tree coordinates") }
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text("Tree coordinates") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Enter the tree's WGS84 position from your survey. Phone GPS records where you stood, not the trunk itself.")
            OutlinedTextField(latitude, { latitude = it }, label = { Text("Latitude (-90 to 90)") }, singleLine = true)
            OutlinedTextField(longitude, { longitude = it }, label = { Text("Longitude (-180 to 180)") }, singleLine = true)
        }
    }, confirmButton = {
        val lat = latitude.toDoubleOrNull(); val lon = longitude.toDoubleOrNull()
        TextButton(enabled = lat != null && lon != null && SurveyLocation.validCoordinates(lat, lon), onClick = {
            onSave(lat!!, lon!!); open = false
        }) { Text("Save coordinates") }
    }, dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } })
}
