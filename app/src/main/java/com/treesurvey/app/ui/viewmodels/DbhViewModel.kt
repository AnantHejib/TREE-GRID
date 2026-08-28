package com.treesurvey.app.ui.viewmodels

import android.content.Context
import androidx.lifecycle.*
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.data.repository.LocalRepository
import com.treesurvey.app.domain.MeasurementCoordinator
import com.treesurvey.app.domain.model.MeasurementMode
import com.treesurvey.app.domain.model.MeasurementResult
import com.treesurvey.app.network.ConnectionManager
import com.treesurvey.app.network.TelemetryStore
import com.treesurvey.app.network.model.TelemetryFrame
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

    private var pendingMeasurementId: String? = null

    /**
     * Process an image captured directly by the Phone Camera.
     */
    fun onPhoneCameraCaptured(jpegBytes: ByteArray) {
        val tel = telemetry.value
        val range = if (tel.rangeValid && tel.rangeM > 0) tel.rangeM else 3.5f
        _uiState.value = DbhUiState.PROCESSING
        viewModelScope.launch {
            val res = coordinator.processPhoneCameraDbh(jpegBytes, range)
            _result.value = res
            when (res) {
                is MeasurementResult.Dbh -> {
                    pendingMeasurementId = UUID.randomUUID().toString()
                    _uiState.value = DbhUiState.RESULT
                }
                is MeasurementResult.Error -> {
                    _errorMessage.value = res.reason
                    _uiState.value = DbhUiState.ERROR
                }
                else -> _uiState.value = DbhUiState.ERROR
            }
        }
    }

    /** Operator presses the trigger button for external pod. */
    fun onTrigger() {
        val tel = telemetry.value
        _uiState.value = DbhUiState.CAPTURING
        viewModelScope.launch {
            val res = coordinator.captureDbh(tel)
            _result.value = res
            when (res) {
                is MeasurementResult.Dbh -> {
                    pendingMeasurementId = UUID.randomUUID().toString()
                    _uiState.value = DbhUiState.RESULT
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
    fun accept(deviceSerial: String, calibrationId: String, firmwareVersion: String) {
        val r = result.value as? MeasurementResult.Dbh ?: return
        val id = pendingMeasurementId ?: UUID.randomUUID().toString()
        viewModelScope.launch {
            localRepository.saveMeasurement(
                MeasurementEntity(
                    measurementId = id,
                    sessionId = "session-phone-cv",
                    deviceSerial = deviceSerial,
                    mode = MeasurementMode.DBH,
                    timestampMs = System.currentTimeMillis(),
                    calibrationId = calibrationId,
                    firmwareVersion = firmwareVersion,
                    modelVersion = "V1.1-CV-Edge",
                    rangeM = r.rangeM,
                    rangeQuality = 1f,
                    pitchDeg = 0f,
                    rollDeg = 0f,
                    batteryPercent = 95,
                    jpegPath = r.processedJpegPath,
                    derivedValueCm = r.dbhCm,
                    confidencePercent = r.confidencePercent,
                    qualityFlags = r.qualityFlags,
                    accepted = true
                )
            )
        }
        reset()
    }

    fun retake() = reset()

    private fun reset() {
        _uiState.value = DbhUiState.GUIDANCE
        _result.value = null
        _errorMessage.value = null
        pendingMeasurementId = null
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
