package com.treesurvey.app.domain

import android.content.Context
import android.util.Log
import com.treesurvey.app.domain.model.MeasurementMode
import com.treesurvey.app.domain.model.MeasurementResult
import com.treesurvey.app.network.ConnectionManager
import com.treesurvey.app.network.model.TelemetryFrame
import java.util.UUID

private const val TAG = "MeasurementCoordinator"

/**
 * Central coordinator for the measurement state machine.
 * Supports both Phone Camera CV analysis and external Sensor Pod capture.
 */
class MeasurementCoordinator(
    private val context: Context,
    private val connectionManager: ConnectionManager,
    private val calibrationRepo: CalibrationRepository,
    private val dbhProcessor: DbhProcessor
) {

    /**
     * Process a photo captured directly by the Phone Camera through the full CV pipeline.
     */
    suspend fun processPhoneCameraDbh(jpegBytes: ByteArray, rangeM: Float): MeasurementResult {
        val measurementId = UUID.randomUUID().toString()
        Log.i(TAG, "Processing Phone Camera DBH — id=$measurementId range=${rangeM}m")
        val calibration = calibrationRepo.get()
        val result = dbhProcessor.process(jpegBytes, rangeM, calibration, measurementId)
        Log.i(TAG, "Phone Camera DBH result: $result")
        return result
    }

    /**
     * Execute a complete DBH capture sequence from an external Wi-Fi pod.
     */
    suspend fun captureDbh(telemetry: TelemetryFrame): MeasurementResult {
        val measurementId = UUID.randomUUID().toString()
        Log.i(TAG, "Pod DBH capture started — id=$measurementId range=${telemetry.rangeM}m")

        connectionManager.setCapturing()
        val jpegBytes = try {
            connectionManager.triggerAndDownloadJpeg(measurementId)
        } catch (e: Exception) {
            connectionManager.setReady_afterMeasurement()
            return MeasurementResult.Error("Image download failed: ${e.message}")
        }

        connectionManager.setProcessing()
        val calibration = calibrationRepo.get()
        val result = dbhProcessor.process(jpegBytes, telemetry.rangeM, calibration, measurementId)

        Log.i(TAG, "DBH result: $result")
        return result
    }

    /**
     * Compute tree height.
     */
    fun calculateHeight(
        slantRangeM: Float,
        rangePitchDeg: Float,
        baseAngleDeg: Float,
        topAngleDeg: Float
    ): MeasurementResult {
        return HeightCalculator.calculate(slantRangeM, rangePitchDeg, baseAngleDeg, topAngleDeg)
    }

    /**
     * Compute crown width from locked distance and angular sweep.
     */
    fun calculateCrown(
        distanceM: Float,
        leftAngleDeg: Float,
        rightAngleDeg: Float
    ): MeasurementResult {
        return CrownCalculator.calculate(distanceM, leftAngleDeg, rightAngleDeg)
    }

    companion object {
        @Volatile
        private var INSTANCE: MeasurementCoordinator? = null

        fun getInstance(context: Context): MeasurementCoordinator {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: run {
                    val cm = ConnectionManager.getInstance(context)
                    val cal = CalibrationRepository.instance
                    val dbh = DbhProcessor(context)
                    MeasurementCoordinator(context, cm, cal, dbh).also { INSTANCE = it }
                }
            }
        }
    }
}
