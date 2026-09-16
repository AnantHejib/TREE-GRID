package com.treesurvey.app.domain

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.RectF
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
    suspend fun processPhoneCameraDbh(
        jpegBytes: ByteArray,
        rangeM: Float,
        calibration: com.treesurvey.app.network.model.CalibrationData,
        previewTrunkBounds: RectF,
        cameraIntrinsicsAvailable: Boolean,
        measurementRowNormalized: Float = 0.5f,
        heightConfirmed: Boolean,
        rangeStdM: Float
    ): MeasurementResult = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val measurementId = UUID.randomUUID().toString()
        if (!heightConfirmed) return@withContext MeasurementResult.Error(
            "Confirm the height mark is at breast height before measuring"
        )
        if (!rangeM.isFinite() || rangeM !in 0.5f..30f ||
            !rangeStdM.isFinite() || rangeStdM <= 0f || rangeStdM > rangeM * 0.1f) {
            return@withContext MeasurementResult.Error("Enter a measured lens-to-bark distance and its uncertainty")
        }
        if (!measurementRowNormalized.isFinite() || measurementRowNormalized !in 0.12f..0.88f ||
            !calibration.fx.isFinite() || calibration.fx <= 0f ||
            !calibration.fy.isFinite() || calibration.fy <= 0f) {
            return@withContext MeasurementResult.Error("Phone camera calibration or height mark is unavailable")
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0 ||
            options.outWidth != calibration.imageWidthPx || options.outHeight != calibration.imageHeightPx) {
            return@withContext MeasurementResult.Error("Capture dimensions do not match camera calibration")
        }
        var detectionSample = 1
        while (maxOf(options.outWidth, options.outHeight) / detectionSample > 1280) detectionSample *= 2
        val detectionBitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size,
            BitmapFactory.Options().apply { inSampleSize = detectionSample }
        ) ?: return@withContext MeasurementResult.Error("Failed to decode captured image for trunk confirmation")
        val capturedDetection = try {
            YoloTreeDetector.detect(
                detectionBitmap, rangeM,
                calibration.fx * detectionBitmap.width.toFloat() / options.outWidth,
                useTemporalTracking = false, publishResult = false,
                measurementRowNormalized = measurementRowNormalized
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Captured trunk confirmation failed", e)
            return@withContext MeasurementResult.Error("Captured trunk confirmation failed. Please retake")
        } finally { detectionBitmap.recycle() }
        val capturedTrunk = capturedDetection.treeBox ?: return@withContext MeasurementResult.Error(
            "Trunk was not detected at the marked height. Align one clear trunk and retake"
        )
        val captureLeft = capturedTrunk.measurementLeftNormalized
        val captureRight = capturedTrunk.measurementRightNormalized
        if (!DbhCaptureValidator.accepts(capturedTrunk.confidence,
                previewTrunkBounds.width(), captureRight - captureLeft,
                previewTrunkBounds.centerX(), (captureLeft + captureRight) / 2f)) {
            return@withContext MeasurementResult.Error(
                "Trunk boundaries changed during capture. Hold steady at the height mark and retake"
            )
        }
        val capturedBandBounds = RectF(capturedTrunk.rect).apply {
            left = captureLeft
            right = captureRight
        }
        dbhProcessor.process(
            jpegBytes = jpegBytes,
            rangeM = rangeM,
            calibration = calibration,
            measurementId = measurementId,
            trunkHintNormalized = capturedBandBounds,
            additionalQualityFlags = if (cameraIntrinsicsAvailable) 0 else 0x08,
            rangeStdM = rangeStdM,
            measurementRowNormalized = measurementRowNormalized,
            heightConfirmed = heightConfirmed,
            // Explicit assumptions until calibration is verified against a target.
            focalRelativeStd = if (cameraIntrinsicsAvailable) 0.02f else 0.08f
        )
    }

    /**
     * Execute a complete DBH capture sequence from an external Wi-Fi pod.
     */
    suspend fun captureDbh(
        telemetry: TelemetryFrame,
        heightConfirmed: Boolean,
        rangeStdM: Float
    ): MeasurementResult {
        val measurementId = UUID.randomUUID().toString()
        if (!heightConfirmed) return MeasurementResult.Error("Confirm the marked breast height before measuring")
        if (telemetry.isStale || !telemetry.rangeValid || !telemetry.motionBelowThreshold) {
            return MeasurementResult.Error("A fresh, stable TreePod distance is required")
        }
        val calibration = calibrationRepo.get()
        if (!calibration.isUsable || calibration.calibrationId.startsWith("DEMO")) {
            return MeasurementResult.Error("Calibrate the TreePod camera before taking survey measurements")
        }
        if (!rangeStdM.isFinite() || rangeStdM <= 0f || rangeStdM > telemetry.rangeM * 0.1f) {
            return MeasurementResult.Error("Provide the rangefinder measurement uncertainty")
        }
        Log.i(TAG, "Pod DBH capture started — id=$measurementId range=${telemetry.rangeM}m")

        connectionManager.setCapturing()
        val capture = try {
            connectionManager.triggerAndDownloadJpeg(measurementId)
        } catch (e: Exception) {
            connectionManager.setReady_afterMeasurement()
            return MeasurementResult.Error("Image download failed: ${e.message}")
        }

        connectionManager.setProcessing()
        // Firmware binds this range to the actual JPEG exposure and checks stability.
        if (!capture.rangeM.isFinite() || capture.rangeM !in 0.5f..30f) {
            return MeasurementResult.Error("Capture has no synchronized range reading")
        }
        val result = dbhProcessor.process(
            capture.jpeg, capture.rangeM, calibration, measurementId,
            rangeStdM = rangeStdM, heightConfirmed = heightConfirmed,
            measurementRowNormalized = calibration.laserBoresightY / calibration.imageHeightPx
        )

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
