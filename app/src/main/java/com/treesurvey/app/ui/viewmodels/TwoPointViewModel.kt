package com.treesurvey.app.ui.viewmodels

import android.content.Context
import androidx.lifecycle.*
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.data.repository.LocalRepository
import com.treesurvey.app.domain.MeasurementCoordinator
import com.treesurvey.app.domain.TreeSurveySession
import com.treesurvey.app.domain.TwoPointCalculator
import com.treesurvey.app.domain.model.MeasurementMode
import com.treesurvey.app.domain.model.MeasurementResult
import com.treesurvey.app.network.CloudSyncManager
import com.treesurvey.app.network.ConnectionManager
import com.treesurvey.app.network.TelemetryStore
import com.treesurvey.app.network.model.TelemetryFrame
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

enum class TwoPointStep { AIM_POINT_1, AIM_POINT_2, RESULT }

data class TwoPointWizardState(
    val step: TwoPointStep = TwoPointStep.AIM_POINT_1,
    val axisMode: TwoPointCalculator.AxisMode = TwoPointCalculator.AxisMode.HEIGHT_PITCH,
    val p1DistanceM: Float? = null,
    val p1PitchDeg: Float? = null,
    val p1RollDeg: Float? = null,
    val p1YawDeg: Float? = null,
    val p2DistanceM: Float? = null,
    val p2PitchDeg: Float? = null,
    val p2RollDeg: Float? = null,
    val p2YawDeg: Float? = null,
    val result: MeasurementResult.TwoPoint? = null,
    val isHardwareSynced: Boolean = false,
    val errorMessage: String? = null
)

