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
        previewTrunkBounds: RectF? = null,
        cameraIntrinsicsAvailable: Boolean,
        pitchDeg: Float = 0f,
        rollDeg: Float = 0f,
        isSensorDistance: Boolean = false
    ): MeasurementResult {
        val measurementId = UUID.randomUUID().toString()
        Log.i(TAG, "Processing Phone Camera DBH — id=$measurementId range=${rangeM}m")
        if (rangeM !in 0.3f..35f) {
            return MeasurementResult.Error("Enter a measured camera-to-trunk distance between 0.3 m and 35 m")
        }
        if (!focalLengthRatio.isFinite() || focalLengthRatio <= 0f) {
            return MeasurementResult.Error("Phone camera focal length is unavailable")
        }

        // Save raw phone capture into Treepod_Capture folder
        TreepodStorageManager.saveCapturedImage(context, jpegBytes, measurementId, "phone_raw")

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
            detectionBitmap.width * focalLengthRatio
        )
        detectionBitmap.recycle()
        val capturedTrunk = capturedDetection.treeBox

        if (previewTrunkBounds != null && capturedTrunk != null) {
            val previewWidth = previewTrunkBounds.width().coerceAtLeast(0.001f)
            val widthDisagreement = kotlin.math.abs(capturedTrunk.rect.width() - previewWidth) / previewWidth
            if (widthDisagreement > 0.45f) {
                Log.w(TAG, "Trunk width disagreement ($widthDisagreement) with preview")
            }
        }

        val trunkHint = capturedTrunk?.rect ?: RectF(0.35f, 0.15f, 0.65f, 0.85f)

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
            trunkHintNormalized = trunkHint,
            additionalQualityFlags = if (cameraIntrinsicsAvailable) 0 else 0x08,
            rangeStdM = maxOf(0.02f, rangeM * 0.02f),
            pitchDeg = pitchDeg,
            rollDeg = rollDeg,
            isSensorDistance = isSensorDistance
        )
        Log.i(TAG, "Phone Camera DBH result: $result")
        return result
    }

    /**
     * Execute a complete DBH capture sequence from an external Wi-Fi pod.
     */
    suspend fun captureDbh(
        telemetry: TelemetryFrame,
        trunkHintNormalized: RectF? = null
    ): MeasurementResult {
        val measurementId = UUID.randomUUID().toString()
        val handshake = connectionManager.handshake.value
        val effectiveRange = if (telemetry.rangeValid && telemetry.rangeM in 0.3f..35f) {
            telemetry.rangeM
        } else if (telemetry.rangeM in 0.3f..35f) {
            telemetry.rangeM
        } else {
            1.5f
        }
        Log.i(TAG, "Pod DBH capture initiated — id=$measurementId range=${effectiveRange}m")

        connectionManager.setCapturing()
        val jpegBytes = try {
            connectionManager.triggerAndDownloadJpeg(measurementId)
        } catch (e: Exception) {
            connectionManager.setReady_afterMeasurement()
            return MeasurementResult.Error("Image download failed: ${e.message}")
        }

        if (jpegBytes.isEmpty()) {
            connectionManager.setReady_afterMeasurement()
            return MeasurementResult.Error("Image capture returned 0 bytes. Check camera connection.")
        }

        // Save raw ESP32-CAM capture directly into public Treepod_Capture folder
        TreepodStorageManager.saveCapturedImage(context, jpegBytes, measurementId, "raw")

        connectionManager.setProcessing()
        val calibration = calibrationRepo.get()
        val usesEstimatedOptics = calibration.calibrationId.contains("NOMINAL", ignoreCase = true) ||
            calibration.calibrationId.contains("ESTIMATE", ignoreCase = true) ||
            calibration.calibrationId.startsWith("DEMO", ignoreCase = true)
        val rangeStdM = 0.008f + (1f - telemetry.rangeQuality.coerceIn(0f, 1f)) * 0.05f
        // For manual centering on the ESP32 camera, null allows natural boresight optical centering without artificial width constraints
        val result = dbhProcessor.process(
            jpegBytes = jpegBytes,
            rangeM = effectiveRange,
            calibration = calibration,
            measurementId = measurementId,
            trunkHintNormalized = trunkHintNormalized,
            additionalQualityFlags = if (usesEstimatedOptics) 0x08 else 0,
            rangeStdM = rangeStdM,
            pitchDeg = telemetry.pitchDeg,
            rollDeg = telemetry.rollDeg,
            isSensorDistance = true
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

    /**
     * Compute 3D Pythagorean distance between two sensor targets.
     */
    fun calculateTwoPoint(
        d1: Float, pitch1Deg: Float, roll1Deg: Float,
        d2: Float, pitch2Deg: Float, roll2Deg: Float,
        yaw1Deg: Float = 0f, yaw2Deg: Float = 0f,
        axisMode: TwoPointCalculator.AxisMode = TwoPointCalculator.AxisMode.FULL_3D
    ): MeasurementResult.TwoPoint {
        return TwoPointCalculator.calculate(
            TwoPointCalculator.Point(d1, pitch1Deg, roll1Deg, yaw1Deg),
            TwoPointCalculator.Point(d2, pitch2Deg, roll2Deg, yaw2Deg),
            axisMode = axisMode
        )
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
