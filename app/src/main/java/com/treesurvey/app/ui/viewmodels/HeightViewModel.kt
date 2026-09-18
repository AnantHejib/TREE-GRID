package com.treesurvey.app.ui.viewmodels

import android.content.Context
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
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID

enum class HeightStep { LOCK_RANGE, AIM_BASE, AIM_TOP, RESULT }

data class HeightWizardState(
    val step: HeightStep = HeightStep.LOCK_RANGE,
    val lockedRangeM: Float? = null,
    val lockedRangePitchDeg: Float? = null,
    val baseAngleDeg: Float? = null,
    val result: MeasurementResult.Height? = null,
    val errorMessage: String? = null
)

class HeightViewModel(
    private val coordinator: MeasurementCoordinator,
    private val telemetryStore: TelemetryStore,
    private val connectionManager: ConnectionManager,
    private val localRepository: LocalRepository
) : ViewModel() {

    val telemetry: StateFlow<TelemetryFrame> = telemetryStore.latest
        .stateIn(viewModelScope, SharingStarted.Eagerly, TelemetryFrame.EMPTY)

    private val _wizardState = MutableStateFlow(HeightWizardState())
    val wizardState: StateFlow<HeightWizardState> = _wizardState.asStateFlow()

    /** Step 1: Operator aims at trunk and captures range + pitch. */
    fun captureRange() {
        val tel = telemetry.value
        if (!tel.rangeValid) return
        _wizardState.value = _wizardState.value.copy(
            lockedRangeM = tel.rangeM,
            lockedRangePitchDeg = tel.pitchDeg,
            step = HeightStep.AIM_BASE
        )
    }

    /** Step 2: Aim at tree base, capture pitch angle. */
    fun captureBase() {
        val tel = telemetry.value
        _wizardState.value = _wizardState.value.copy(
            baseAngleDeg = tel.pitchDeg,
            step = HeightStep.AIM_TOP
        )
    }

    /** Step 3: Aim at tree top, calculate height. */
    fun captureTop() {
        val s = _wizardState.value
        val rangeM = s.lockedRangeM ?: return
        val rangePitch = s.lockedRangePitchDeg ?: return
        val baseDeg = s.baseAngleDeg ?: return
        val topDeg = telemetry.value.pitchDeg

        val result = coordinator.calculateHeight(rangeM, rangePitch, baseDeg, topDeg)
        if (result is MeasurementResult.Height) {
            _wizardState.value = _wizardState.value.copy(result = result, step = HeightStep.RESULT)
        } else {
            _wizardState.value = _wizardState.value.copy(
                errorMessage = "Calculation failed",
                step = HeightStep.LOCK_RANGE
            )
        }
    }

    fun accept(deviceSerial: String, calibrationId: String, firmware: String, onSaved: () -> Unit = {}) {
        val r = _wizardState.value.result ?: return
        viewModelScope.launch {
            val loc = com.treesurvey.app.domain.SurveyLocationTracker.currentLocation.value
            localRepository.saveMeasurement(
                MeasurementEntity(
                    measurementId = UUID.randomUUID().toString(),
                    sessionId = TreeSurveySession.currentOrNew(),
                    deviceSerial = deviceSerial,
                    mode = MeasurementMode.HEIGHT,
                    timestampMs = System.currentTimeMillis(),
                    calibrationId = calibrationId,
                    firmwareVersion = firmware,
                    modelVersion = "n/a",
                    rangeM = r.horizontalRangeM,
                    rangeQuality = 1f,
                    pitchDeg = r.topAngleDeg,
                    rollDeg = 0f,
                    batteryPercent = 85,
                    rawAnglesJson = """{"baseDeg":${r.baseAngleDeg},"topDeg":${r.topAngleDeg}}""",
                    derivedValueCm = r.heightM * 100f,
                    confidencePercent = 100,
                    accepted = true,
                    latitude = loc?.latitude,
                    longitude = loc?.longitude,
                    locationAccuracyM = loc?.accuracyM ?: 5f,
                    locationTimestampMs = loc?.timestampMs ?: System.currentTimeMillis(),
                    locationSource = loc?.source ?: "auto_gps"
                )
            )
            CloudSyncManager.requestSync()
            reset()
            onSaved()
        }
    }

    fun retake() = reset()
    private fun reset() { _wizardState.value = HeightWizardState() }

    companion object {
        fun factory(context: Context) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return HeightViewModel(
                    MeasurementCoordinator.getInstance(context),
                    TelemetryStore.instance,
                    ConnectionManager.getInstance(context),
                    LocalRepository.getInstance(context)
                ) as T
            }
        }
    }
}
