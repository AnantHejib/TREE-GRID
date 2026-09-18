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
import com.treesurvey.app.domain.SurveyLocationTracker
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID

enum class DbhUiState { GUIDANCE, CAPTURING, PROCESSING, RESULT, ERROR }

class DbhViewModel(
    private val coordinator: MeasurementCoordinator,
    private val telemetryStore: TelemetryStore,
    private val connectionManager: ConnectionManager,
    private val localRepository: LocalRepository,
    private val context: Context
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
        capturedLocation = liveLocation ?: SurveyLocationTracker.getCurrentOrLastKnown(context)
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
        focalLengthRatio: Float,
        trunkBounds: RectF? = null,
        cameraIntrinsicsAvailable: Boolean
    ) {
        val tel = telemetry.value
        val isSensor = tel.rangeValid || (!tel.rangeM.isNaN() && tel.rangeM > 0f)
        _uiState.value = DbhUiState.PROCESSING
        viewModelScope.launch {
            val res = coordinator.processPhoneCameraDbh(
                jpegBytes = jpegBytes,
                rangeM = rangeM,
                focalLengthRatio = focalLengthRatio,
                previewTrunkBounds = trunkBounds,
                cameraIntrinsicsAvailable = cameraIntrinsicsAvailable,
                pitchDeg = tel.pitchDeg,
                rollDeg = tel.rollDeg,
                isSensorDistance = isSensor
            )
            _result.value = res
            when (res) {
                is MeasurementResult.Dbh -> {
                    pendingMeasurementId = UUID.randomUUID().toString()
                    pendingCalibrationId = if (cameraIntrinsicsAvailable) "PHONE-INTRINSICS" else "PHONE-OPTICS-ESTIMATE"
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
    fun onTrigger(trunkHint: RectF? = null) {
        freezeLocation()
        val tel = telemetry.value
        _uiState.value = DbhUiState.CAPTURING
        viewModelScope.launch {
            val res = coordinator.captureDbh(tel, trunkHint)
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

    /** Save and accept the current result instantly with live location. */
    private fun saveEvidenceAutomatically() {
        val handshake = connectionManager.handshake.value
        accept(
            deviceSerial = handshake?.deviceSerial ?: "PHONE",
            calibrationId = handshake?.calibration?.calibrationId ?: "PHONE",
            firmwareVersion = handshake?.firmwareVersion ?: "PHONE",
            accepted = true,
            autoSaved = true
        )
    }

    fun accept(deviceSerial: String, calibrationId: String, firmwareVersion: String,
               accepted: Boolean = true, autoSaved: Boolean = false, onSaved: () -> Unit = {}) {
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
            val loc = capturedLocation ?: liveLocation ?: SurveyLocationTracker.getCurrentOrLastKnown(context)
            val entity = MeasurementEntity(
                    measurementId = id,
                    sessionId = TreeSurveySession.currentOrNew(),
                    deviceSerial = previous?.deviceSerial ?: deviceSerial,
                    mode = MeasurementMode.DBH,
                    timestampMs = previous?.timestampMs ?: capturedAtMs.takeIf { it > 0 } ?: System.currentTimeMillis(),
                    calibrationId = calibration,
                    firmwareVersion = previous?.firmwareVersion ?: firmwareVersion,
                    modelVersion = "V1.2-YOLO11S-URBAN-EDGE",
                    rangeM = r.rangeM,
                    rangeQuality = 1f,
                    pitchDeg = r.pitchDeg,
                    rollDeg = r.rollDeg,
                    batteryPercent = 95,
                    jpegPath = r.processedJpegPath,
                    derivedValueCm = r.dbhCm,
                    confidencePercent = r.confidencePercent,
                    qualityFlags = r.qualityFlags,
                    accepted = accepted,
                    latitude = loc?.latitude,
                    longitude = loc?.longitude,
                    locationAccuracyM = loc?.accuracyM ?: 5f,
                    locationTimestampMs = loc?.timestampMs ?: System.currentTimeMillis(),
                    locationSource = loc?.source ?: "auto_gps"
                )
            localRepository.saveMeasurement(entity)
            _measurement.value = entity
            _evidenceSaved.value = true
            CloudSyncManager.requestSync()
            if (!autoSaved) {
                reset()
                onSaved()
            }
          } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
          } catch (e: Exception) {
            _errorMessage.value = "Evidence could not be saved: ${e.message}"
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
                    LocalRepository.getInstance(context),
                    context.applicationContext
                ) as T
            }
        }
    }
}
