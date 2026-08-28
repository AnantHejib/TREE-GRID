package com.treesurvey.app.network.model

/**
 * Device information returned during the initial handshake with the TreePod.
 *
 * @param deviceSerial Unique serial number of the pod.
 * @param firmwareVersion Firmware version string (e.g. "1.2.3").
 * @param ssid Wi-Fi SSID the pod is broadcasting.
 * @param cameraAvailable Whether the external camera subsystem is functional.
 * @param rangefinderAvailable Whether the rangefinder is functional.
 * @param imuAvailable Whether the IMU is functional and stable.
 * @param calibration Camera/sensor calibration data.
 * @param batteryPercent Current battery level 0–100.
 * @param batteryCritical True if battery is critically low (block measurement).
 */
data class PodHandshake(
    val deviceSerial: String,
    val firmwareVersion: String,
    val ssid: String,
    val cameraAvailable: Boolean,
    val rangefinderAvailable: Boolean,
    val imuAvailable: Boolean,
    val calibration: CalibrationData,
    val batteryPercent: Int,
    val batteryCritical: Boolean
) {
    companion object {
        /** Mock handshake for demo mode. */
        fun demo(ssid: String = "TREEPOD-DEMO") = PodHandshake(
            deviceSerial = "DEMO-POD-0001",
            firmwareVersion = "1.0.0-demo",
            ssid = ssid,
            cameraAvailable = true,
            rangefinderAvailable = true,
            imuAvailable = true,
            calibration = CalibrationData.DEMO,
            batteryPercent = 85,
            batteryCritical = false
        )
    }
}
