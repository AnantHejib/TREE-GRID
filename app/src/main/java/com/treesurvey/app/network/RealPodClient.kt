package com.treesurvey.app.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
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
private const val DEFAULT_PASSWORD = "treepod2026"

/**
 * Production [PodClient] supporting:
 * 1. Immediate direct binding if phone is already connected to TreePod Wi-Fi
 * 2. Automatic [WifiNetworkSpecifier] with WPA2 passphrase & local-only network capability
 * 3. Process-level network binding [bindProcessToNetwork] to prevent cellular leakage on no-internet Wi-Fi
 * 4. Resilient WebSocket streaming with zero read-timeout and keepalive pings
 */
class RealPodClient(private val context: Context) : PodClient {

    private var podNetwork: Network? = null
    private var okHttpClient: OkHttpClient? = null
    private var webSocket: WebSocket? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override suspend fun connect(ssid: String): PodHandshake {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        connectivityManager = cm

        Log.i(TAG, "Starting connection sequence for TreePod SSID: '$ssid'...")

        // Step 1: Check if phone is already connected to TreePod Wi-Fi in Android Settings
        val activeNet = findActivePodNetwork(cm)
        if (activeNet != null) {
            Log.i(TAG, "Found active Wi-Fi network. Testing direct handshake...")
            try {
                cm.bindProcessToNetwork(activeNet)
                val testClient = buildOkHttpClient(activeNet)
                val json = httpGetWithClient(testClient, "/handshake")
                if (json.contains("serial")) {
                    Log.i(TAG, "Direct Wi-Fi handshake successful!")
                    podNetwork = activeNet
                    okHttpClient = testClient
                    acquireLowLatencyWifiLock()
                    return parseHandshake(json, ssid)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Direct Wi-Fi handshake failed (${e.message}), proceeding to network request...")
            }
        }

        // Step 2: Request the specific TreePod network via WifiNetworkSpecifier
        val network = try {
            requestPodNetwork(cm, ssid, DEFAULT_PASSWORD)
        } catch (e1: Exception) {
            Log.w(TAG, "WPA2 specifier failed (${e1.message}), trying open specifier...")
            try {
                requestPodNetwork(cm, ssid, null)
            } catch (e2: Exception) {
                // Fallback: check if user connected in settings while prompt was up
                findActivePodNetwork(cm) ?: throw Exception(
                    "Could not connect to '$ssid'. Please connect to Wi-Fi '$ssid' (Password: $DEFAULT_PASSWORD) in Android Settings and tap Connect again."
                )
            }
        }

        podNetwork = network
        cm.bindProcessToNetwork(network)
        okHttpClient = buildOkHttpClient(network)

        // Step 3: Perform Handshake
        val json = httpGet("/handshake")
        acquireLowLatencyWifiLock()
        return parseHandshake(json, ssid)
    }

    private fun findActivePodNetwork(cm: ConnectivityManager): Network? {
        val all = cm.allNetworks
        for (net in all) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return net
            }
        }
        val active = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(active) ?: return null
        return if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) active else null
    }

    private fun buildOkHttpClient(network: Network): OkHttpClient {
        val rawFactory = network.socketFactory
        val noDelayFactory = object : javax.net.SocketFactory() {
            override fun createSocket(): java.net.Socket = rawFactory.createSocket().apply { tcpNoDelay = true }
            override fun createSocket(host: String?, port: Int): java.net.Socket = rawFactory.createSocket(host, port).apply { tcpNoDelay = true }
            override fun createSocket(host: String?, port: Int, localHost: java.net.InetAddress?, localPort: Int): java.net.Socket = rawFactory.createSocket(host, port, localHost, localPort).apply { tcpNoDelay = true }
            override fun createSocket(host: java.net.InetAddress?, port: Int): java.net.Socket = rawFactory.createSocket(host, port).apply { tcpNoDelay = true }
            override fun createSocket(address: java.net.InetAddress?, port: Int, localAddress: java.net.InetAddress?, localPort: Int): java.net.Socket = rawFactory.createSocket(address, port, localAddress, localPort).apply { tcpNoDelay = true }
        }
        return OkHttpClient.Builder()
            .socketFactory(noDelayFactory)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS) // Indefinite read timeout for WebSockets
            .pingInterval(0, TimeUnit.MILLISECONDS) // Continuous 28Hz telemetry acts as keepalive; ping=0 prevents ping/pong stall
            .retryOnConnectionFailure(true)
            .build()
    }

    private suspend fun requestPodNetwork(cm: ConnectivityManager, ssid: String, pass: String?): Network =
        suspendCancellableCoroutine { cont ->
            val specifierBuilder = WifiNetworkSpecifier.Builder().setSsid(ssid)
            if (!pass.isNullOrEmpty()) {
                specifierBuilder.setWpa2Passphrase(pass)
            }
            val specifier = specifierBuilder.build()

            // Crucial: remove NET_CAPABILITY_INTERNET so Android accepts local-only IoT devices without WAN
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifier)
                .build()

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    networkCallback = this
                    if (cont.isActive) cont.resume(network)
                }

                override fun onUnavailable() {
                    if (cont.isActive) {
                        cont.resumeWithException(
                            Exception("Pod network '$ssid' unavailable. Make sure Treepod is powered on.")
                        )
                    }
                }

                override fun onLost(network: Network) {
                    Log.w(TAG, "TreePod Wi-Fi network lost")
                }
            }

            networkCallback = callback
            cm.requestNetwork(request, callback, 12_000)

            cont.invokeOnCancellation {
                try { cm.unregisterNetworkCallback(callback) } catch (_: Exception) {}
            }
        }

    override suspend fun streamTelemetry(store: TelemetryStore) {
        val client = okHttpClient ?: error("Not connected")
        val request = Request.Builder()
            .url("ws://$POD_IP:$WS_PORT/")
            .build()

        suspendCancellableCoroutine<Unit> { cont ->
            var frameCount = 0
            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    Log.i(TAG, "Zero-Latency Telemetry WebSocket OPENED to ws://$POD_IP:$WS_PORT/")
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val j = JSONObject(text)
                        val rawRange = j.optDouble("range_m", Double.NaN).toFloat()
                        val distM = if (rawRange.isNaN()) j.optDouble("dist_m", Double.NaN).toFloat() else rawRange
                        val rawQuality = j.optDouble("range_quality", 100.0).toFloat()
                        val quality = if (rawQuality > 1.0f) (rawQuality / 100f).coerceIn(0f, 1f) else rawQuality
                        val pitch = j.optDouble("pitch_deg", j.optDouble("pitch", 0.0)).toFloat()
                        val roll = j.optDouble("roll_deg", j.optDouble("roll", 0.0)).toFloat()
                        val yaw = j.optDouble("yaw_deg", j.optDouble("yaw", 0.0)).toFloat()
                        val yawRate = j.optDouble("yaw_rate_deg_s", 0.0).toFloat()
                        val bat = j.optInt("battery_pct", 100)
                        val state = j.optString("pod_state", "ready")
                        val p1Saved = j.optBoolean("p1_saved", false)
                        val p2Saved = j.optBoolean("p2_saved", false)
                        val p1Dist = j.optDouble("p1_dist", Double.NaN).toFloat()
                        val p2Dist = j.optDouble("p2_dist", Double.NaN).toFloat()
                        val p1Pitch = j.optDouble("p1_pitch", 0.0).toFloat()
                        val p2Pitch = j.optDouble("p2_pitch", 0.0).toFloat()
                        val p1Yaw = j.optDouble("p1_yaw", 0.0).toFloat()
                        val p2Yaw = j.optDouble("p2_yaw", 0.0).toFloat()
                        val calcDist = j.optDouble("calc_dist", Double.NaN).toFloat()
                        val calcDh = j.optDouble("calc_dh", Double.NaN).toFloat()
                        val calcDz = j.optDouble("calc_dz", Double.NaN).toFloat()
                        val calcDyaw = j.optDouble("calc_dyaw", 0.0).toFloat()
                        val wizActive = j.optBoolean("wiz_active", false)
                        val wizStep = j.optInt("wiz_step", 0)

                        store.update(
                            TelemetryFrame(
                                rangeM = distM,
                                rangeQuality = quality,
                                pitchDeg = pitch,
                                rollDeg = roll,
                                yawDeg = yaw,
                                yawRateDegPerSec = yawRate,
                                motionBelowThreshold = Math.abs(yawRate) < MOTION_THRESHOLD_DEG_S,
                                batteryPercent = bat,
                                podState = state,
                                timestampMs = System.currentTimeMillis(),
                                p1Saved = p1Saved,
                                p2Saved = p2Saved,
                                p1DistM = p1Dist,
                                p2DistM = p2Dist,
                                p1PitchDeg = p1Pitch,
                                p2PitchDeg = p2Pitch,
                                p1YawDeg = p1Yaw,
                                p2YawDeg = p2Yaw,
                                calcDistM = calcDist,
                                calcHorizM = calcDh,
                                calcDeltaZM = calcDz,
                                calcDeltaYawDeg = calcDyaw,
                                wizActive = wizActive,
                                wizStep = wizStep
                            )
                        )
                        frameCount++
                        if (frameCount % 100 == 1) {
                            Log.d(TAG, "[0-Latency Telemetry #$frameCount] Range: ${distM}m | Pitch: ${pitch}° | Roll: ${roll}° | Yaw: ${yaw}° | Bat: $bat%")
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Bad telemetry frame: $text", e)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.e(TAG, "Telemetry WebSocket failure: ${t.message}")
                    if (cont.isActive) cont.resumeWithException(t)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    Log.d(TAG, "Telemetry WebSocket closed ($code: $reason)")
                    if (cont.isActive) cont.resume(Unit)
                }
            }
            webSocket = client.newWebSocket(request, listener)
            cont.invokeOnCancellation { webSocket?.close(1000, "cancelled") }
        }
    }

    override suspend fun triggerAndDownloadJpeg(measurementId: String): ByteArray {
        Log.i(TAG, "Triggering TreePod camera capture (measId=$measurementId)...")
        // 1. Send trigger command via WebSocket
        webSocket?.send("""{"cmd":"capture","measurement_id":"$measurementId"}""")

        // 2. Also send HTTP trigger (/snap) so capture executes even if WebSocket is disconnected/busy
        try {
            httpGet("/snap?measurement_id=$measurementId")
        } catch (e: Exception) {
            Log.w(TAG, "HTTP /snap trigger call: ${e.message}")
        }

        // Wait for camera exposure and buffer latch
        delay(350)

        // 3. Download the JPEG image from the dedicated measurement route
        var bytes = try {
            httpGetBytes("/capture/$measurementId/jpeg")
        } catch (e: Exception) {
            ByteArray(0)
        }

        // 4. Fallback to /capture.jpg if /capture/$measurementId/jpeg was empty
        if (bytes.size < 200) {
            bytes = try {
                httpGetBytes("/capture.jpg")
            } catch (e: Exception) {
                ByteArray(0)
            }
        }

        // 5. Secondary retry if buffer was still being written
        if (bytes.size < 200) {
            delay(250)
            bytes = try {
                httpGetBytes("/capture.jpg")
            } catch (e: Exception) {
                ByteArray(0)
            }
        }

        if (bytes.size < 200) {
            val diagMsg = "TreePod ESP32-CAM capture failed: received ${bytes.size} bytes (expected >= 200 bytes for JPEG). Check camera connection."
            Log.e(TAG, diagMsg)
            throw Exception(diagMsg)
        }
        Log.i(TAG, "TreePod camera photo received successfully (${bytes.size} bytes)")
        return bytes
    }

    override suspend fun savePoint(point: Int): Boolean {
        return try {
            val sent = webSocket?.send("""{"cmd":"save_point","point":$point}""") ?: false
            if (!sent) {
                httpGet("/point$point")
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to send save_point command: ${e.message}")
            false
        }
    }

    override suspend fun resetPoints(): Boolean {
        return try {
            val sent = webSocket?.send("""{"cmd":"reset_points"}""") ?: false
            if (!sent) {
                httpGet("/point/reset")
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to send reset_points command: ${e.message}")
            false
        }
    }

    override suspend fun zeroYaw(): Boolean {
        return try {
            val sent = webSocket?.send("""{"cmd":"zero_yaw"}""") ?: false
            if (!sent) {
                httpGet("/zero_yaw")
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to send zero_yaw command: ${e.message}")
            false
        }
    }

    override suspend fun zeroLevel(): Boolean {
        return try {
            val sent = webSocket?.send("""{"cmd":"zero_level"}""") ?: false
            if (!sent) {
                httpGet("/zero_level")
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to send zero_level command: ${e.message}")
            false
        }
    }

    override suspend fun startCalibWizard(): Boolean {
        return try {
            val sent = webSocket?.send("""{"cmd":"calib_wizard"}""") ?: false
            if (!sent) {
                httpGet("/calibrate/wizard")
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to send calib_wizard command: ${e.message}")
            false
        }
    }

    override suspend fun abortCalibWizard(): Boolean {
        return try {
            val sent = webSocket?.send("""{"cmd":"abort_wizard"}""") ?: false
            if (!sent) {
                httpGet("/calibrate/abort")
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to send abort_wizard command: ${e.message}")
            false
        }
    }

    override suspend fun disconnect() {
        releaseWifiLock()
        webSocket?.close(1000, "session ended")
        webSocket = null
        okHttpClient?.dispatcher?.executorService?.shutdown()
        okHttpClient = null
        networkCallback?.let {
            try { connectivityManager?.unregisterNetworkCallback(it) } catch (_: Exception) {}
        }
        networkCallback = null
        try { connectivityManager?.bindProcessToNetwork(null) } catch (_: Exception) {}
        podNetwork = null
    }

    @Suppress("DEPRECATION")
    private fun acquireLowLatencyWifiLock() {
        try {
            if (wifiLock?.isHeld == true) return
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "TreePod:LowLatencyWifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
            Log.i(TAG, "Acquired low-latency WifiLock (mode=$mode) - 10s power-save lag prevented")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to acquire WifiLock: ${e.message}")
        }
    }

    private fun releaseWifiLock() {
        try {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
                Log.i(TAG, "Released low-latency WifiLock")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to release WifiLock: ${e.message}")
        } finally {
            wifiLock = null
        }
    }

    // --- Helpers ---

    private suspend fun httpGet(path: String): String = withContext(Dispatchers.IO) {
        val client = okHttpClient ?: error("Not connected")
        try {
            val req8081 = Request.Builder().url("http://$POD_IP:$HTTP_PORT$path").build()
            val res = client.newCall(req8081).execute().use { it.body?.string() ?: "" }
            if (res.isNotBlank()) return@withContext res
        } catch (e: Exception) {
            Log.w(TAG, "HTTP GET on port $HTTP_PORT failed for $path: ${e.message}")
        }

        // Fallback to port 80
        try {
            val req80 = Request.Builder().url("http://$POD_IP:80$path").build()
            client.newCall(req80).execute().use { it.body?.string() ?: "" }
        } catch (e: Exception) {
            Log.w(TAG, "HTTP GET on port 80 fallback failed for $path: ${e.message}")
            ""
        }
    }

    private suspend fun httpGetWithClient(client: OkHttpClient, path: String): String = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("http://$POD_IP:$HTTP_PORT$path").build()
            val res = client.newCall(req).execute().use { it.body?.string() ?: "" }
            if (res.isNotBlank()) return@withContext res
        } catch (_: Exception) {}

        try {
            val req80 = Request.Builder().url("http://$POD_IP:80$path").build()
            client.newCall(req80).execute().use { it.body?.string() ?: "" }
        } catch (_: Exception) {
            ""
        }
    }

    private suspend fun httpGetBytes(path: String): ByteArray = withContext(Dispatchers.IO) {
        val client = okHttpClient ?: error("Not connected")
        // 1. Try primary port (8081)
        val bytes8081 = try {
            val req = Request.Builder().url("http://$POD_IP:$HTTP_PORT$path").build()
            client.newCall(req).execute().use { response ->
                if (response.isSuccessful) response.body?.bytes() ?: ByteArray(0) else ByteArray(0)
            }
        } catch (e: Exception) {
            Log.w(TAG, "HTTP GET on port $HTTP_PORT failed for $path: ${e.message}")
            ByteArray(0)
        }

        if (bytes8081.size >= 200) {
            return@withContext bytes8081
        }

        // 2. Fallback to standard web port (80)
        val bytes80 = try {
            val req = Request.Builder().url("http://$POD_IP:80$path").build()
            client.newCall(req).execute().use { response ->
                if (response.isSuccessful) response.body?.bytes() ?: ByteArray(0) else ByteArray(0)
            }
        } catch (e: Exception) {
            Log.w(TAG, "HTTP GET on port 80 fallback failed for $path: ${e.message}")
            ByteArray(0)
        }

        if (bytes80.size >= 200) {
            return@withContext bytes80
        }

        if (bytes8081.isNotEmpty()) bytes8081 else bytes80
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
                imageWidthPx = cal.optInt("img_w", 640),
                imageHeightPx = cal.optInt("img_h", 480),
                fx = cal.optDouble("fx", 600.0).toFloat(),
                fy = cal.optDouble("fy", 600.0).toFloat(),
                cx = cal.optDouble("cx", 320.0).toFloat(),
                cy = cal.optDouble("cy", 240.0).toFloat(),
                k1 = cal.optDouble("k1", 0.0).toFloat(),
                k2 = cal.optDouble("k2", 0.0).toFloat(),
                p1 = cal.optDouble("p1", 0.0).toFloat(),
                p2 = cal.optDouble("p2", 0.0).toFloat(),
                laserBoresightX = cal.optDouble("laser_x", 320.0).toFloat(),
                laserBoresightY = cal.optDouble("laser_y", 240.0).toFloat(),
                imuToLaserOffsetDeg = cal.optDouble("imu_laser_offset_deg", 0.0).toFloat()
            )
        )
    }
}
