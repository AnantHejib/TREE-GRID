package com.treesurvey.app.network

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.*
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.treesurvey.app.domain.TreepodStorageManager
import com.treesurvey.app.network.model.CalibrationData
import com.treesurvey.app.network.model.PodHandshake
import com.treesurvey.app.network.model.TelemetryFrame
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

private const val CAPTURE_TIMEOUT_MS = 30_000L
private const val CAPTURE_COMMAND_RETRY_MS = 2_500L

private const val TAG = "UsbPodClient"
private const val ACTION_USB_PERMISSION = "com.treesurvey.app.USB_PERMISSION"
private val START_MARKER = "===TREEPOD_IMG_START".toByteArray(StandardCharsets.US_ASCII)

private fun indexOfSubArray(haystack: ByteArray, from: Int, to: Int, needle: ByteArray): Int {
    if (needle.isEmpty() || to - from < needle.size) return -1
    for (i in from..(to - needle.size)) {
        var match = true
        for (j in needle.indices) {
            if (haystack[i + j] != needle[j]) {
                match = false
                break
            }
        }
        if (match) return i
    }
    return -1
}

private fun indexOfJpegSoi(haystack: ByteArray, from: Int, to: Int): Int {
    val end = minOf(haystack.size, to) - 3
    if (from > end) return -1
    for (i in from..end) {
        if (haystack[i] == 0xFF.toByte() && haystack[i + 1] == 0xD8.toByte() && haystack[i + 2] == 0xFF.toByte()) {
            return i
        }
    }
    return -1
}

/**
 * Direct USB OTG Serial Client for TreePod ESP32 Hardware.
 *
 * Supports:
 * - ESP32-S2 / ESP32-S3 Native USB CDC (0x303A)
 * - Silicon Labs CP2102 / CP2102N / CP2104 / CP2108 (0x10C4)
 * - WCH CH340 / CH341 / CH343 / CH9102 (0x1A86)
 * - FTDI FT232R / FT2232 / FT4232 (0x0403)
 * - Prolific PL2303 (0x067B)
 * - Standard CDC-ACM / Arduino (0x2341, etc.)
 */
class UsbPodClient(private val context: Context) : PodClient {

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private var usbDevice: UsbDevice? = null
    private var usbConnection: UsbDeviceConnection? = null
    private val claimedInterfaces = mutableListOf<UsbInterface>()
    private var endpointIn: UsbEndpoint? = null
    private var endpointOut: UsbEndpoint? = null

    private val isStreaming = AtomicBoolean(false)
    private val captureMutex = Mutex()
    private val usbWriteLock = Any()
    @Volatile private var pendingCaptureDeferred: CompletableDeferred<ByteArray>? = null
    @Volatile private var capturePacketStarted = false
    @Volatile private var activeMeasurementId: String = "usb_capture"

    override suspend fun connect(ssid: String): PodHandshake {
        Log.i(TAG, "Initiating USB OTG connection sequence...")
        val device = findTreePodUsbDevice()
            ?: throw Exception("No USB TreePod Hardware detected. Connect phone to ESP32 using a USB-C OTG cable.")

        usbDevice = device

        // 1. Request USB Permission if not already granted
        if (!usbManager.hasPermission(device)) {
            Log.i(TAG, "Requesting USB permission for ${device.deviceName} (VID=0x${Integer.toHexString(device.vendorId)})...")
            requestUsbPermission(device)
        }

        // 2. Open device connection
        val connection = usbManager.openDevice(device)
            ?: throw Exception("Failed to open USB device. Grant permission when prompted.")
        usbConnection = connection

        // 3. Configure USB Serial interfaces, endpoints, baud rate & control lines (DTR/RTS)
        configureUsbSerial(device, connection)

        // 4. Return handshake
        return performHandshake()
    }

