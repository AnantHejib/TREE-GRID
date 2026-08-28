package com.treesurvey.app.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.util.Log
import com.treesurvey.app.network.model.CalibrationData
import com.treesurvey.app.network.model.PodHandshake
import com.treesurvey.app.network.model.TelemetryFrame
import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

private const val TAG = "RealPodClient"
private const val POD_IP = "192.168.4.1"
private const val WS_PORT = 8080
private const val HTTP_PORT = 8081
private const val MOTION_THRESHOLD_DEG_S = 2.5f

/**
 * Production [PodClient] using Android [WifiNetworkSpecifier] to bind to the TreePod
 * local-only Wi-Fi network, OkHttp WebSocket for telemetry at ~20 Hz, and HTTP GET
 * for calibrated JPEG download.
 */
class RealPodClient(private val context: Context) : PodClient {

    private var podNetwork: Network? = null
    private var okHttpClient: OkHttpClient? = null
    private var webSocket: WebSocket? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override suspend fun connect(ssid: String): PodHandshake {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        connectivityManager = cm

        // Request the specific TreePod Wi-Fi network
        podNetwork = requestPodNetwork(cm, ssid)

        // Build OkHttp bound to that Network
        okHttpClient = OkHttpClient.Builder()
            .socketFactory(podNetwork!!.socketFactory)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        // HTTP GET handshake
        val json = httpGet("/handshake")
        return parseHandshake(json, ssid)
    }

    private suspend fun requestPodNetwork(cm: ConnectivityManager, ssid: String): Network =
        suspendCoroutine { cont ->
            val specifier = WifiNetworkSpecifier.Builder()
                .setSsid(ssid)
                .build()

            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .setNetworkSpecifier(specifier)
                .build()

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    networkCallback = this
                    cont.resume(network)
                }
                override fun onUnavailable() {
                    cont.resumeWithException(Exception("Pod network unavailable for SSID: $ssid"))
                }
            }
            networkCallback = callback
            cm.requestNetwork(request, callback, 15_000)
        }

    override suspend fun streamTelemetry(store: TelemetryStore) {
        val client = okHttpClient ?: error("Not connected")
        val request = Request.Builder()
            .url("ws://$POD_IP:$WS_PORT/telemetry")
            .build()

        suspendCancellableCoroutine<Unit> { cont ->
            val listener = object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val j = JSONObject(text)
                        store.update(
                            TelemetryFrame(
                                rangeM = j.optDouble("range_m", Double.NaN).toFloat(),
                                rangeQuality = j.optDouble("range_quality", 0.0).toFloat(),
                                pitchDeg = j.optDouble("pitch_deg", 0.0).toFloat(),
                                rollDeg = j.optDouble("roll_deg", 0.0).toFloat(),
                                yawRateDegPerSec = j.optDouble("yaw_rate_deg_s", 0.0).toFloat(),
                                motionBelowThreshold = j.optDouble("yaw_rate_deg_s", 999.0) < MOTION_THRESHOLD_DEG_S,
                                batteryPercent = j.optInt("battery_pct", 0),
                                podState = j.optString("pod_state", "idle"),
                                timestampMs = System.currentTimeMillis()
                            )
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "Bad telemetry frame: $text", e)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (cont.isActive) cont.resumeWithException(t)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (cont.isActive) cont.resume(Unit)
                }
            }
            webSocket = client.newWebSocket(request, listener)
            cont.invokeOnCancellation { webSocket?.close(1000, "cancelled") }
        }
    }

    override suspend fun triggerAndDownloadJpeg(measurementId: String): ByteArray {
        // 1. Send trigger command via WebSocket
        webSocket?.send("""{"cmd":"capture","measurement_id":"$measurementId"}""")

        // 2. Poll for the image to be ready, then download via HTTP
        delay(500) // wait for pod to process
        return httpGetBytes("/capture/$measurementId/jpeg")
    }

    override suspend fun disconnect() {
        webSocket?.close(1000, "session ended")
        webSocket = null
        okHttpClient?.dispatcher?.executorService?.shutdown()
        okHttpClient = null
        networkCallback?.let { connectivityManager?.unregisterNetworkCallback(it) }
        networkCallback = null
        podNetwork = null
    }

    // --- Helpers ---

    private suspend fun httpGet(path: String): String = withContext(Dispatchers.IO) {
        val client = okHttpClient ?: error("Not connected")
        val req = Request.Builder().url("http://$POD_IP:$HTTP_PORT$path").build()
        client.newCall(req).execute().use { it.body?.string() ?: "" }
    }

    private suspend fun httpGetBytes(path: String): ByteArray = withContext(Dispatchers.IO) {
        val client = okHttpClient ?: error("Not connected")
        val req = Request.Builder().url("http://$POD_IP:$HTTP_PORT$path").build()
        client.newCall(req).execute().use { it.body?.bytes() ?: ByteArray(0) }
    }

    private fun parseHandshake(json: String, ssid: String): PodHandshake {
        val j = JSONObject(json)
        val cal = j.optJSONObject("calibration") ?: JSONObject()
        return PodHandshake(
            deviceSerial = j.optString("serial", "UNKNOWN"),
            firmwareVersion = j.optString("firmware", "0.0.0"),
            ssid = ssid,
            cameraAvailable = j.optBoolean("camera_ok", false),
            rangefinderAvailable = j.optBoolean("range_ok", false),
            imuAvailable = j.optBoolean("imu_ok", false),
            batteryPercent = j.optInt("battery_pct", 0),
            batteryCritical = j.optInt("battery_pct", 100) < 10,
            calibration = CalibrationData(
                calibrationId = cal.optString("id", "UNKNOWN"),
                imageWidthPx = cal.optInt("img_w", 2592),
                imageHeightPx = cal.optInt("img_h", 1944),
                fx = cal.optDouble("fx", 2800.0).toFloat(),
                fy = cal.optDouble("fy", 2800.0).toFloat(),
                cx = cal.optDouble("cx", 1296.0).toFloat(),
                cy = cal.optDouble("cy", 972.0).toFloat(),
                k1 = cal.optDouble("k1", 0.0).toFloat(),
                k2 = cal.optDouble("k2", 0.0).toFloat(),
                p1 = cal.optDouble("p1", 0.0).toFloat(),
                p2 = cal.optDouble("p2", 0.0).toFloat(),
                laserBoresightX = cal.optDouble("laser_x", 1296.0).toFloat(),
                laserBoresightY = cal.optDouble("laser_y", 972.0).toFloat(),
                imuToLaserOffsetDeg = cal.optDouble("imu_laser_offset_deg", 0.0).toFloat()
            )
        )
    }
}
