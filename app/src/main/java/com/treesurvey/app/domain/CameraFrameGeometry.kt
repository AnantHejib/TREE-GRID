package com.treesurvey.app.domain

import kotlin.math.abs
import kotlin.math.sqrt

/** Pixel intrinsics and crop/rotation must describe the very same image. */
object CameraFrameGeometry {
    data class Intrinsics(val fx: Float, val fy: Float, val cx: Float, val cy: Float)
    data class Frame(val width: Int, val height: Int, val intrinsics: Intrinsics)

    fun transform(
        sensor: Intrinsics, sensorToBuffer: FloatArray,
        cropLeft: Int, cropTop: Int, cropWidth: Int, cropHeight: Int,
        rotationDegrees: Int
    ): Frame? {
        if (cropWidth <= 0 || cropHeight <= 0 || rotationDegrees !in listOf(0, 90, 180, 270) ||
            sensorToBuffer.size != 9 || sensorToBuffer.any { !it.isFinite() } ||
            listOf(sensor.fx, sensor.fy, sensor.cx, sensor.cy).any { !it.isFinite() } ||
            sensor.fx <= 0f || sensor.fy <= 0f) return null
        val m = sensorToBuffer
        if (abs(m[6]) > 1e-6f || abs(m[7]) > 1e-6f || abs(m[8] - 1f) > 1e-6f) return null
        // Only orthogonal scale/rotation is supported; reject shear rather
        // than silently turning a skewed camera into a pinhole camera.
        val xx = m[0] * sensor.fx; val xy = m[1] * sensor.fy
        val yx = m[3] * sensor.fx; val yy = m[4] * sensor.fy
        val fx = sqrt(xx * xx + xy * xy); val fy = sqrt(yx * yx + yy * yy)
        if (fx <= 0f || fy <= 0f || abs(xx * yx + xy * yy) > fx * fy * 0.001f) return null
        val cx = m[0] * sensor.cx + m[1] * sensor.cy + m[2] - cropLeft
        val cy = m[3] * sensor.cx + m[4] * sensor.cy + m[5] - cropTop
        val upright = when (rotationDegrees) {
            90 -> Frame(cropHeight, cropWidth, Intrinsics(fy, fx, cropHeight - cy, cx))
            180 -> Frame(cropWidth, cropHeight, Intrinsics(fx, fy, cropWidth - cx, cropHeight - cy))
            270 -> Frame(cropHeight, cropWidth, Intrinsics(fy, fx, cy, cropWidth - cx))
            else -> Frame(cropWidth, cropHeight, Intrinsics(fx, fy, cx, cy))
        }
        return upright.takeIf { it.intrinsics.cx in 0f..it.width.toFloat() &&
            it.intrinsics.cy in 0f..it.height.toFloat() }
    }
}
