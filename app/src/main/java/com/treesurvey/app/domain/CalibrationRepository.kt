package com.treesurvey.app.domain

import com.treesurvey.app.network.model.CalibrationData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages active and custom system machine calibration profiles.
 * Provides intrinsics to [DbhProcessor], [HeightCalculator], [CrownCalculator], and [ArTreeTracker].
 */
class CalibrationRepository private constructor() {

    private val _calibration = MutableStateFlow<CalibrationData?>(CalibrationData.DEMO)
    val calibration: StateFlow<CalibrationData?> = _calibration.asStateFlow()

    fun update(cal: CalibrationData) {
        _calibration.value = cal
    }

    fun clear() {
        _calibration.value = CalibrationData.DEMO
    }

    fun get(): CalibrationData = _calibration.value ?: CalibrationData.DEMO

    companion object {
        val instance: CalibrationRepository by lazy { CalibrationRepository() }
    }
}