    private fun configureUsbSerial(device: UsbDevice, connection: UsbDeviceConnection) {
        claimedInterfaces.clear()

        var foundIn: UsbEndpoint? = null
        var foundOut: UsbEndpoint? = null

        // Claim ALL interfaces so control transfers to Interface 0 (Management) and Interface 1 (Data) succeed
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            val claimed = connection.claimInterface(iface, true)
            if (claimed) {
                claimedInterfaces.add(iface)
                Log.d(TAG, "Claimed USB Interface #$i (class=${iface.interfaceClass}, endpoints=${iface.endpointCount})")
                for (e in 0 until iface.endpointCount) {
                    val ep = iface.getEndpoint(e)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        if (ep.direction == UsbConstants.USB_DIR_IN && foundIn == null) {
                            foundIn = ep
                        } else if (ep.direction == UsbConstants.USB_DIR_OUT && foundOut == null) {
                            foundOut = ep
                        }
                    }
                }
            }
        }

        // If bulk endpoints were not found, also check for interrupt endpoints on claimed interfaces
        if (foundIn == null || foundOut == null) {
            for (iface in claimedInterfaces) {
                for (e in 0 until iface.endpointCount) {
                    val ep = iface.getEndpoint(e)
                    if (ep.direction == UsbConstants.USB_DIR_IN && foundIn == null) foundIn = ep
                    if (ep.direction == UsbConstants.USB_DIR_OUT && foundOut == null) foundOut = ep
                }
            }
        }

        endpointIn = foundIn ?: throw Exception("USB IN endpoint not found on device")
        endpointOut = foundOut ?: throw Exception("USB OUT endpoint not found on device")

        // Configure Baud Rate, Framing (115200 8N1), and assert DTR/RTS
        setupBaudRate(device, connection)

        Log.i(TAG, "USB Serial configured: ${device.deviceName} (VID=0x${Integer.toHexString(device.vendorId)}, PID=0x${Integer.toHexString(device.productId)}) | IN=0x${Integer.toHexString(endpointIn?.address ?: 0)} OUT=0x${Integer.toHexString(endpointOut?.address ?: 0)}")
    }

    private fun setupBaudRate(device: UsbDevice, connection: UsbDeviceConnection) {
        val vid = device.vendorId
        val baud = 115200
        val emptyBuf = ByteArray(0)

        when (vid) {
            // Silicon Labs CP2102 / CP2102N / CP2104 / CP2105 / CP2108
            0x10C4 -> {
                // CP210X_IFC_ENABLE (0x00) -> 0x0001 (enable UART)
                connection.controlTransfer(0x41, 0x00, 0x0001, 0, null, 0, 1000)
                // CP210X_SET_MHS (0x07) -> DTR=1, RTS=1 (value 0x0303)
                connection.controlTransfer(0x41, 0x07, 0x0303, 0, null, 0, 1000)
                // CP210X_SET_BAUDDIV (0x01) -> 3686400 / 115200 = 32 (0x0020) for classic CP2102
                connection.controlTransfer(0x41, 0x01, 0x0020, 0, null, 0, 1000)
                // CP210X_SET_LINE_CTL (0x03) -> 8 data bits, no parity, 1 stop bit (0x0800)
                connection.controlTransfer(0x41, 0x03, 0x0800, 0, null, 0, 1000)
                // CP210X_SET_BAUDRATE (0x1E) -> for CP2102N
                val baudBytes = byteArrayOf(
                    (baud and 0xFF).toByte(),
                    ((baud shr 8) and 0xFF).toByte(),
                    ((baud shr 16) and 0xFF).toByte(),
                    ((baud shr 24) and 0xFF).toByte()
                )
                connection.controlTransfer(0x41, 0x1E, 0, 0, baudBytes, 4, 1000)
            }

            // WCH CH340 / CH341 / CH343 / CH9102
            0x1A86 -> {
                try {
                    // CH340 Init Handshake
                    connection.controlTransfer(0x40, 0xA1, 0xC29C, 0xB833, null, 0, 1000)
                    connection.controlTransfer(0x40, 0x9A, 0x2518, 0x0056, null, 0, 1000)
                    connection.controlTransfer(0x40, 0xA1, 0x501F, 0xD90A, null, 0, 1000)
                    // CH340 Set Baud 115200 (factor 0xB282, divisor 0x0013)
                    connection.controlTransfer(0x40, 0x9A, 0x1312, 0xB282, null, 0, 1000)
                    connection.controlTransfer(0x40, 0x9A, 0x0F2C, 0x0013, null, 0, 1000)
                    // CH340 Set DTR & RTS
                    connection.controlTransfer(0x40, 0xA4, 0x009F, 0, null, 0, 1000)
                } catch (_: Exception) {}

                try {
                    // Modern CH343 / CH9102 standard CDC line coding
                    val lineCoding = byteArrayOf(
                        0x00, 0xC2.toByte(), 0x01, 0x00, // 115200
                        0x00, 0x00, 0x08
                    )
                    connection.controlTransfer(0x21, 0x20, 0, 0, lineCoding, 7, 500)
                    connection.controlTransfer(0x21, 0x22, 0x03, 0, null, 0, 500)
                } catch (_: Exception) {}
            }

            // FTDI FT232R / FT2232 / FT4232
            0x0403 -> {
                // SIO_RESET
                connection.controlTransfer(0x40, 0x00, 0x0000, 0, null, 0, 1000)
                // SIO_SET_BAUD_RATE: 115200 (divisor = 26 = 0x001A)
                connection.controlTransfer(0x40, 0x03, 0x001A, 0, null, 0, 1000)
                // SIO_SET_DATA: 8N1 (0x0008)
                connection.controlTransfer(0x40, 0x04, 0x0008, 0, null, 0, 1000)
                // SIO_MODEM_CTRL: DTR=1, RTS=1 (0x0303)
                connection.controlTransfer(0x40, 0x01, 0x0303, 0, null, 0, 1000)
            }

            // Prolific PL2303
            0x067B -> {
                connection.controlTransfer(0x40, 1, 0, 0, null, 0, 1000)
                val lineCoding = byteArrayOf(
                    0x00, 0xC2.toByte(), 0x01, 0x00, // 115200 baud
                    0x00, 0x00, 0x08
                )
                connection.controlTransfer(0x21, 0x20, 0, 0, lineCoding, 7, 1000)
                connection.controlTransfer(0x21, 0x22, 0x03, 0, null, 0, 1000)
            }

            // Standard USB CDC-ACM (ESP32-S2 / ESP32-S3 Native USB CDC & Arduino)
            else -> {
                // SET_LINE_CODING: 115200 baud, 1 stop bit, no parity, 8 data bits
                val lineCoding = byteArrayOf(
                    0x00, 0xC2.toByte(), 0x01, 0x00, // 115200 = 0x0001C200
                    0x00, // 1 stop bit
                    0x00, // parity: none
                    0x08  // 8 data bits
                )
                // Apply to Interface 0 (Management) and Interface 1 (Data)
                for (ifaceIdx in 0..1) {
                    try {
                        connection.controlTransfer(0x21, 0x20, 0, ifaceIdx, lineCoding, 7, 1000)
                        // CRITICAL: SET_CONTROL_LINE_STATE: DTR=1, RTS=1 (0x03)
                        // This signals ESP32-S3 that the serial terminal is connected
                        connection.controlTransfer(0x21, 0x22, 0x03, ifaceIdx, null, 0, 1000)
                    } catch (e: Exception) {
                        Log.d(TAG, "CDC transfer on iface $ifaceIdx: ${e.message}")
                    }
                }
            }
        }
    }

    private suspend fun requestUsbPermission(device: UsbDevice) = withTimeout(15000) {
        suspendCancellableCoroutine<Unit> { continuation ->
            if (usbManager.hasPermission(device)) {
                if (continuation.isActive) continuation.resume(Unit)
                return@suspendCancellableCoroutine
            }

            val permissionIntent = PendingIntent.getBroadcast(
                context,
                0,
                Intent(ACTION_USB_PERMISSION),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
            )

            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    if (intent?.action == ACTION_USB_PERMISSION) {
                        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        try { context.unregisterReceiver(this) } catch (_: Exception) {}
                        if (granted || usbManager.hasPermission(device)) {
                            if (continuation.isActive) continuation.resume(Unit)
                        } else {
                            if (continuation.isActive) continuation.resumeWithException(Exception("USB Permission denied"))
                        }
                    }
                }
            }

            val filter = IntentFilter(ACTION_USB_PERMISSION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // Must be RECEIVER_EXPORTED because system_server broadcasts this intent
                ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }

            continuation.invokeOnCancellation {
                try { context.unregisterReceiver(receiver) } catch (_: Exception) {}
            }

            usbManager.requestPermission(device, permissionIntent)
        }
    }

    private suspend fun performHandshake(): PodHandshake = withContext(Dispatchers.IO) {
        val fallback = performHandshakeLegacy()
        val conn = usbConnection ?: return@withContext fallback
        val epIn = endpointIn ?: return@withContext fallback
        val isFtdi = usbDevice?.vendorId == 0x0403
        val buffer = ByteArray(2048)
        val lines = StringBuilder()
        val command = JSONObject().put("cmd", "handshake").toString()
        var parsed: PodHandshake? = null

        delay(1_500)
        for (attempt in 0 until 3) {
            writeString("\n$command\n")
            val deadline = System.currentTimeMillis() + 1_200L
            while (System.currentTimeMillis() < deadline && parsed == null) {
                val count = conn.bulkTransfer(epIn, buffer, buffer.size, 120)
                if (count <= 0) continue
                val offset = if (isFtdi && count > 2) 2 else 0
                lines.append(String(buffer, offset, count - offset, StandardCharsets.ISO_8859_1))
                while (lines.contains("\n")) {
                    val newline = lines.indexOf("\n")
                    val line = lines.substring(0, newline).trim()
                    lines.delete(0, newline + 1)
                    val start = line.indexOf('{')
                    val end = line.lastIndexOf('}')
                    if (start < 0 || end <= start) continue
                    try {
                        val json = JSONObject(line.substring(start, end + 1))
                        if (json.has("serial") && json.has("firmware")) {
                            parsed = parseUsbHandshake(json, fallback)
                            break
                        }
                    } catch (_: Exception) {
                    }
                }
            }
            if (parsed != null) break
        }
        parsed ?: fallback.also {
            Log.w(TAG, "USB handshake response was not received; nominal camera calibration is active")
        }
    }

    private fun parseUsbHandshake(json: JSONObject, fallback: PodHandshake): PodHandshake {
        val cal = json.optJSONObject("calibration") ?: JSONObject()
        val battery = json.optInt("battery_pct", fallback.batteryPercent)
        return fallback.copy(
            deviceSerial = json.optString("serial", fallback.deviceSerial),
            firmwareVersion = json.optString("firmware", fallback.firmwareVersion),
            cameraAvailable = json.optBoolean("camera_ok", fallback.cameraAvailable),
            rangefinderAvailable = json.optBoolean("range_ok", fallback.rangefinderAvailable),
            imuAvailable = json.optBoolean("imu_ok", fallback.imuAvailable),
            batteryPercent = battery,
            batteryCritical = battery < 10,
            calibration = CalibrationData(
                calibrationId = cal.optString("id", fallback.calibration.calibrationId),
                imageWidthPx = cal.optInt("img_w", fallback.calibration.imageWidthPx),
                imageHeightPx = cal.optInt("img_h", fallback.calibration.imageHeightPx),
                fx = cal.optDouble("fx", fallback.calibration.fx.toDouble()).toFloat(),
                fy = cal.optDouble("fy", fallback.calibration.fy.toDouble()).toFloat(),
                cx = cal.optDouble("cx", fallback.calibration.cx.toDouble()).toFloat(),
                cy = cal.optDouble("cy", fallback.calibration.cy.toDouble()).toFloat(),
                k1 = cal.optDouble("k1", fallback.calibration.k1.toDouble()).toFloat(),
                k2 = cal.optDouble("k2", fallback.calibration.k2.toDouble()).toFloat(),
                p1 = cal.optDouble("p1", fallback.calibration.p1.toDouble()).toFloat(),
                p2 = cal.optDouble("p2", fallback.calibration.p2.toDouble()).toFloat(),
                laserBoresightX = cal.optDouble("laser_x", fallback.calibration.laserBoresightX.toDouble()).toFloat(),
                laserBoresightY = cal.optDouble("laser_y", fallback.calibration.laserBoresightY.toDouble()).toFloat(),
                imuToLaserOffsetDeg = cal.optDouble(
                    "imu_laser_offset_deg", fallback.calibration.imuToLaserOffsetDeg.toDouble()
                ).toFloat()
            )
        )
    }

    private suspend fun performHandshakeLegacy(): PodHandshake = withContext(Dispatchers.IO) {
        // Send wake-up / handshake command over USB
        writeString("\n{\"cmd\":\"handshake\"}\n")
        delay(150)

        PodHandshake(
            deviceSerial = "Treepod_V3_USB",
            firmwareVersion = "3.1.0",
            ssid = "USB-OTG",
            cameraAvailable = true,
            rangefinderAvailable = true,
            imuAvailable = true,
            calibration = CalibrationData(
                calibrationId = "TREEPOD_V3_NOMINAL_640",
                imageWidthPx = 640,
                imageHeightPx = 480,
                fx = 600.0f,
                fy = 600.0f,
                cx = 320.0f,
                cy = 240.0f,
                laserBoresightX = 320.0f,
                laserBoresightY = 240.0f
            ),
            batteryPercent = 100,
            batteryCritical = false
        )
    }

    override suspend fun streamTelemetry(store: TelemetryStore) = withContext(Dispatchers.IO) {
        val conn = usbConnection ?: throw Exception("USB connection not active")
        val epIn = endpointIn ?: throw Exception("USB IN endpoint not ready")
        val isFtdi = usbDevice?.vendorId == 0x0403

        isStreaming.set(true)
        val buffer = ByteArray(4096)
        val lineBuffer = StringBuilder()

        var receivingImage = false
        var expectedImageLength = 0
        var imageBytesStream = ByteArrayOutputStream()

        Log.i(TAG, "Starting real-time USB telemetry reader on endpoint 0x${Integer.toHexString(epIn.address)}...")

        // Send telemetry start / wake commands across firmware styles
        writeString("\n")
        writeString("{\"cmd\":\"telemetry\"}\n")
        writeString("{\"cmd\":\"stream\"}\n")
        writeString("{\"cmd\":\"start\"}\n")

        var lastPollTime = 0L
        var lastPacketTime = 0L

        try {
            while (isStreaming.get()) {
                val now = System.currentTimeMillis()
                // If the firmware requires polling or has gone quiet for >150ms, poll at 5 Hz
                // CRITICAL: NEVER poll for telemetry while a capture is pending or while receiving an image!
                if (pendingCaptureDeferred == null && !receivingImage) {
                    if (now - lastPollTime >= 200L && now - lastPacketTime >= 150L) {
                        writeString("{\"cmd\":\"telemetry\"}\n")
                        lastPollTime = now
                    }
                }

                val bytesRead = conn.bulkTransfer(epIn, buffer, buffer.size, 100)
                if (bytesRead > 0) {
                    val startOffset = if (isFtdi && bytesRead > 2) 2 else 0
                    val validLength = bytesRead - startOffset

                    if (validLength > 0) {
                        if (receivingImage) {
                            imageBytesStream.write(buffer, startOffset, validLength)
                            val currentSize = imageBytesStream.size()
                            val checkLen = minOf(currentSize, 512)
                            val currentBytes = imageBytesStream.toByteArray()
                            val tailStr = String(
                                currentBytes,
                                currentSize - checkLen,
                                checkLen,
                                StandardCharsets.ISO_8859_1
                            )
                            val hasEndMarker = tailStr.contains("===TREEPOD_IMG_END===")
                            val hasExpectedLength = expectedImageLength > 0 && currentSize >= expectedImageLength
                            val hasEoi = hasJpegEoi(currentBytes)

                            if (hasEndMarker || (hasEoi && (expectedImageLength == 0 || hasExpectedLength)) ||
                                (expectedImageLength > 0 && currentSize >= expectedImageLength + 64)) {
                                Log.i(TAG, "USB Image reception complete ($currentSize bytes, expected=$expectedImageLength)")
                                receivingImage = false
                                val rawJpegBytes = extractRawJpeg(currentBytes)
                                if (rawJpegBytes.isNotEmpty()) {
                                    TreepodStorageManager.saveCapturedImage(context, rawJpegBytes, activeMeasurementId, "raw")
                                    pendingCaptureDeferred?.complete(rawJpegBytes)
                                } else {
                                    pendingCaptureDeferred?.completeExceptionally(Exception("Failed to decode valid JPEG from USB packet"))
                                }
                                pendingCaptureDeferred = null
                                imageBytesStream.reset()

                                // If any trailing characters arrived after the end marker, preserve them in lineBuffer
                                if (hasEndMarker) {
                                    val endMarkerIdx = tailStr.indexOf("===TREEPOD_IMG_END===")
                                    val remainderIdx = endMarkerIdx + "===TREEPOD_IMG_END===".length
                                    if (remainderIdx < tailStr.length) {
                                        lineBuffer.append(tailStr.substring(remainderIdx))
                                    }
                                }
                            }
                        } else {
                            // Fast-path fallback: If capture was triggered, detect direct JPEG SOI in raw stream
                            if (pendingCaptureDeferred != null) {
                                val soiIdx = indexOfJpegSoi(buffer, startOffset, startOffset + validLength)
                                if (soiIdx >= 0) {
                                    Log.i(TAG, "Direct JPEG SOI marker detected at byte offset $soiIdx")
                                    capturePacketStarted = true
                                    receivingImage = true
                                    expectedImageLength = 0
                                    imageBytesStream.reset()
                                    val jpegChunkLen = (startOffset + validLength) - soiIdx
                                    imageBytesStream.write(buffer, soiIdx, jpegChunkLen)
                                    lineBuffer.clear()

                                    val currentSize = imageBytesStream.size()
                                    val currentBytes = imageBytesStream.toByteArray()
                                    if (hasJpegEoi(currentBytes)) {
                                        Log.i(TAG, "USB Image reception complete via direct SOI ($currentSize bytes)")
                                        receivingImage = false
                                        val rawJpegBytes = extractRawJpeg(currentBytes)
                                        if (rawJpegBytes.isNotEmpty()) {
                                            TreepodStorageManager.saveCapturedImage(context, rawJpegBytes, activeMeasurementId, "raw")
                                            pendingCaptureDeferred?.complete(rawJpegBytes)
                                        } else {
                                            pendingCaptureDeferred?.completeExceptionally(Exception("Failed to decode valid JPEG from USB packet"))
                                        }
                                        pendingCaptureDeferred = null
                                        imageBytesStream.reset()
                                    }
                                    continue
                                }
                            }

                            // Decode incoming serial chunk as ISO_8859_1 so binary JPEG bytes cannot be corrupted by UTF-8 replacements
                            val chunk = String(buffer, startOffset, validLength, StandardCharsets.ISO_8859_1)
                            lineBuffer.append(chunk)

                            // Check if lineBuffer contains the start of a camera photo packet
                            val startMarkerIdx = lineBuffer.indexOf("===TREEPOD_IMG_START")
                            if (startMarkerIdx >= 0) {
                                val headerNewlineIdx = lineBuffer.indexOf("\n", startMarkerIdx)
                                if (headerNewlineIdx >= 0) {
                                    // Full header line received!
                                    val headerLine = lineBuffer.substring(startMarkerIdx, headerNewlineIdx).trim()
                                    Log.i(TAG, "Detected TREEPOD_IMG_START over USB: $headerLine")
                                    capturePacketStarted = true
                                    expectedImageLength = parseImageLength(headerLine)
                                    receivingImage = true
                                    imageBytesStream.reset()

                                    // Any data in lineBuffer after headerNewlineIdx is the binary JPEG payload
                                    val postHeaderStr = lineBuffer.substring(headerNewlineIdx + 1)
                                    lineBuffer.clear()

                                    if (postHeaderStr.isNotEmpty()) {
                                        val postBytes = postHeaderStr.toByteArray(StandardCharsets.ISO_8859_1)
                                        imageBytesStream.write(postBytes)

                                        val currentSize = imageBytesStream.size()
                                        val currentBytes = imageBytesStream.toByteArray()
                                        val checkLen = minOf(currentSize, 512)
                                        val tailStr = String(currentBytes, currentSize - checkLen, checkLen, StandardCharsets.ISO_8859_1)
                                        if (tailStr.contains("===TREEPOD_IMG_END===") || (expectedImageLength > 0 && currentSize >= expectedImageLength)) {
                                            Log.i(TAG, "USB Image reception complete in initial chunk ($currentSize bytes)")
                                            receivingImage = false
                                            val rawJpegBytes = extractRawJpeg(currentBytes)
                                            if (rawJpegBytes.isNotEmpty()) {
                                                TreepodStorageManager.saveCapturedImage(context, rawJpegBytes, activeMeasurementId, "raw")
                                                pendingCaptureDeferred?.complete(rawJpegBytes)
                                            } else {
                                                pendingCaptureDeferred?.completeExceptionally(Exception("Failed to decode valid JPEG from USB packet"))
                                            }
                                            pendingCaptureDeferred = null
                                            imageBytesStream.reset()
                                        }
                                    }
                                }
                                // If headerNewlineIdx < 0, wait for remainder of header in the next packet
                            } else {
                                // Process normal telemetry lines
                                while (lineBuffer.contains("\n")) {
                                    val newlineIdx = lineBuffer.indexOf("\n")
                                    val line = lineBuffer.substring(0, newlineIdx).trim()
                                    lineBuffer.delete(0, newlineIdx + 1)

                                    if (line.isEmpty()) continue

                                    // 1. Check for error JSON response (e.g. camera failed)
                                    val jsonStart = line.indexOf('{')
                                    val jsonEnd = line.lastIndexOf('}')
                                    if (jsonStart in 0 until jsonEnd) {
                                        val jsonString = line.substring(jsonStart, jsonEnd + 1)
                                        try {
                                            val json = JSONObject(jsonString)
                                            if (json.has("error")) {
                                                val errMsg = json.optString("error", "unknown error")
                                                Log.e(TAG, "ESP32 reported capture/sensor error: $errMsg")
                                                if (pendingCaptureDeferred != null && pendingCaptureDeferred?.isActive == true) {
                                                    pendingCaptureDeferred?.completeExceptionally(Exception("ESP32 camera error: $errMsg"))
                                                    pendingCaptureDeferred = null
                                                }
                                            }
                                        } catch (_: Exception) {}

                                        val handled = parseAndEmitTelemetry(jsonString, store)
                                        if (handled) lastPacketTime = System.currentTimeMillis()
                                    } else {
                                        // 2. Fallback: Parse raw text lines
                                        val handled = parseRawTextTelemetry(line, store)
                                        if (handled) lastPacketTime = System.currentTimeMillis()
                                    }
                                }
                            }
                        }
                    }
                }
                yield()
            }
        } catch (e: Exception) {
            if (isStreaming.get()) {
                Log.e(TAG, "USB stream error: ${e.message}")
            }
        } finally {
            isStreaming.set(false)
        }
    }

    private fun parseAndEmitTelemetry(jsonString: String, store: TelemetryStore): Boolean {
        return try {
            val json = JSONObject(jsonString)
            val hasRangeKey = json.has("range_m") || json.has("dist_m") || json.has("range") ||
                    json.has("distance") || json.has("dist") || json.has("lidar") || json.has("tof") || json.has("d")
            val hasAngleKey = json.has("pitch_deg") || json.has("pitch") || json.has("p") ||
                    json.has("roll_deg") || json.has("roll") || json.has("r") ||
                    json.has("yaw_deg") || json.has("yaw") || json.has("y")

            if (!hasRangeKey && !hasAngleKey) {
                return false
            }

            val rawRange = when {
                json.has("range_m") -> json.optDouble("range_m", Double.NaN).toFloat()
                json.has("dist_m") -> json.optDouble("dist_m", Double.NaN).toFloat()
                json.has("range") -> json.optDouble("range", Double.NaN).toFloat()
                json.has("distance") -> json.optDouble("distance", Double.NaN).toFloat()
                json.has("dist") -> json.optDouble("dist", Double.NaN).toFloat()
                json.has("lidar") -> json.optDouble("lidar", Double.NaN).toFloat()
                json.has("tof") -> json.optDouble("tof", Double.NaN).toFloat()
                json.has("d") -> json.optDouble("d", Double.NaN).toFloat()
                else -> Float.NaN
            }

            val rawQuality = json.optDouble("range_quality", json.optDouble("quality", 100.0)).toFloat()
            val quality = if (rawQuality > 1.0f) (rawQuality / 100f).coerceIn(0f, 1f) else rawQuality

            val pitch = (if (json.has("pitch_deg")) json.optDouble("pitch_deg")
            else if (json.has("pitch")) json.optDouble("pitch")
            else if (json.has("p")) json.optDouble("p")
            else 0.0).toFloat()

            val roll = (if (json.has("roll_deg")) json.optDouble("roll_deg")
            else if (json.has("roll")) json.optDouble("roll")
            else if (json.has("r")) json.optDouble("r")
            else 0.0).toFloat()

            val yaw = (if (json.has("yaw_deg")) json.optDouble("yaw_deg")
            else if (json.has("yaw")) json.optDouble("yaw")
            else if (json.has("y")) json.optDouble("y")
            else 0.0).toFloat()

            val yawRate = json.optDouble("yaw_rate_deg_s", json.optDouble("yaw_rate", 0.0)).toFloat()
            val batt = json.optInt("battery_pct", json.optInt("bat", json.optInt("battery", 100)))
            val state = json.optString("pod_state", json.optString("state", "ready"))

            val p1Saved = json.optBoolean("p1_saved", false)
            val p2Saved = json.optBoolean("p2_saved", false)
            val p1Dist = json.optDouble("p1_dist", Double.NaN).toFloat()
            val p2Dist = json.optDouble("p2_dist", Double.NaN).toFloat()
            val p1Pitch = json.optDouble("p1_pitch", 0.0).toFloat()
            val p2Pitch = json.optDouble("p2_pitch", 0.0).toFloat()
            val p1Yaw = json.optDouble("p1_yaw", 0.0).toFloat()
            val p2Yaw = json.optDouble("p2_yaw", 0.0).toFloat()
            val calcDist = json.optDouble("calc_dist", Double.NaN).toFloat()
            val calcDh = json.optDouble("calc_dh", Double.NaN).toFloat()
            val calcDz = json.optDouble("calc_dz", Double.NaN).toFloat()
            val calcDyaw = json.optDouble("calc_dyaw", 0.0).toFloat()
            val wizActive = json.optBoolean("wiz_active", false)
            val wizStep = json.optInt("wiz_step", 0)

            val distM = when {
                rawRange.isNaN() || rawRange <= 0.02f -> Float.NaN
                rawRange > 1000f -> rawRange / 1000f // mm -> m
                rawRange > 45f -> rawRange / 100f    // cm -> m
                else -> rawRange                      // m
            }

            val frame = TelemetryFrame(
                rangeM = distM,
                rangeQuality = if (!distM.isNaN()) quality else 0f,
                pitchDeg = pitch,
                rollDeg = roll,
                yawDeg = yaw,
                yawRateDegPerSec = yawRate,
                motionBelowThreshold = kotlin.math.abs(yawRate) < 5.0f,
                batteryPercent = batt,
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
            store.update(frame)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun parseRawTextTelemetry(line: String, store: TelemetryStore): Boolean {
        return try {
            // Accept human-readable lines and partial JSON from legacy firmware whose
            // 512-byte telemetry buffer could truncate the closing brace.
            val distMatch = Regex("""[\']?(?:range_m|dist_m|Dist|range|distance|lidar|tof|d)[\']?\s*[:=]\s*([+-]?\d+\.?\d*)m?""", RegexOption.IGNORE_CASE).find(line)
            val pitchMatch = Regex("""[\']?(?:pitch_deg|Pitch|P)[\']?\s*[:=]\s*([+-]?\d+\.?\d*)°?""", RegexOption.IGNORE_CASE).find(line)
            val rollMatch = Regex("""[\']?(?:roll_deg|Roll|R)[\']?\s*[:=]\s*([+-]?\d+\.?\d*)°?""", RegexOption.IGNORE_CASE).find(line)
            val yawMatch = Regex("""[\']?(?:yaw_deg|Yaw|Y)[\']?\s*[:=]\s*([+-]?\d+\.?\d*)°?""", RegexOption.IGNORE_CASE).find(line)

            if (distMatch != null || pitchMatch != null || rollMatch != null || yawMatch != null) {
                val rawDist = distMatch?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: Float.NaN
                val distM = when {
                    rawDist.isNaN() || rawDist <= 0.02f -> Float.NaN
                    rawDist > 1000f -> rawDist / 1000f
                    rawDist > 45f -> rawDist / 100f
                    else -> rawDist
                }
                val pitch = pitchMatch?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 0f
                val roll = rollMatch?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 0f
                val yaw = yawMatch?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 0f

                val frame = TelemetryFrame(
                    rangeM = distM,
                    rangeQuality = if (!distM.isNaN()) 0.95f else 0.0f,
                    pitchDeg = pitch,
                    rollDeg = roll,
                    yawDeg = yaw,
                    motionBelowThreshold = true,
                    batteryPercent = 100,
                    podState = "ready",
                    timestampMs = System.currentTimeMillis()
                )
                store.update(frame)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun parseImageLength(headerLine: String): Int {
        return try {
            val lenPart = headerLine.substringAfter("len=").substringBefore(":")
            lenPart.toInt()
        } catch (e: Exception) {
            0
        }
    }

    private fun hasJpegEoi(data: ByteArray): Boolean {
        if (data.size < 2) return false
        val checkFrom = maxOf(0, data.size - 64)
        for (i in (data.size - 2) downTo checkFrom) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD9.toByte()) {
                return true
            }
        }
        return false
    }

    private fun extractRawJpeg(data: ByteArray): ByteArray {
        var startIdx = -1
        for (i in 0 until data.size - 1) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD8.toByte()) {
                startIdx = i
                break
            }
        }
        if (startIdx < 0) return ByteArray(0)

        var endIdx = -1
        for (i in data.size - 2 downTo startIdx) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD9.toByte()) {
                endIdx = i + 2
                break
            }
        }
        if (endIdx <= startIdx) {
            val endMarkerBytes = "===TREEPOD_IMG_END===".toByteArray(StandardCharsets.US_ASCII)
            val endMarkerIdx = indexOfSubArray(data, startIdx, data.size, endMarkerBytes)
            endIdx = if (endMarkerIdx > startIdx) endMarkerIdx else data.size
        }

        val jpegBytes = ByteArray(endIdx - startIdx)
        System.arraycopy(data, startIdx, jpegBytes, 0, jpegBytes.size)
        return jpegBytes
    }

    override suspend fun triggerAndDownloadJpeg(measurementId: String): ByteArray = captureMutex.withLock {
        if (!isStreaming.get()) {
            throw Exception("USB camera reader is not running. Reconnect the TreePod and try again.")
        }

        activeMeasurementId = measurementId
        val deferred = CompletableDeferred<ByteArray>()
        capturePacketStarted = false
        pendingCaptureDeferred = deferred

        Log.i(TAG, "Triggering USB camera capture (measId=$measurementId)...")
        // Flush serial buffer on ESP32 by sending clean newline first
        writeString("\n")
        delay(30)
        // One request must produce exactly one framed JPEG. Sending a second plain-text
        // fallback here made the ESP capture and serialize two images for one DBH press.
        val cmdJson = "{\"cmd\":\"capture\",\"measurement_id\":\"$measurementId\"}\n"
        val expectedCommandBytes = cmdJson.toByteArray(StandardCharsets.UTF_8).size
        val writtenJson = writeString(cmdJson)
        Log.d(TAG, "Sent USB capture command ($writtenJson bytes)")

        if (writtenJson != expectedCommandBytes) {
            pendingCaptureDeferred = null
            throw Exception(
                "Incomplete USB camera command ($writtenJson/$expectedCommandBytes bytes). " +
                    "Reconnect the USB-C OTG cable and try again."
            )
        }

        try {
            withTimeout(CAPTURE_TIMEOUT_MS) {
                val quickResult = withTimeoutOrNull(CAPTURE_COMMAND_RETRY_MS) { deferred.await() }
                if (quickResult != null) {
                    quickResult
                } else {
                    // Some USB-UART bridges can drop the first OUT transfer while their
                    // control lines settle. Retry only if no JPEG header/SOI has arrived;
                    // this prevents duplicate photos once image transfer is underway.
                    if (!capturePacketStarted && deferred.isActive) {
                        Log.w(TAG, "No camera packet started; retrying USB capture command once")
                        val retryWritten = writeString(cmdJson)
                        if (retryWritten != expectedCommandBytes) {
                            throw Exception(
                                "Incomplete USB camera command retry " +
                                    "($retryWritten/$expectedCommandBytes bytes)"
                            )
                        }
                    }
                    deferred.await()
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw Exception(
                "Camera capture timed out after ${CAPTURE_TIMEOUT_MS / 1000} seconds. " +
                    "Reconnect the USB cable and verify the camera ribbon is fully seated.",
                e
            )
        } finally {
            if (pendingCaptureDeferred === deferred) pendingCaptureDeferred = null
            capturePacketStarted = false
        }
    }

    override suspend fun savePoint(point: Int): Boolean = withContext(Dispatchers.IO) {
        writeString("{\"cmd\":\"save_point\",\"point\":$point}\n")
        true
    }

    override suspend fun resetPoints(): Boolean = withContext(Dispatchers.IO) {
        writeString("{\"cmd\":\"reset_points\"}\n")
        true
    }

    override suspend fun zeroYaw(): Boolean = withContext(Dispatchers.IO) {
        writeString("{\"cmd\":\"zero_yaw\"}\n")
        true
    }

    override suspend fun zeroLevel(): Boolean = withContext(Dispatchers.IO) {
        writeString("{\"cmd\":\"zero_level\"}\n")
        true
    }

    override suspend fun startCalibWizard(): Boolean = withContext(Dispatchers.IO) {
        writeString("{\"cmd\":\"calib\"}\n")
        true
    }

    override suspend fun abortCalibWizard(): Boolean = withContext(Dispatchers.IO) {
        writeString("{\"cmd\":\"calib_abort\"}\n")
        true
    }

    private fun writeString(str: String): Int {
        val conn = usbConnection ?: return -1
        val epOut = endpointOut ?: return -1
        val bytes = str.toByteArray(StandardCharsets.UTF_8)
        val packetSize = epOut.maxPacketSize.coerceAtLeast(16)
        val written = synchronized(usbWriteLock) {
            var offset = 0
            while (offset < bytes.size) {
                val requested = minOf(packetSize, bytes.size - offset)
                val packetWritten = conn.bulkTransfer(
                    epOut,
                    bytes,
                    offset,
                    requested,
                    1000
                )
                if (packetWritten <= 0) {
                    Log.w(
                        TAG,
                        "USB OUT stopped at $offset/${bytes.size} bytes " +
                            "(packet result=$packetWritten, maxPacketSize=$packetSize)"
                    )
                    return@synchronized if (offset > 0) offset else packetWritten
                }
                offset += packetWritten
            }
            offset
        }
        if (written != bytes.size) {
            Log.w(TAG, "Incomplete USB command write ($written/${bytes.size} bytes) for: ${str.trim()}")
        }
        return written
    }

    override suspend fun disconnect() {
        isStreaming.set(false)
        try {
            for (iface in claimedInterfaces) {
                usbConnection?.releaseInterface(iface)
            }
            claimedInterfaces.clear()
            usbConnection?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Error closing USB: ${e.message}")
        }
        usbConnection = null
        usbDevice = null
    }

    private fun findTreePodUsbDevice(): UsbDevice? {
        val devices = usbManager.deviceList.values
        // 1. Look for known ESP32 / USB-UART Vendor IDs
        for (device in devices) {
            if (isTreePodDevice(device)) return device
        }
        // 2. Fallback to any connected device with bulk endpoints
        for (device in devices) {
            if (device.interfaceCount > 0) return device
        }
        return null
    }

    companion object {
        fun isTreePodDevice(device: UsbDevice): Boolean {
            val vid = device.vendorId
            return vid == 0x303A || // Espressif ESP32-S2 / ESP32-S3 Native USB CDC
                   vid == 0x10C4 || // Silicon Labs CP210x
                   vid == 0x1A86 || // WCH CH340 / CH341 / CH343 / CH9102
                   vid == 0x0403 || // FTDI FT232R / FT2232
                   vid == 0x2341 || // Arduino
                   vid == 0x067B || // Prolific PL2303
                   vid == 0x2E8A || // Raspberry Pi RP2040
                   vid == 0x0483    // STMicroelectronics Virtual COM
        }

        fun isUsbConnected(context: Context): Boolean {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return false
            return usbManager.deviceList.values.isNotEmpty()
        }
    }
}
