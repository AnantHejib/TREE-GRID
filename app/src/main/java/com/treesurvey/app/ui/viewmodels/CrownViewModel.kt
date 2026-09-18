package com.treesurvey.app.ui.viewmodels

import android.content.Context
import androidx.lifecycle.*
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.data.repository.LocalRepository
import com.treesurvey.app.domain.MeasurementCoordinator
import com.treesurvey.app.domain.TreeSurveySession
import com.treesurvey.app.domain.model.MeasurementMode
import com.treesurvey.app.domain.model.MeasurementResult
import com.treesurvey.app.network.TelemetryStore
import com.treesurvey.app.network.CloudSyncManager
import com.treesurvey.app.network.model.TelemetryFrame
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID

enum class CrownStep { LOCK_DISTANCE, SET_LEFT, SET_RIGHT, RESULT }

data class CrownWizardState(
    val step: CrownStep = CrownStep.LOCK_DISTANCE,
    val lockedDistanceM: Float? = null,
    val leftAngleDeg: Float? = null,
    val yawReferenceAtLeft: Float = 0f,
    val result: MeasurementResult.Crown? = null,
    val errorMessage: String? = null
)

class CrownViewModel(
    private val coordinator: MeasurementCoordinator,
    private val telemetryStore: TelemetryStore,
    private val localRepository: LocalRepository
) : ViewModel() {

    val telemetry: StateFlow<TelemetryFrame> = telemetryStore.latest
        .stateIn(viewModelScope, SharingStarted.Eagerly, TelemetryFrame.EMPTY)

    private val _wizardState = MutableStateFlow(CrownWizardState())
    val wizardState: StateFlow<CrownWizardState> = _wizardState.asStateFlow()

    /** Step 1: Lock horizontal distance to trunk. */
    fun lockDistance() {
        val tel = telemetry.value
        if (!tel.rangeValid) return
        // Use range × cos(pitch) to get horizontal distance
        val hDist = tel.rangeM * Math.cos(Math.toRadians(tel.pitchDeg.toDouble())).toFloat()
        _wizardState.value = _wizardState.value.copy(
            lockedDistanceM = hDist,
            step = CrownStep.SET_LEFT
        )
    }

    /** Step 2: Aim at left crown edge — reset yaw reference to 0. */
    fun setLeft() {
        _wizardState.value = _wizardState.value.copy(
            leftAngleDeg = 0f,
            yawReferenceAtLeft = 0f,
            step = CrownStep.SET_RIGHT
        )
    }

    /** Step 3: After sweeping to right edge, capture relative yaw and compute width. */
    fun setRight(relativeYawDeg: Float) {
        val s = _wizardState.value
        val dist = s.lockedDistanceM ?: return

        val result = coordinator.calculateCrown(dist, 0f, relativeYawDeg)
        if (result is MeasurementResult.Crown) {
            _wizardState.value = s.copy(result = result, step = CrownStep.RESULT)
        } else {
            _wizardState.value = s.copy(errorMessage = "Failed to compute crown width", step = CrownStep.LOCK_DISTANCE)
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
                    mode = MeasurementMode.CROWN,
                    timestampMs = System.currentTimeMillis(),
                    calibrationId = calibrationId,
                    firmwareVersion = firmware,
                    modelVersion = "n/a",
                    rangeM = r.distanceM,
                    rangeQuality = 1f,
                    pitchDeg = 0f,
                    rollDeg = 0f,
                    batteryPercent = 85,
                    rawAnglesJson = """{"leftDeg":${r.leftAngleDeg},"rightDeg":${r.rightAngleDeg}}""",
                    derivedValueCm = r.crownWidthM * 100f,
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
    private fun reset() { _wizardState.value = CrownWizardState() }

    companion object {
        fun factory(context: Context) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return CrownViewModel(
                    MeasurementCoordinator.getInstance(context),
                    TelemetryStore.instance,
                    LocalRepository.getInstance(context)
                ) as T
            }
        }
    }
}
