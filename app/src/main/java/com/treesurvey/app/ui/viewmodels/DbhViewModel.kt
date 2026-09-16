package com.treesurvey.app.ui.viewmodels

import android.content.Context
import android.graphics.RectF
import android.os.SystemClock
import com.treesurvey.app.domain.SurveyLocation
import androidx.lifecycle.*
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.data.repository.LocalRepository
import com.treesurvey.app.domain.MeasurementCoordinator
import com.treesurvey.app.domain.TreeSurveySession
import com.treesurvey.app.domain.model.MeasurementMode
import com.treesurvey.app.domain.model.MeasurementResult
import com.treesurvey.app.network.ConnectionManager
import com.treesurvey.app.network.CloudSyncManager
import com.treesurvey.app.network.TelemetryStore
import com.treesurvey.app.network.model.TelemetryFrame
import com.treesurvey.app.network.model.CalibrationData
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID

enum class DbhUiState { GUIDANCE, CAPTURING, PROCESSING, RESULT, ERROR }

class DbhViewModel(
    private val coordinator: MeasurementCoordinator,
    private val telemetryStore: TelemetryStore,
    private val connectionManager: ConnectionManager,
    private val localRepository: LocalRepository
) : ViewModel() {

    val telemetry: StateFlow<TelemetryFrame> = telemetryStore.latest
        .stateIn(viewModelScope, SharingStarted.Eagerly, TelemetryFrame.EMPTY)

    private val _uiState = MutableStateFlow(DbhUiState.GUIDANCE)
    val uiState: StateFlow<DbhUiState> = _uiState.asStateFlow()

    private val _result = MutableStateFlow<MeasurementResult?>(null)
    val result: StateFlow<MeasurementResult?> = _result.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _measurement = MutableStateFlow<MeasurementEntity?>(null)
    val measurement = _measurement.asStateFlow()
    private var liveLocation: SurveyLocation? = null
    private var capturedLocation: SurveyLocation? = null
    private var capturedAtMs: Long = 0

    fun updateLiveLocation(location: SurveyLocation?) { liveLocation = location }

    private fun freezeLocation() {
        capturedAtMs = System.currentTimeMillis()
        capturedLocation = liveLocation?.takeIf {
            SurveyLocation.isFresh(SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos, it.accuracyM ?: Float.MAX_VALUE)
        }
    }

    fun setTreeCoordinates(latitude: Double, longitude: Double) {
        if (_isSaving.value || !SurveyLocation.validCoordinates(latitude, longitude)) return
        val current = _measurement.value ?: return
        _isSaving.value = true
        viewModelScope.launch {
            try {
                val updated = current.copy(latitude = latitude, longitude = longitude, locationAccuracyM = null,
                    locationTimestampMs = System.currentTimeMillis(), locationSource = "manual")
                localRepository.saveMeasurement(updated)
                _measurement.value = updated
                capturedLocation = SurveyLocation(latitude, longitude, null, updated.locationTimestampMs!!, "manual")
                _errorMessage.value = null
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { _errorMessage.value = "Could not save tree coordinates. Please retry." }
            finally { _isSaving.value = false }
        }
    }

    private var pendingMeasurementId: String? = null
    private var pendingCalibrationId: String? = null
    private val _isSaving = MutableStateFlow(false)
    val isSaving = _isSaving.asStateFlow()
    private val _evidenceSaved = MutableStateFlow(false)
    val evidenceSaved = _evidenceSaved.asStateFlow()

    /**
     * Process an image captured directly by the Phone Camera.
     */
    fun onPhoneCaptureStarted() {
        freezeLocation()
        _errorMessage.value = null
        _uiState.value = DbhUiState.CAPTURING
    }

    fun onPhoneCameraCaptured(
        jpegBytes: ByteArray,
        rangeM: Float,
        calibration: CalibrationData,
        trunkBounds: RectF,
        cameraIntrinsicsAvailable: Boolean,
        measurementRowNormalized: Float = 0.5f,
        heightConfirmed: Boolean,
        rangeStdM: Float
    ) {
        _uiState.value = DbhUiState.PROCESSING
        viewModelScope.launch {
            val res = coordinator.processPhoneCameraDbh(
                jpegBytes, rangeM, calibration, trunkBounds, cameraIntrinsicsAvailable,
                measurementRowNormalized, heightConfirmed, rangeStdM
            )
            _result.value = res
            when (res) {
                is MeasurementResult.Dbh -> {
                    pendingMeasurementId = UUID.randomUUID().toString()
                    pendingCalibrationId = calibration.calibrationId
                    _uiState.value = DbhUiState.RESULT
                    saveEvidenceAutomatically()
                }
                is MeasurementResult.Error -> {
                    _errorMessage.value = res.reason
                    _uiState.value = DbhUiState.ERROR
                }
                else -> _uiState.value = DbhUiState.ERROR
            }
        }
    }

    fun onPhoneCameraError(message: String) {
        _errorMessage.value = message
        _uiState.value = DbhUiState.ERROR
    }

    /** Operator presses the trigger button for external pod. */
    fun onTrigger(heightConfirmed: Boolean = false, rangeStdM: Float = Float.NaN) {
        freezeLocation()
        val tel = telemetry.value
        _uiState.value = DbhUiState.CAPTURING
        viewModelScope.launch {
            val res = coordinator.captureDbh(tel, heightConfirmed, rangeStdM)
            _result.value = res
            when (res) {
                is MeasurementResult.Dbh -> {
                    pendingMeasurementId = UUID.randomUUID().toString()
                    _uiState.value = DbhUiState.RESULT
                    saveEvidenceAutomatically()
                }
                is MeasurementResult.Error -> {
                    _errorMessage.value = res.reason
                    _uiState.value = DbhUiState.ERROR
                }
                else -> _uiState.value = DbhUiState.ERROR
            }
            connectionManager.setReady_afterMeasurement()
        }
    }

    /** Save and accept the current result. */
    private fun saveEvidenceAutomatically() {
        val handshake = connectionManager.handshake.value
        accept(handshake?.deviceSerial ?: "PHONE", handshake?.calibration?.calibrationId ?: "UNKNOWN",
            handshake?.firmwareVersion ?: "PHONE", accepted = false)
    }

    fun accept(deviceSerial: String, calibrationId: String, firmwareVersion: String,
               accepted: Boolean = true, onSaved: () -> Unit = {}) {
        if (_isSaving.value) return
        val r = result.value as? MeasurementResult.Dbh ?: return
        val id = pendingMeasurementId ?: UUID.randomUUID().toString()
        val calibration = pendingCalibrationId ?: calibrationId
        _isSaving.value = true
        _errorMessage.value = null
        viewModelScope.launch {
          try {
            val imageExists = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                r.processedJpegPath.isNotBlank() && java.io.File(r.processedJpegPath).let {
                    it.isFile && it.length() > 0
                }
            }
            check(imageExists) { "Evidence image is missing" }
            val previous = localRepository.findById(id)
            val entity = MeasurementEntity(
                    measurementId = id,
                    sessionId = TreeSurveySession.currentOrNew(),
                    deviceSerial = previous?.deviceSerial ?: deviceSerial,
                    mode = MeasurementMode.DBH,
                    timestampMs = previous?.timestampMs ?: capturedAtMs.takeIf { it > 0 } ?: System.currentTimeMillis(),
                    calibrationId = calibration,
                    firmwareVersion = previous?.firmwareVersion ?: firmwareVersion,
                    modelVersion = "V1.2-FixedBand",
                    rangeM = r.rangeM,
                    rangeQuality = 1f,
                    pitchDeg = 0f,
                    rollDeg = 0f,
                    batteryPercent = 95,
                    jpegPath = r.processedJpegPath,
                    derivedValueCm = r.dbhCm,
                    confidencePercent = r.confidencePercent,
                    qualityFlags = r.qualityFlags,
                    accepted = accepted,
                    latitude = capturedLocation?.latitude,
                    longitude = capturedLocation?.longitude,
                    locationAccuracyM = capturedLocation?.accuracyM,
                    locationTimestampMs = capturedLocation?.timestampMs,
                    locationSource = capturedLocation?.source
                )
            localRepository.saveMeasurement(entity)
            _measurement.value = entity
            _evidenceSaved.value = true
            if (accepted) {
                CloudSyncManager.requestSync()
                reset()
                onSaved()
            }
          } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
          } catch (e: Exception) {
            _errorMessage.value = "Evidence could not be saved. Please retry Save evidence."
          } finally {
            _isSaving.value = false
          }
        }
    }

    fun retake() = reset()

    private fun reset() {
        _uiState.value = DbhUiState.GUIDANCE
        _result.value = null
        _errorMessage.value = null
        pendingMeasurementId = null
        pendingCalibrationId = null
        _evidenceSaved.value = false
        _measurement.value = null
        capturedLocation = null
        capturedAtMs = 0
    }

    companion object {
        fun factory(context: Context) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return DbhViewModel(
                    MeasurementCoordinator.getInstance(context),
                    TelemetryStore.instance,
                    ConnectionManager.getInstance(context),
                    LocalRepository.getInstance(context)
                ) as T
            }
        }
    }
}
