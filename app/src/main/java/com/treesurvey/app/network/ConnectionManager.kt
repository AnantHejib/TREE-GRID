package com.treesurvey.app.network

import android.content.Context
import android.util.Log
import com.treesurvey.app.domain.CalibrationRepository
import com.treesurvey.app.domain.model.AppState
import com.treesurvey.app.network.model.PodHandshake
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "ConnectionManager"

/**
 * Manages the lifecycle of a single TreePod Wi-Fi session.
 *
 * Owns a [PodClient] (real or mock), drives the [AppState] machine,
 * and surfaces the [PodHandshake] once connected.
 */
class ConnectionManager(private val context: Context) {

    private val _appState = MutableStateFlow(AppState.DISCONNECTED)
    val appState: StateFlow<AppState> = _appState.asStateFlow()

    private val _handshake = MutableStateFlow<PodHandshake?>(null)
    val handshake: StateFlow<PodHandshake?> = _handshake.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private var podClient: PodClient? = null
    private var telemetryJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    val telemetryStore: TelemetryStore = TelemetryStore.instance

    init {
        startUsbAutoWatcher()
    }

    private fun startUsbAutoWatcher() {
        scope.launch {
            while (true) {
                try {
                    val attached = isUsbDeviceAttached()
                    if (attached && _appState.value == AppState.DISCONNECTED) {
                        Log.i(TAG, "TreePod USB hardware detected! Auto-connecting...")
                        connectUsb()
                    } else if (!attached && podClient is UsbPodClient && _appState.value != AppState.DISCONNECTED) {
                        Log.i(TAG, "TreePod USB device detached. Disconnecting...")
                        disconnect()
                    }
                } catch (e: Exception) {
                    Log.d(TAG, "USB auto-watcher loop: ${e.message}")
                }
                delay(1200)
            }
        }
    }

    /**
     * Connect directly to TreePod hardware via USB-C OTG Cable.
     * No Wi-Fi, IP, or network switching required.
     */
    suspend fun connectUsb() {
        if (_appState.value == AppState.CONNECTING) return
        try {
            telemetryJob?.cancel()
            try { podClient?.disconnect() } catch (_: Exception) {}

            _appState.value = AppState.CONNECTING
            _errorMessage.value = null
            telemetryStore.clear()

            Log.i(TAG, "Connecting to TreePod via USB OTG Cable...")
            val client = UsbPodClient(context)
            podClient = client

            val handshake = client.connect("TREEPOD-USB")
            CalibrationRepository.instance.update(handshake.calibration)
            _handshake.value = handshake
            _appState.value = AppState.READY

            telemetryJob = scope.launch {
                try {
                    client.streamTelemetry(telemetryStore)
                } catch (e: CancellationException) {
                    Log.d(TAG, "USB Telemetry stream cancelled")
                } catch (e: Exception) {
                    Log.e(TAG, "USB Telemetry stream error", e)
                    _appState.value = AppState.ERROR
                    _errorMessage.value = "USB disconnected: ${e.message}"
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "USB connection failed", e)
            _appState.value = AppState.ERROR
            _errorMessage.value = e.message ?: "USB connection failed"
        }
    }

    fun isUsbDeviceAttached(): Boolean = UsbPodClient.isUsbConnected(context)

    /**
     * Connect to the pod over the given SSID.
     * @param ssid The pod's Wi-Fi SSID. Null uses demo/mock mode.
     */
    suspend fun connect(ssid: String?) {
        if (_appState.value != AppState.DISCONNECTED && _appState.value != AppState.ERROR) return
        try {
            _appState.value = AppState.CONNECTING
            _errorMessage.value = null
            telemetryStore.clear()

            val client: PodClient = if (ssid == null) {
                Log.i(TAG, "Using mock/demo mode")
                MockPodClient()
            } else {
                Log.i(TAG, "Connecting to real pod SSID: $ssid")
                RealPodClient(context)
            }
            podClient = client

            val handshake = client.connect(ssid ?: "TREEPOD-DEMO")
            CalibrationRepository.instance.update(handshake.calibration)
            _handshake.value = handshake

            _appState.value = AppState.CHECKING

            // Start streaming telemetry in background
            telemetryJob = scope.launch {
                try {
                    client.streamTelemetry(telemetryStore)
                } catch (e: CancellationException) {
                    Log.d(TAG, "Telemetry stream cancelled")
                } catch (e: Exception) {
                    Log.e(TAG, "Telemetry stream error", e)
                    _appState.value = AppState.ERROR
                    _errorMessage.value = "Telemetry lost: ${e.message}"
                }
            }

            // Transition to READY after a brief preflight delay (preflight done in DeviceCheckViewModel)
            // The DeviceCheckViewModel will call setReady() after all checks pass.

        } catch (e: Exception) {
            Log.e(TAG, "Connection failed", e)
            _appState.value = AppState.ERROR
            _errorMessage.value = e.message ?: "Connection failed"
        }
    }

    /** Called by DeviceCheckViewModel once all preflight checks pass. */
    fun setReady() {
        if (_appState.value == AppState.CHECKING) {
            _appState.value = AppState.READY
        }
    }

    /** Called when measurement trigger is committed. */
    fun setCapturing() {
        _appState.value = AppState.CAPTURING
    }

    /** Called when image download / computation begins. */
    fun setProcessing() {
        _appState.value = AppState.PROCESSING
    }

    /** Called when Accept/Retake returns to the mode selection screen. */
    fun setReady_afterMeasurement() {
        _appState.value = AppState.READY
    }

    suspend fun triggerAndDownloadJpeg(measurementId: String): ByteArray {
        return podClient?.triggerAndDownloadJpeg(measurementId) ?: ByteArray(0)
    }

    suspend fun savePoint(point: Int): Boolean {
        return podClient?.savePoint(point) ?: false
    }

    suspend fun resetPoints(): Boolean {
        return podClient?.resetPoints() ?: false
    }

    suspend fun zeroYaw(): Boolean {
        return podClient?.zeroYaw() ?: false
    }

    suspend fun zeroLevel(): Boolean {
        return podClient?.zeroLevel() ?: false
    }

    suspend fun startCalibWizard(): Boolean {
        return podClient?.startCalibWizard() ?: false
    }

    suspend fun abortCalibWizard(): Boolean {
        return podClient?.abortCalibWizard() ?: false
    }

    suspend fun disconnect() {
        telemetryJob?.cancel()
        telemetryJob = null
        podClient?.disconnect()
        podClient = null
        _handshake.value = null
        CalibrationRepository.instance.clear()
        _appState.value = AppState.DISCONNECTED
        telemetryStore.clear()
    }

    companion object {
        @Volatile
        private var INSTANCE: ConnectionManager? = null

        fun getInstance(context: Context): ConnectionManager =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: ConnectionManager(context).also { INSTANCE = it }
            }
    }
}
