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
data class PodCapture(val jpeg: ByteArray, val rangeM: Float)

interface PodClient {

    /** Perform device handshake and capability negotiation. Returns handshake data. */
    suspend fun connect(ssid: String, password: String = ""): PodHandshake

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
    suspend fun triggerAndDownloadJpeg(measurementId: String): PodCapture

    /** Gracefully close WebSocket and release resources. */
    suspend fun disconnect()
}
