package com.treesurvey.app.network

import android.content.Context
import android.util.Log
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

    /**
     * Connect to the pod over the given SSID.
     * @param ssid The pod's Wi-Fi SSID. Null uses demo/mock mode.
     */
    suspend fun connect(ssid: String?, password: String = "") {
        if (_appState.value != AppState.DISCONNECTED && _appState.value != AppState.ERROR) return
        try {
            _appState.value = AppState.CONNECTING
            _errorMessage.value = null
            telemetryJob?.cancelAndJoin()
            podClient?.disconnect()
            _handshake.value = null
            telemetryStore.clear()

            val client: PodClient = if (ssid == null) {
                Log.i(TAG, "Using mock/demo mode")
                MockPodClient()
            } else {
                Log.i(TAG, "Connecting to real pod SSID: $ssid")
                RealPodClient(context)
            }
            podClient = client

            val handshake = client.connect(ssid ?: "TREEPOD-DEMO", password)
            _handshake.value = handshake

            _appState.value = AppState.CHECKING

            // Start streaming telemetry in background
            telemetryJob = scope.launch {
                try {
                    client.streamTelemetry(telemetryStore)
                } catch (e: CancellationException) {
                    Log.d(TAG, "Telemetry stream cancelled")
                } catch (e: Exception) {
                    telemetryStore.clear()
                    Log.e(TAG, "Telemetry stream error", e)
                    _appState.value = AppState.ERROR
                    _errorMessage.value = "Telemetry lost: ${e.message}"
                }
            }

            // Transition to READY after a brief preflight delay (preflight done in DeviceCheckViewModel)
            // The DeviceCheckViewModel will call setReady() after all checks pass.

        } catch (e: CancellationException) {
            withContext(NonCancellable) { disconnect() }
            throw e
        } catch (e: Exception) {
            podClient?.disconnect()
            podClient = null
            _handshake.value = null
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

    suspend fun triggerAndDownloadJpeg(measurementId: String): PodCapture {
        return podClient?.triggerAndDownloadJpeg(measurementId) ?: error("TreePod is disconnected")
    }

    suspend fun disconnect() {
        telemetryJob?.cancel()
        telemetryJob = null
        podClient?.disconnect()
        podClient = null
        _handshake.value = null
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