class TwoPointViewModel(
    private val coordinator: MeasurementCoordinator,
    private val telemetryStore: TelemetryStore,
    private val connectionManager: ConnectionManager,
    private val localRepository: LocalRepository
) : ViewModel() {

    val telemetry: StateFlow<TelemetryFrame> = telemetryStore.latest
        .stateIn(viewModelScope, SharingStarted.Eagerly, TelemetryFrame.EMPTY)

    private val _wizardState = MutableStateFlow(TwoPointWizardState())
    val wizardState: StateFlow<TwoPointWizardState> = _wizardState.asStateFlow()

    init {
        // Observe hardware telemetry for hardware-initiated point saves (e.g. from physical button or serial)
        viewModelScope.launch {
            telemetry.collectLatest { tel ->
                if (tel.p1Saved && _wizardState.value.step == TwoPointStep.AIM_POINT_1) {
                    _wizardState.update { current ->
                        current.copy(
                            step = TwoPointStep.AIM_POINT_2,
                            p1DistanceM = tel.p1DistM,
                            p1PitchDeg = tel.p1PitchDeg,
                            p1RollDeg = tel.rollDeg,
                            p1YawDeg = tel.p1YawDeg,
                            isHardwareSynced = true
                        )
                    }
                }
                if (tel.p2Saved && _wizardState.value.step == TwoPointStep.AIM_POINT_2) {
                    val p1Dist = _wizardState.value.p1DistanceM ?: tel.p1DistM
                    val p1Pitch = _wizardState.value.p1PitchDeg ?: tel.p1PitchDeg
                    val p1Roll = _wizardState.value.p1RollDeg ?: 0f
                    val p2Dist = tel.p2DistM
                    val p2Pitch = tel.p2PitchDeg
                    val p2Roll = tel.rollDeg

                    val p1Yaw = _wizardState.value.p1YawDeg ?: tel.p1YawDeg
                    val p2Yaw = tel.p2YawDeg

                    val res = coordinator.calculateTwoPoint(
                        p1Dist, p1Pitch, p1Roll, p2Dist, p2Pitch, p2Roll, p1Yaw, p2Yaw,
                        _wizardState.value.axisMode
                    )
                    _wizardState.update { current ->
                        current.copy(
                            step = TwoPointStep.RESULT,
                            p2DistanceM = p2Dist,
                            p2PitchDeg = p2Pitch,
                            p2RollDeg = p2Roll,
                            p2YawDeg = p2Yaw,
                            result = res,
                            isHardwareSynced = true
                        )
                    }
                }
            }
        }
    }

    /** Step 1: Lock Point 1 range and angles. Signals hardware to show 'POINT 1 SAVED' on OLED. */
    fun capturePoint1() {
        val tel = telemetry.value
        if (!tel.rangeValid || tel.rangeM < 0.05f) {
            _wizardState.update {
                it.copy(errorMessage = "Laser range invalid or out of range. Aim laser beam at Point 1 before locking.")
            }
            return
        }
        val dist = tel.rangeM
        val pitch = tel.pitchDeg
        val roll = tel.rollDeg
        val yaw = tel.yawDeg

        viewModelScope.launch {
            connectionManager.savePoint(1)
        }

        _wizardState.update {
            it.copy(
                step = TwoPointStep.AIM_POINT_2,
                p1DistanceM = dist,
                p1PitchDeg = pitch,
                p1RollDeg = roll,
                p1YawDeg = yaw,
                errorMessage = null
            )
        }
    }

    /** Step 2: Lock Point 2 range and angles. Signals hardware to show 'POINT 2 SAVED' + distance on OLED. */
    fun capturePoint2() {
        val s = _wizardState.value
        val p1Dist = s.p1DistanceM ?: return
        val p1Pitch = s.p1PitchDeg ?: return
        val p1Roll = s.p1RollDeg ?: return

        val tel = telemetry.value
        if (!tel.rangeValid || tel.rangeM < 0.05f) {
            _wizardState.update {
                it.copy(errorMessage = "Laser range invalid or out of range. Aim laser beam at Point 2 before locking.")
            }
            return
        }
        val p2Dist = tel.rangeM
        val p2Pitch = tel.pitchDeg
        val p2Roll = tel.rollDeg
        val p2Yaw = tel.yawDeg

        viewModelScope.launch {
            connectionManager.savePoint(2)
        }

        val p1Yaw = s.p1YawDeg ?: 0f
        val res = coordinator.calculateTwoPoint(
            p1Dist, p1Pitch, p1Roll, p2Dist, p2Pitch, p2Roll, p1Yaw, p2Yaw,
            s.axisMode
        )
        _wizardState.update {
            it.copy(
                step = TwoPointStep.RESULT,
                p2DistanceM = p2Dist,
                p2PitchDeg = p2Pitch,
                p2RollDeg = p2Roll,
                p2YawDeg = p2Yaw,
                result = res,
                errorMessage = null
            )
        }
    }

    /** Tare / Zero the Yaw angle on hardware */
    fun zeroYaw() {
        viewModelScope.launch {
            connectionManager.zeroYaw()
        }
    }

    /** Tare / Zero the Laser Horizon Level (Pitch & Roll) on hardware */
    fun zeroLevel() {
        viewModelScope.launch {
            connectionManager.zeroLevel()
        }
    }

    /** Select whether the two-point sweep measures height from pitch or width from yaw. */
    fun selectAxisMode(axisMode: TwoPointCalculator.AxisMode) {
        if (axisMode == _wizardState.value.axisMode) return
        viewModelScope.launch { connectionManager.resetPoints() }
        _wizardState.value = TwoPointWizardState(axisMode = axisMode)
    }

    /** Reset points on both app and hardware OLED */
    fun reset() {
        viewModelScope.launch {
            connectionManager.resetPoints()
        }
        _wizardState.value = TwoPointWizardState(axisMode = _wizardState.value.axisMode)
    }

    /** Save an individual survey point (Point 1 or Point 2) into the database */
    fun saveSinglePoint(
        pointNumber: Int,
        deviceSerial: String = "Treepod_V3",
        calibrationId: String = "FACTORY_CAL",
        firmware: String = "3.0.0",
        onSaved: () -> Unit = {}
    ) {
        val s = _wizardState.value
        val tel = telemetry.value
        val liveDist = if (tel.rangeValid) tel.rangeM else if (tel.rangeM > 0f) tel.rangeM else 1.0f
        val dist = if (pointNumber == 1) (s.p1DistanceM ?: liveDist) else (s.p2DistanceM ?: liveDist)
        val pitch = if (pointNumber == 1) (s.p1PitchDeg ?: tel.pitchDeg) else (s.p2PitchDeg ?: tel.pitchDeg)
        val roll = if (pointNumber == 1) (s.p1RollDeg ?: tel.rollDeg) else (s.p2RollDeg ?: tel.rollDeg)
        val yaw = if (pointNumber == 1) (s.p1YawDeg ?: tel.yawDeg) else (s.p2YawDeg ?: tel.yawDeg)

        if (dist <= 0f) return

        viewModelScope.launch {
            val pPitchRad = Math.toRadians(pitch.toDouble())
            val pRollRad = Math.toRadians(roll.toDouble())
            val horizDist = (dist * kotlin.math.cos(pPitchRad) * kotlin.math.cos(pRollRad)).toFloat()
            val vertElev = (dist * kotlin.math.sin(pPitchRad)).toFloat()

            val json = String.format(
                Locale.US,
                """{"pointNumber":%d,"slantRangeM":%.3f,"pitchDeg":%.1f,"rollDeg":%.1f,"yawDeg":%.1f,"horizontalDistM":%.3f,"verticalElevM":%.3f}""",
                pointNumber, dist, pitch, roll, yaw, horizDist, vertElev
            )
            val loc = com.treesurvey.app.domain.SurveyLocationTracker.currentLocation.value
            localRepository.saveMeasurement(
                MeasurementEntity(
                    measurementId = UUID.randomUUID().toString(),
                    sessionId = TreeSurveySession.currentOrNew(),
                    deviceSerial = deviceSerial,
                    mode = MeasurementMode.POINT,
                    timestampMs = System.currentTimeMillis(),
                    calibrationId = calibrationId,
                    firmwareVersion = firmware,
                    modelVersion = "n/a",
                    rangeM = dist,
                    rangeQuality = 1f,
                    pitchDeg = pitch,
                    rollDeg = roll,
                    batteryPercent = telemetry.value.batteryPercent,
                    rawAnglesJson = json,
                    derivedValueCm = dist * 100f,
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
            onSaved()
        }
    }

    /** Save both Point 1 and Point 2 individually as permanent survey points */
    fun saveBothPoints(
        deviceSerial: String = "Treepod_V3",
        calibrationId: String = "FACTORY_CAL",
        firmware: String = "3.0.0",
        onSaved: () -> Unit = {}
    ) {
        saveSinglePoint(1, deviceSerial, calibrationId, firmware) {
            saveSinglePoint(2, deviceSerial, calibrationId, firmware) {
                onSaved()
            }
        }
    }

    fun retake() = reset()

    /** Save measurement to local database and sync to cloud */
    fun accept(deviceSerial: String, calibrationId: String, firmware: String, onSaved: () -> Unit = {}) {
        val r = _wizardState.value.result ?: return
        val s = _wizardState.value
        viewModelScope.launch {
            val measurementType = if (s.axisMode == TwoPointCalculator.AxisMode.WIDTH_YAW) "WIDTH" else "HEIGHT"
            val angleSource = if (s.axisMode == TwoPointCalculator.AxisMode.WIDTH_YAW) "YAW" else "PITCH"
            val anglesJson = String.format(
                Locale.US,
                """{"measurementType":"%s","angleSource":"%s","p1Dist":%.3f,"p1Pitch":%.1f,"p1Roll":%.1f,"p1Yaw":%.1f,"p2Dist":%.3f,"p2Pitch":%.1f,"p2Roll":%.1f,"p2Yaw":%.1f,"horizDist":%.3f,"deltaZ":%.3f,"calcMethod":"AXIS_PYTHAGORAS"}""",
                measurementType, angleSource,
                s.p1DistanceM ?: 0f, s.p1PitchDeg ?: 0f, s.p1RollDeg ?: 0f, s.p1YawDeg ?: 0f,
                s.p2DistanceM ?: 0f, s.p2PitchDeg ?: 0f, s.p2RollDeg ?: 0f, s.p2YawDeg ?: 0f,
                r.horizontalDistanceM, r.verticalHeightM
            )
            val loc = com.treesurvey.app.domain.SurveyLocationTracker.currentLocation.value
            localRepository.saveMeasurement(
                MeasurementEntity(
                    measurementId = UUID.randomUUID().toString(),
                    sessionId = TreeSurveySession.currentOrNew(),
                    deviceSerial = deviceSerial,
                    mode = MeasurementMode.TWO_POINT,
                    timestampMs = System.currentTimeMillis(),
                    calibrationId = calibrationId,
                    firmwareVersion = firmware,
                    modelVersion = "n/a",
                    rangeM = r.directDistanceM,
                    rangeQuality = 1f,
                    pitchDeg = s.p2PitchDeg ?: 0f,
                    rollDeg = s.p2RollDeg ?: 0f,
                    batteryPercent = telemetry.value.batteryPercent,
                    rawAnglesJson = anglesJson,
                    derivedValueCm = r.directDistanceM * 100f,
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

    companion object {
        fun factory(context: Context) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return TwoPointViewModel(
                    MeasurementCoordinator.getInstance(context),
                    TelemetryStore.instance,
                    ConnectionManager.getInstance(context),
                    LocalRepository.getInstance(context)
                ) as T
            }
        }
    }
}
