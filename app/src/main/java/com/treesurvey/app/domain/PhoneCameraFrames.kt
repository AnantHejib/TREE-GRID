package com.treesurvey.app.domain

import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.ImageProxy
import com.treesurvey.app.network.model.CalibrationData
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/** Uses one CameraX viewport for preview, analysis and JPEG capture. */
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
class PhoneCameraFrames(private val cameraInfo: Camera2CameraInfo) {
    data class Calibration(val data: CalibrationData, val hasIntrinsicMetadata: Boolean)

    // A capture must use its own metadata, never the most recent preview result.
    private val results = LinkedHashMap<Long, TotalCaptureResult>()
    val callback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            val timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP) ?: return
            synchronized(results) {
                results[timestamp] = result
                while (results.size > 64) results.remove(results.keys.first())
            }
        }
    }

    fun calibration(image: ImageProxy): Calibration? {
        val active = cameraInfo.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return null
        val pre = cameraInfo.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE) ?: active
        val result = synchronized(results) { results[image.imageInfo.timestamp] }
        val intrinsic = result?.get(CaptureResult.LENS_INTRINSIC_CALIBRATION)
            ?: cameraInfo.getCameraCharacteristic(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)
        // Camera2 raw calibration is not automatically a calibration of an ISP-
        // corrected JPEG. Only use its K directly when coordinate frames agree.
        val usableIntrinsic = intrinsic?.takeIf {
            pre == active && it.size >= 5 && it.all(Float::isFinite) && it[0] > 0f && it[1] > 0f && abs(it[4]) < 0.01f
        }
        val sensor = if (usableIntrinsic != null) {
            CameraFrameGeometry.Intrinsics(usableIntrinsic[0], usableIntrinsic[1], usableIntrinsic[2], usableIntrinsic[3])
        } else {
            val focal = result?.get(CaptureResult.LENS_FOCAL_LENGTH)
                ?: cameraInfo.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                ?: return null
            val physical = cameraInfo.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
            val pixels = cameraInfo.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE) ?: return null
            if (physical.width <= 0 || physical.height <= 0 || focal <= 0) return null
            CameraFrameGeometry.Intrinsics(focal * pixels.width / physical.width, focal * pixels.height / physical.height,
                active.exactCenterX(), active.exactCenterY())
        }
        val matrix = FloatArray(9)
        image.imageInfo.sensorToBufferTransformMatrix.getValues(matrix)
        // A default identity transform for a scaled stream carries no usable
        // calibration. Refuse a metric result instead of guessing W * 0.85.
        if (image.imageInfo.sensorToBufferTransformMatrix.isIdentity &&
            (image.width != active.width() || image.height != active.height())) return null
        val crop = image.cropRect
        val mapped = CameraFrameGeometry.transform(sensor, matrix, crop.left, crop.top, crop.width(), crop.height(),
            image.imageInfo.rotationDegrees) ?: return null
        val k = mapped.intrinsics
        val source = if (usableIntrinsic != null) "PHONE-METADATA" else "PHONE-OPTICS-ESTIMATE"
        return Calibration(CalibrationData(
            calibrationId = "$source-${cameraInfo.cameraId}", imageWidthPx = mapped.width, imageHeightPx = mapped.height,
            fx = k.fx, fy = k.fy, cx = k.cx, cy = k.cy,
            laserBoresightX = mapped.width / 2f, laserBoresightY = mapped.height / 2f
            // Processed CameraX images: do not apply raw lens distortion twice.
        ), usableIntrinsic != null)
    }

    companion object {
        /** Crop before rotation for BOTH streams, so normalized coordinates agree. */
        fun uprightBitmap(image: ImageProxy): Bitmap {
            val raw = image.toBitmap()
            val crop = image.cropRect
            require(crop.left >= 0 && crop.top >= 0 && crop.right <= raw.width && crop.bottom <= raw.height && !crop.isEmpty)
            val cropped = Bitmap.createBitmap(raw, crop.left, crop.top, crop.width(), crop.height())
            val rotation = image.imageInfo.rotationDegrees
            val upright = if (rotation == 0) cropped else Bitmap.createBitmap(cropped, 0, 0, cropped.width, cropped.height,
                Matrix().apply { postRotate(rotation.toFloat()) }, true)
            if (cropped !== upright && cropped !== raw) cropped.recycle()
            if (raw !== upright) raw.recycle()
            return upright
        }

        fun jpeg(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) { "JPEG encoding failed" }
            it.toByteArray()
        }
    }
}
