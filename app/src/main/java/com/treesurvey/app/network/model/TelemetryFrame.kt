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
    val yawDeg: Float = 0f,
    val yawRateDegPerSec: Float = 0f,
    val motionBelowThreshold: Boolean = false,
    val batteryPercent: Int = 0,
    val podState: String = "idle",
    val timestampMs: Long = 0L,
    val p1Saved: Boolean = false,
    val p2Saved: Boolean = false,
    val p1DistM: Float = Float.NaN,
    val p2DistM: Float = Float.NaN,
    val p1PitchDeg: Float = 0f,
    val p2PitchDeg: Float = 0f,
    val p1YawDeg: Float = 0f,
    val p2YawDeg: Float = 0f,
    val calcDistM: Float = Float.NaN,
    val calcHorizM: Float = Float.NaN,
    val calcDeltaZM: Float = Float.NaN,
    val calcDeltaYawDeg: Float = 0f,
    val wizActive: Boolean = false,
    val wizStep: Int = 0
) {
    val rangeValid: Boolean get() = !rangeM.isNaN() && rangeM > 0.05f
    val isStale: Boolean get() = System.currentTimeMillis() - timestampMs > 2_000L

    companion object {
        val EMPTY = TelemetryFrame(timestampMs = 0L)
    }
}
