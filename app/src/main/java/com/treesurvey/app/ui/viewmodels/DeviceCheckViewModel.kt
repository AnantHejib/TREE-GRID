package com.treesurvey.app.ui.viewmodels

import android.content.Context
import androidx.lifecycle.*
import com.treesurvey.app.domain.CalibrationRepository
import com.treesurvey.app.domain.model.AppState
import com.treesurvey.app.domain.model.CheckStatus
import com.treesurvey.app.domain.model.PreflightResult
import com.treesurvey.app.network.ConnectionManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class DeviceCheckViewModel(
    private val connectionManager: ConnectionManager,
    private val calibrationRepo: CalibrationRepository
) : ViewModel() {

    private val _preflight = MutableStateFlow(PreflightResult())
    val preflight: StateFlow<PreflightResult> = _preflight.asStateFlow()

    private val _done = MutableStateFlow(false)
    val done: StateFlow<Boolean> = _done.asStateFlow()

    init {
        runPreflight()
    }

    private fun runPreflight() {
        viewModelScope.launch {
            val handshake = connectionManager.handshake.value

            // Camera
            _preflight.value = _preflight.value.copy(camera = CheckStatus.CHECKING)
            delay(500)
            _preflight.value = _preflight.value.copy(
                camera = if (handshake?.cameraAvailable == true) CheckStatus.PASS else CheckStatus.FAIL
            )

            // Rangefinder
            _preflight.value = _preflight.value.copy(rangefinder = CheckStatus.CHECKING)
            delay(400)
            _preflight.value = _preflight.value.copy(
                rangefinder = if (handshake?.rangefinderAvailable == true) CheckStatus.PASS else CheckStatus.FAIL
            )

            // IMU
            _preflight.value = _preflight.value.copy(imu = CheckStatus.CHECKING)
            delay(400)
            _preflight.value = _preflight.value.copy(
                imu = if (handshake?.imuAvailable == true) CheckStatus.PASS else CheckStatus.FAIL
            )

            // Calibration
            _preflight.value = _preflight.value.copy(calibration = CheckStatus.CHECKING)
            delay(300)
            val cal = handshake?.calibration
            val calOk = cal?.calibrationId?.isNotEmpty() == true
            if (calOk && cal != null) calibrationRepo.update(cal)
            _preflight.value = _preflight.value.copy(
                calibration = if (calOk) CheckStatus.PASS else CheckStatus.FAIL
            )

            // Battery
            _preflight.value = _preflight.value.copy(battery = CheckStatus.CHECKING)
            delay(300)
            _preflight.value = _preflight.value.copy(
                battery = if (handshake?.batteryCritical == false) CheckStatus.PASS else CheckStatus.FAIL
            )

            // Final decision
            if (_preflight.value.allPassed) {
                connectionManager.setReady()
            }
            _done.value = true
        }
    }

    companion object {
        fun factory(context: Context) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return DeviceCheckViewModel(
                    ConnectionManager.getInstance(context),
                    CalibrationRepository.instance
                ) as T
            }
        }
    }
}
