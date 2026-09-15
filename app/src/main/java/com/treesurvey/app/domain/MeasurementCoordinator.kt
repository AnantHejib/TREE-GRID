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
        focalLengthRatio: Float,
        previewTrunkBounds: RectF,
        cameraIntrinsicsAvailable: Boolean
    ): MeasurementResult {
        val measurementId = UUID.randomUUID().toString()
        Log.i(TAG, "Processing Phone Camera DBH — id=$measurementId range=${rangeM}m")
        if (rangeM !in 0.5f..30f) {
            return MeasurementResult.Error("Enter a measured camera-to-trunk distance between 0.5 m and 30 m")
        }
        if (!focalLengthRatio.isFinite() || focalLengthRatio <= 0f) {
            return MeasurementResult.Error("Phone camera focal length is unavailable")
        }

        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) {
            return MeasurementResult.Error("Failed to read the phone camera image")
        }

        val focalLengthPx = options.outWidth * focalLengthRatio
        var detectionSample = 1
        while (options.outWidth / detectionSample > 960) detectionSample *= 2
        val detectionBitmap = BitmapFactory.decodeByteArray(
            jpegBytes,
            0,
            jpegBytes.size,
            BitmapFactory.Options().apply { inSampleSize = detectionSample }
        ) ?: return MeasurementResult.Error("Failed to decode captured image for trunk confirmation")
        val capturedDetection = YoloTreeDetector.detect(
            detectionBitmap,
            rangeM,
            detectionBitmap.width * focalLengthRatio,
            useTemporalTracking = false,
            publishResult = false
        )
        detectionBitmap.recycle()
        val capturedTrunk = capturedDetection.treeBox ?: return MeasurementResult.Error(
            "Trunk was not detected in the captured image — align one clear trunk and retake"
        )
        val previewWidth = previewTrunkBounds.width().coerceAtLeast(0.001f)
        val widthDisagreement = DbhCaptureValidator.widthDisagreement(
            previewWidth, capturedTrunk.rect.width()
        )
        Log.i(TAG, "Capture validation: confidence=${capturedTrunk.confidence} " +
            "previewWidth=$previewWidth capturedWidth=${capturedTrunk.rect.width()} " +
            "widthDisagreement=$widthDisagreement")
        // Preview analysis and ImageCapture may use different sensor crops.
        // Reject only a weak detection or a major scene change; the final DBH
        // always uses boundaries re-detected on the captured JPEG.
        if (!DbhCaptureValidator.accepts(
                capturedTrunk.confidence, previewWidth, capturedTrunk.rect.width()
            )) {
            return MeasurementResult.Error(
                "Trunk boundaries changed during capture — hold steady and retake"
            )
        }

        val calibration = com.treesurvey.app.network.model.CalibrationData(
            calibrationId = if (cameraIntrinsicsAvailable) "PHONE-INTRINSICS" else "PHONE-OPTICS-ESTIMATE",
            imageWidthPx = options.outWidth,
            imageHeightPx = options.outHeight,
            fx = focalLengthPx,
            fy = focalLengthPx,
            cx = options.outWidth / 2f,
            cy = options.outHeight / 2f,
            laserBoresightX = options.outWidth / 2f,
            laserBoresightY = options.outHeight / 2f
        )
        val result = dbhProcessor.process(
            jpegBytes = jpegBytes,
            rangeM = rangeM,
            calibration = calibration,
            measurementId = measurementId,
            trunkHintNormalized = capturedTrunk.rect,
            additionalQualityFlags = if (cameraIntrinsicsAvailable) 0 else 0x08,
            rangeStdM = maxOf(0.02f, rangeM * 0.02f)
        )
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
        val rangeStdM = 0.008f + (1f - telemetry.rangeQuality.coerceIn(0f, 1f)) * 0.05f
        val result = dbhProcessor.process(
            jpegBytes, telemetry.rangeM, calibration, measurementId, rangeStdM = rangeStdM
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
