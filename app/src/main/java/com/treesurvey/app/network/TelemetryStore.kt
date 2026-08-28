package com.treesurvey.app.network

import com.treesurvey.app.network.model.TelemetryFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds the latest [TelemetryFrame] from the active WebSocket connection.
 *
 * Written on the IO thread by PodClient; read on any thread by the UI layer.
 * Implemented as a singleton so both the network and UI layers share state.
 */
class TelemetryStore private constructor() {

    private val _latest = MutableStateFlow(TelemetryFrame.EMPTY)
    val latest: StateFlow<TelemetryFrame> = _latest.asStateFlow()

    fun update(frame: TelemetryFrame) {
        _latest.value = frame
    }

    fun clear() {
        _latest.value = TelemetryFrame.EMPTY
    }

    companion object {
        val instance: TelemetryStore by lazy { TelemetryStore() }
    }
}
