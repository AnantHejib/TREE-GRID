package com.treesurvey.app.ui.viewmodels

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.treesurvey.app.domain.CalibrationRepository
import com.treesurvey.app.network.ConnectionManager
import com.treesurvey.app.network.TelemetryStore
import com.treesurvey.app.network.model.CalibrationData
import com.treesurvey.app.network.model.TelemetryFrame
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

enum class CalibrationStep(val title: String, val subtitle: String) {
    CAMERA_INTRINSICS("Camera Intrinsics", "Calibrate optical focal length fx/fy and radial distortion k1/k2"),
    LASER_BORESIGHT("Laser Boresight", "Align crosshair center with laser rangefinder optical axis"),
    IMU_HORIZON("IMU Horizon Level", "Zero out pitch/roll offset and gravity vector orientation"),
    RANGEFINDER("Range Scale Factor", "Calibrate laser distance offset against physical benchmark tape"),
    VERIFY_SUMMARY("Profile Summary", "Review and apply calibrated machine profile to system")
}

class CalibrationViewModel(
    private val calibrationRepo: CalibrationRepository,
    private val telemetryStore: TelemetryStore,
    private val connectionManager: ConnectionManager? = null
) : ViewModel() {

    val telemetry: StateFlow<TelemetryFrame> = telemetryStore.latest
        .stateIn(viewModelScope, SharingStarted.Eagerly, TelemetryFrame.EMPTY)

    private val _currentStep = MutableStateFlow(CalibrationStep.CAMERA_INTRINSICS)
    val currentStep: StateFlow<CalibrationStep> = _currentStep.asStateFlow()

    // Calibration Parameters
    private val _calibrationId = MutableStateFlow("CAL-V2-" + System.currentTimeMillis().toString().takeLast(4))
    val calibrationId: StateFlow<String> = _calibrationId.asStateFlow()

    private val _fx = MutableStateFlow(2800f)
    val fx: StateFlow<Float> = _fx.asStateFlow()

    private val _fy = MutableStateFlow(2800f)
    val fy: StateFlow<Float> = _fy.asStateFlow()

    private val _cx = MutableStateFlow(1296f)
    val cx: StateFlow<Float> = _cx.asStateFlow()

    private val _cy = MutableStateFlow(972f)
    val cy: StateFlow<Float> = _cy.asStateFlow()

    private val _k1 = MutableStateFlow(-0.12f)
    val k1: StateFlow<Float> = _k1.asStateFlow()

    private val _k2 = MutableStateFlow(0.08f)
    val k2: StateFlow<Float> = _k2.asStateFlow()

    private val _boresightX = MutableStateFlow(1296f)
    val boresightX: StateFlow<Float> = _boresightX.asStateFlow()

    private val _boresightY = MutableStateFlow(972f)
    val boresightY: StateFlow<Float> = _boresightY.asStateFlow()

    private val _imuOffsetDeg = MutableStateFlow(0.5f)
    val imuOffsetDeg: StateFlow<Float> = _imuOffsetDeg.asStateFlow()

    private val _rangeOffsetM = MutableStateFlow(0.0f)
    val rangeOffsetM: StateFlow<Float> = _rangeOffsetM.asStateFlow()

    private val _savedSuccess = MutableStateFlow(false)
    val savedSuccess: StateFlow<Boolean> = _savedSuccess.asStateFlow()

    init {
        // Load initial from repo
        val current = calibrationRepo.get()
        _calibrationId.value = current.calibrationId
        _fx.value = current.fx
        _fy.value = current.fy
        _cx.value = current.cx
        _cy.value = current.cy
        _k1.value = current.k1
        _k2.value = current.k2
        _boresightX.value = current.laserBoresightX
        _boresightY.value = current.laserBoresightY
        _imuOffsetDeg.value = current.imuToLaserOffsetDeg
    }

    fun setStep(step: CalibrationStep) {
        _currentStep.value = step
    }

    fun nextStep() {
        val steps = CalibrationStep.entries
        val nextIdx = (_currentStep.value.ordinal + 1).coerceAtMost(steps.size - 1)
        _currentStep.value = steps[nextIdx]
    }

    fun prevStep() {
        val steps = CalibrationStep.entries
        val prevIdx = (_currentStep.value - 1).ordinal.coerceAtLeast(0)
        _currentStep.value = steps[prevIdx]
    }

    // Param setters
    fun updateFx(v: Float) { _fx.value = v; _fy.value = v }
    fun updateK1(v: Float) { _k1.value = v }
    fun updateK2(v: Float) { _k2.value = v }
    fun updateBoresight(bx: Float, by: Float) { _boresightX.value = bx; _boresightY.value = by }
    fun updateImuOffset(deg: Float) { _imuOffsetDeg.value = deg }
    fun zeroImuFromCurrent() {
        val tel = telemetry.value
        _imuOffsetDeg.value = tel.pitchDeg
    }

    // Auto-Calibration Straight Alignment State
    private val _autoCalibratedSuccess = MutableStateFlow(false)
    val autoCalibratedSuccess: StateFlow<Boolean> = _autoCalibratedSuccess.asStateFlow()

    private val _autoAlignCountdownProgress = MutableStateFlow(0f)
    val autoAlignCountdownProgress: StateFlow<Float> = _autoAlignCountdownProgress.asStateFlow()

    fun updateAlignCountdown(progress: Float) {
        _autoAlignCountdownProgress.value = progress
        if (progress >= 1.0f) {
            autoCalibrateStraight()
        }
    }

    fun autoCalibrateStraight() {
        val tel = telemetry.value
        _imuOffsetDeg.value = tel.pitchDeg
        viewModelScope.launch {
            connectionManager?.zeroYaw()
            saveAndApplyCalibration()
            _autoCalibratedSuccess.value = true
        }
    }

    fun resetAutoCalibratedFlag() {
        _autoCalibratedSuccess.value = false
        _autoAlignCountdownProgress.value = 0f
    }

    fun updateRangeOffset(offsetM: Float) { _rangeOffsetM.value = offsetM }

    fun loadPreset(presetName: String) {
        when (presetName) {
            "PHONE_AR" -> {
                _fx.value = 1550f
                _fy.value = 1550f
                _cx.value = 540f
                _cy.value = 960f
                _k1.value = -0.05f
                _k2.value = 0.02f
                _boresightX.value = 540f
                _boresightY.value = 960f
                _imuOffsetDeg.value = 0.0f
            }
            "TREEPOD_5MP" -> {
                _fx.value = 2800f
                _fy.value = 2800f
                _cx.value = 1296f
                _cy.value = 972f
                _k1.value = -0.12f
                _k2.value = 0.08f
                _boresightX.value = 1296f
                _boresightY.value = 972f
                _imuOffsetDeg.value = 0.5f
            }
            "PRECISION_ZOOM" -> {
                _fx.value = 3600f
                _fy.value = 3600f
                _cx.value = 1296f
                _cy.value = 972f
                _k1.value = -0.02f
                _k2.value = 0.01f
                _boresightX.value = 1296f
                _boresightY.value = 972f
                _imuOffsetDeg.value = 0.2f
            }
        }
    }

    /**
     * Commit the new calibration to active runtime.
     */
    fun saveAndApplyCalibration() {
        val cal = CalibrationData(
            calibrationId = _calibrationId.value,
            imageWidthPx = 2592,
            imageHeightPx = 1944,
            fx = _fx.value,
            fy = _fy.value,
            cx = _cx.value,
            cy = _cy.value,
            k1 = _k1.value,
            k2 = _k2.value,
            laserBoresightX = _boresightX.value,
            laserBoresightY = _boresightY.value,
            imuToLaserOffsetDeg = _imuOffsetDeg.value
        )
        calibrationRepo.update(cal)
        _savedSuccess.value = true
    }

    companion object {
        fun factory(context: Context) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return CalibrationViewModel(
                    CalibrationRepository.instance,
                    TelemetryStore.instance,
                    ConnectionManager.getInstance(context)
                ) as T
            }
        }
    }
}
private operator fun CalibrationStep.minus(i: Int): CalibrationStep {
    val idx = (this.ordinal - i).coerceAtLeast(0)
    return CalibrationStep.entries[idx]
}
