package com.treesurvey.app.network.model

/**
 * Camera intrinsics and extrinsics returned by the TreePod at handshake.
 *
 * All pixel-space values are in the coordinate frame of the raw 5 MP calibrated JPEG.
 *
 * @param calibrationId Unique ID for this calibration file; stored with every measurement.
 * @param imageWidthPx Full-resolution JPEG width (e.g. 2592).
 * @param imageHeightPx Full-resolution JPEG height (e.g. 1944).
 * @param fx Calibrated focal length in pixels (horizontal).
 * @param fy Calibrated focal length in pixels (vertical).
 * @param cx Principal point X in pixels.
 * @param cy Principal point Y in pixels.
 * @param k1 Radial distortion coefficient k1.
 * @param k2 Radial distortion coefficient k2.
 * @param p1 Tangential distortion coefficient p1.
 * @param p2 Tangential distortion coefficient p2.
 * @param laserBoresightX Laser boresight pixel column on the undistorted image.
 * @param laserBoresightY Laser boresight pixel row on the undistorted image.
 * @param imuToLaserOffsetDeg Pitch offset from IMU zero to laser axis in degrees.
 */
data class CalibrationData(
    val calibrationId: String,
    val imageWidthPx: Int,
    val imageHeightPx: Int,
    val fx: Float,
    val fy: Float,
    val cx: Float,
    val cy: Float,
    val k1: Float = 0f,
    val k2: Float = 0f,
    val p1: Float = 0f,
    val p2: Float = 0f,
    val laserBoresightX: Float,
    val laserBoresightY: Float,
    val imuToLaserOffsetDeg: Float = 0f
) {
    val isUsable: Boolean get() = calibrationId.isNotBlank() &&
        calibrationId !in setOf("UNCONFIGURED", "UNKNOWN") && imageWidthPx > 0 && imageHeightPx > 0 &&
        listOf(fx, fy, cx, cy, k1, k2, p1, p2, laserBoresightX, laserBoresightY, imuToLaserOffsetDeg).all { it.isFinite() } &&
        fx > 0f && fy > 0f && cx >= 0f && cx < imageWidthPx && cy >= 0f && cy < imageHeightPx &&
        laserBoresightX >= 0f && laserBoresightX < imageWidthPx && laserBoresightY >= 0f && laserBoresightY < imageHeightPx

    companion object {
        /** Placeholder calibration used in demo/mock mode. */
        val DEMO = CalibrationData(
            calibrationId = "DEMO-CAL-001",
            imageWidthPx = 2592,
            imageHeightPx = 1944,
            fx = 2800f,
            fy = 2800f,
            cx = 1296f,
            cy = 972f,
            k1 = -0.12f,
            k2 = 0.08f,
            p1 = 0f,
            p2 = 0f,
            laserBoresightX = 1296f,
            laserBoresightY = 972f,
            imuToLaserOffsetDeg = 0.5f
        )
    }
}
