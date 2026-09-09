package com.treesurvey.app.network

import android.content.Context
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.data.repository.LocalRepository
import com.treesurvey.app.domain.model.MeasurementMode
import com.treesurvey.app.ui.theme.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference

/** Uploads accepted local trees and imports shared trees/photos for all signed-in phones. */
object CloudSyncManager {
    val syncing = MutableStateFlow(false)
    val status = MutableStateFlow("Sign in to share trees between phones")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var contextRef: WeakReference<Context>? = null

    fun initialize(appContext: Context) {
        contextRef = WeakReference(appContext.applicationContext)
        if (isSignedIn()) requestSync()
    }

    fun isSignedIn(): Boolean {
        val ctx = contextRef?.get() ?: return false
        return !SecureSessionStore(ctx).loadToken().isNullOrBlank() && AppSettings.cloudServerUrl.isNotBlank()
    }

    suspend fun authenticate(mode: String, serverUrl: String, name: String, email: String, password: String) {
        val ctx = requireNotNull(contextRef?.get())
        val account = kotlinx.coroutines.withContext(Dispatchers.IO) {
            CloudApiClient.account(serverUrl, mode, name, email, password)
        }
        AppSettings.updateCloudServerUrl(serverUrl)
        AppSettings.setProfile(account.displayName, account.email)
        SecureSessionStore(ctx).saveToken(account.token)
        runCatching { syncNow() }
    }

    fun signOut() {
        contextRef?.get()?.let { SecureSessionStore(it).clear() }
        status.value = "Signed out. Local measurements remain on this phone."
    }

    fun requestSync() {
        if (!isSignedIn() || syncing.value) return
        scope.launch { runCatching { syncNow() } }
    }

    suspend fun syncNow() = mutex.withLock {
        val ctx = requireNotNull(contextRef?.get())
        val token = SecureSessionStore(ctx).loadToken() ?: error("Sign in to sync")
        val base = AppSettings.cloudServerUrl.ifBlank { error("Enter your TreeGrid cloud server") }
        val repository = LocalRepository.getInstance(ctx)
        syncing.value = true
        try {
            val local = repository.allMeasurementsSnapshot()
            val accepted = local.filter { it.accepted }
            val localTrees = accepted.filter { it.mode == MeasurementMode.DBH && it.modelVersion != "CLOUD" &&
                it.latitude != null && it.longitude != null }
                .groupBy { it.sessionId }
            localTrees.forEach { (treeId, dbhRecords) ->
                CloudApiClient.uploadTree(base, token, dbhRecords.maxBy { it.timestampMs }, accepted.filter { it.sessionId == treeId })
            }

            val remote = CloudApiClient.fetchTrees(base, token)
            remote.forEach { importTree(ctx, repository, base, token, it) }
            status.value = "Synced ${localTrees.size} local and ${remote.size} shared trees"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status.value = e.message ?: "Cloud sync failed"
            throw e
        } finally {
            syncing.value = false
        }
    }

    private suspend fun importTree(
        context: Context,
        repository: LocalRepository,
        base: String,
        token: String,
        feature: JSONObject
    ) {
        val properties = feature.getJSONObject("properties")
        val coordinates = feature.getJSONObject("geometry").getJSONArray("coordinates")
        val measurementId = properties.getString("id")
        val treeId = properties.optString("tree_id", measurementId)
        val existing = repository.findById(measurementId)
        val evidenceDir = File(context.filesDir, "cloud_evidence").apply { mkdirs() }
        val downloaded = File(evidenceDir, "$measurementId.jpg")
        if (properties.optBoolean("photo_available") && !downloaded.isFile && existing?.jpegPath?.let(::File)?.isFile != true) {
            runCatching { CloudApiClient.downloadPhoto(base, token, measurementId, downloaded) }
        }
        val source = properties.optString("location_source", "manual")
        val owner = properties.optString("owner_name").takeUnless { it.isBlank() || it == "null" } ?: "TreeGrid cloud"
        val dbh = (existing ?: MeasurementEntity(
            measurementId = measurementId,
            sessionId = treeId,
            deviceSerial = owner,
            mode = MeasurementMode.DBH,
            timestampMs = properties.getLong("timestamp_ms"),
            calibrationId = "CLOUD",
            firmwareVersion = "CLOUD",
            modelVersion = "CLOUD",
            rangeM = 0f,
            rangeQuality = 0f,
            pitchDeg = 0f,
            rollDeg = 0f,
            batteryPercent = 0
        )).copy(
            sessionId = treeId,
            derivedValueCm = properties.getDouble("dbh_cm").toFloat(),
            confidencePercent = properties.getInt("confidence_percent"),
            qualityFlags = properties.getInt("quality_flags"),
            accepted = true,
            jpegPath = existing?.jpegPath?.takeIf { File(it).isFile } ?: downloaded.takeIf { it.isFile }?.absolutePath.orEmpty(),
            latitude = coordinates.getDouble(1),
            longitude = coordinates.getDouble(0),
            locationAccuracyM = properties.optNullableFloat("accuracy_m"),
            locationTimestampMs = properties.optNullableLong("location_timestamp_ms"),
            locationSource = source
        )
        repository.saveMeasurement(dbh)
        properties.optNullableFloat("height_m")?.takeIf { it > 0f }?.let { metres ->
            saveRelated(repository, dbh, "$treeId-cloud-height", MeasurementMode.HEIGHT, metres)
        }
        properties.optNullableFloat("crown_width_m")?.takeIf { it > 0f }?.let { metres ->
            saveRelated(repository, dbh, "$treeId-cloud-crown", MeasurementMode.CROWN, metres)
        }
    }

    private suspend fun saveRelated(repository: LocalRepository, dbh: MeasurementEntity, id: String, mode: MeasurementMode, metres: Float) {
        val existing = repository.findAcceptedByTreeAndMode(dbh.sessionId, mode) ?: repository.findById(id)
        repository.saveMeasurement((existing ?: dbh.copy(measurementId = id, mode = mode, jpegPath = "",
            latitude = null, longitude = null, locationAccuracyM = null, locationTimestampMs = null,
            locationSource = null)).copy(derivedValueCm = metres * 100f, accepted = true))
    }

    private fun JSONObject.optNullableFloat(key: String): Float? = if (isNull(key) || !has(key)) null else optDouble(key).toFloat()
    private fun JSONObject.optNullableLong(key: String): Long? = if (isNull(key) || !has(key)) null else optLong(key)
}
