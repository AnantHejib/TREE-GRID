package com.treesurvey.app.network

import com.treesurvey.app.network.model.CalibrationData
import com.treesurvey.app.network.model.PodHandshake
import com.treesurvey.app.network.model.TelemetryFrame

/**
 * Abstraction over the TreePod communication layer.
 *
 * Concrete implementations:
 *  - [RealPodClient] — uses OkHttp WebSocket + HTTP over the pod Wi-Fi network.
 *  - [MockPodClient] — generates realistic simulated telemetry; no hardware needed.
 */
interface PodClient {

    /** Perform device handshake and capability negotiation. Returns handshake data. */
    suspend fun connect(ssid: String): PodHandshake

    /**
     * Start streaming telemetry. Each frame is delivered to [TelemetryStore].
     * This call blocks/suspends until [disconnect] is called or an error occurs.
     */
    suspend fun streamTelemetry(store: TelemetryStore)

    /**
     * Trigger a synchronized capture.
     * @param measurementId Shared ID to associate pod metadata with the downloaded image.
     * @return The raw JPEG bytes from the calibrated external camera.
     */
    suspend fun triggerAndDownloadJpeg(measurementId: String): ByteArray

    /**
     * Send command to save Point 1 or Point 2 on the device hardware and OLED.
     */
    suspend fun savePoint(point: Int): Boolean = false

    /**
     * Send command to reset 2-point state on the device.
     */
    suspend fun resetPoints(): Boolean = false

    /**
     * Send command to zero / tare the Yaw heading to 0.0 degrees on hardware.
     */
    suspend fun zeroYaw(): Boolean = false

    /**
     * Send command to zero / tare the Laser Horizon (pitch & roll) to 0.0 degrees on hardware.
     */
    suspend fun zeroLevel(): Boolean = false

    /**
     * Send command to start the interactive 6-axis motion calibration wizard.
     */
    suspend fun startCalibWizard(): Boolean = false

    /**
     * Send command to abort the calibration wizard.
     */
    suspend fun abortCalibWizard(): Boolean = false

    /** Gracefully close WebSocket and release resources. */
    suspend fun disconnect()
}
