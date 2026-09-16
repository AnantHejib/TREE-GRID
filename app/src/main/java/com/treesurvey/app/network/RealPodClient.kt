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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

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

    override suspend fun connect(ssid: String, password: String): PodHandshake {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        connectivityManager = cm

        // Request the specific TreePod Wi-Fi network
        podNetwork = requestPodNetwork(cm, ssid, password)

        // Build OkHttp bound to that Network
        okHttpClient = OkHttpClient.Builder()
            .socketFactory(podNetwork!!.socketFactory)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .pingInterval(5, TimeUnit.SECONDS)
            .build()

        // HTTP GET handshake
        val json = httpGet("/handshake")
        return parseHandshake(json, ssid)
    }

    private suspend fun requestPodNetwork(cm: ConnectivityManager, ssid: String, password: String): Network =
        suspendCancellableCoroutine { cont ->
            val completed = AtomicBoolean(false)
            val builder = WifiNetworkSpecifier.Builder().setSsid(ssid)
            if (password.isNotEmpty()) builder.setWpa2Passphrase(password)
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(builder.build()).build()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (completed.compareAndSet(false, true) && cont.isActive) cont.resume(network)
                }
                override fun onUnavailable() {
                    if (completed.compareAndSet(false, true) && cont.isActive)
                        cont.resumeWithException(Exception("TreePod Wi-Fi unavailable. Check its name and password."))
                }
                override fun onLost(network: Network) { if (podNetwork == network) webSocket?.cancel() }
            }
            networkCallback = callback
            cont.invokeOnCancellation {
                completed.set(true)
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
            try { cm.requestNetwork(request, callback, 15_000) }
            catch (e: Exception) {
                if (completed.compareAndSet(false, true) && cont.isActive) cont.resumeWithException(e)
            }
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
                        // Capture acknowledgements are not sensor samples.
                        if (!j.has("range_m") || j.has("event")) return
                        val sampleAge = j.optLong("sample_age_ms", 0L)
                        val yaw = j.optDouble("yaw_rate_deg_s", Double.NaN).toFloat()
                        val pitch = j.optDouble("pitch_deg", Double.NaN).toFloat()
                        val roll = j.optDouble("roll_deg", Double.NaN).toFloat()
                        val fresh = sampleAge in 0L..250L && j.optBoolean("range_valid", true)
                        store.update(
                            TelemetryFrame(
                                rangeM = if (fresh) j.optDouble("range_m", Double.NaN).toFloat() else Float.NaN,
                                rangeQuality = if (fresh) j.optDouble("range_quality", 0.0).toFloat() else 0f,
                                pitchDeg = pitch,
                                rollDeg = roll,
                                yawRateDegPerSec = yaw,
                                motionBelowThreshold = fresh && pitch.isFinite() && roll.isFinite() && yaw.isFinite() && abs(yaw) < MOTION_THRESHOLD_DEG_S && j.optBoolean("motion_stable", true),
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
                    if (cont.isActive) cont.resumeWithException(Exception("TreePod telemetry closed. Reconnect the pod."))
                }
            }
            webSocket = client.newWebSocket(request, listener)
            cont.invokeOnCancellation { webSocket?.close(1000, "cancelled") }
        }
    }

    override suspend fun triggerAndDownloadJpeg(measurementId: String): PodCapture = withContext(Dispatchers.IO) {
        require(measurementId.matches(Regex("[A-Za-z0-9-]{1,64}"))) { "Invalid measurement ID" }
        check(webSocket?.send(JSONObject().put("cmd", "capture").put("measurement_id", measurementId).toString()) == true) {
            "TreePod telemetry is disconnected"
        }
        withTimeout(12_000) {
            var image: PodCapture? = null
            while (image == null) {
                httpResponse("/capture/$measurementId/jpeg").use { response ->
                    when (response.code) {
                        202 -> delay(150)
                        404 -> delay(150) // Request may precede the WebSocket command.
                        200 -> {
                            check(response.header("Content-Type")?.startsWith("image/jpeg") == true) { "Pod returned non-JPEG data" }
                            check(response.header("X-Measurement-Id") == measurementId) { "Pod returned an unmatched capture" }
                            val body = response.body ?: error("Empty camera response")
                            check(body.contentLength() in 4L..4_194_304L) { "Invalid camera payload size" }
                            val bytes = body.bytes()
                            check(bytes.size in 4..4_194_304 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte()
                                && bytes[bytes.lastIndex - 1] == 0xff.toByte() && bytes.last() == 0xd9.toByte()) { "Incomplete JPEG" }
                            val range = response.header("X-Range-M")?.toFloatOrNull()
                            check(range != null && range.isFinite() && range in 0.5f..30f) { "Capture has no synchronized range" }
                            image = PodCapture(bytes, range)
                        }
                        409 -> error("TreePod is busy with another capture. Retry.")
                        422 -> error("TreePod needs a fresh, stable range and camera calibration.")
                        503 -> error("TreePod camera or sensor driver is unavailable.")
                        else -> error("TreePod capture failed (HTTP ${response.code})")
                    }
                }
            }
            image
        }
    }

    override suspend fun disconnect() {
        webSocket?.close(1000, "session ended")
        webSocket = null
        okHttpClient?.dispatcher?.executorService?.shutdown()
        okHttpClient = null
        networkCallback?.let { callback -> runCatching { connectivityManager?.unregisterNetworkCallback(callback) } }
        networkCallback = null
        podNetwork = null
    }

    // --- Helpers ---

    private suspend fun httpResponse(path: String): Response = suspendCancellableCoroutine { cont ->
        val client = okHttpClient ?: error("Not connected")
        val call = client.newCall(Request.Builder().url("http://$POD_IP:$HTTP_PORT$path").build())
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: java.io.IOException) { if (cont.isActive) cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                cont.resume(response, onCancellation = { _, value, _ -> value.close() })
            }
        })
    }

    private suspend fun httpGet(path: String): String = withContext(Dispatchers.IO) {
        httpResponse(path).use {
            check(it.isSuccessful) { "TreePod handshake failed (HTTP ${it.code})" }
            it.body?.string() ?: error("Empty TreePod handshake")
        }
    }

    private fun parseHandshake(json: String, ssid: String): PodHandshake {
        val j = JSONObject(json)
        check(j.optInt("protocol_version", 0) >= 2) { "Update TreePod firmware to protocol 2 before connecting." }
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
                imageWidthPx = cal.optInt("img_w", 0),
                imageHeightPx = cal.optInt("img_h", 0),
                fx = cal.optDouble("fx", 0.0).toFloat(),
                fy = cal.optDouble("fy", 0.0).toFloat(),
                cx = cal.optDouble("cx", 0.0).toFloat(),
                cy = cal.optDouble("cy", 0.0).toFloat(),
                k1 = cal.optDouble("k1", 0.0).toFloat(),
                k2 = cal.optDouble("k2", 0.0).toFloat(),
                p1 = cal.optDouble("p1", 0.0).toFloat(),
                p2 = cal.optDouble("p2", 0.0).toFloat(),
                laserBoresightX = cal.optDouble("laser_x", 0.0).toFloat(),
                laserBoresightY = cal.optDouble("laser_y", 0.0).toFloat(),
                imuToLaserOffsetDeg = cal.optDouble("imu_laser_offset_deg", 0.0).toFloat()
            )
        )
    }
}
