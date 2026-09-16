package com.treesurvey.app.network.model

/**
 * A single telemetry sample received from the TreePod over WebSocket at ~20 Hz.
 *
 * @param rangeM Laser range to target in metres; NaN if sensor invalid.
 * @param rangeQuality 0.0–1.0 confidence returned by the rangefinder.
 * @param pitchDeg Pod pitch angle in degrees (positive = nose up).
 * @param rollDeg Pod roll angle in degrees.
 * @param yawRateDegPerSec Short-term yaw rate from gyro integration (not absolute).
 * @param motionBelowThreshold True when the IMU motion is calm enough to trigger.
 * @param batteryPercent 0–100 battery state of charge.
 * @param podState Pod firmware state string (e.g. "idle", "capturing").
 * @param timestampMs System.currentTimeMillis() when the sample was received on device.
 */
data class TelemetryFrame(
    val rangeM: Float = Float.NaN,
    val rangeQuality: Float = 0f,
    val pitchDeg: Float = 0f,
    val rollDeg: Float = 0f,
    val yawRateDegPerSec: Float = 0f,
    val motionBelowThreshold: Boolean = false,
    val batteryPercent: Int = 0,
    val podState: String = "idle",
    val timestampMs: Long = 0L
) {
    val rangeValid: Boolean get() = rangeM.isFinite() && rangeM in 0.5f..30f && rangeQuality.isFinite() && rangeQuality in 0.8f..1f
    val isStale: Boolean get() = System.currentTimeMillis() - timestampMs !in 0L..1_000L

    companion object {
        val EMPTY = TelemetryFrame(timestampMs = 0L)
    }
}
