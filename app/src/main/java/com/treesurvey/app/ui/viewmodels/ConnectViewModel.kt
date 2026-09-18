package com.treesurvey.app.ui.viewmodels

import android.content.Context
import androidx.lifecycle.*
import com.treesurvey.app.domain.CalibrationRepository
import com.treesurvey.app.domain.model.AppState
import com.treesurvey.app.network.ConnectionManager
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ConnectViewModel(private val connectionManager: ConnectionManager) : ViewModel() {

    val appState = connectionManager.appState.stateIn(viewModelScope, SharingStarted.Eagerly, AppState.DISCONNECTED)
    val errorMessage = connectionManager.errorMessage.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Connect directly to TreePod hardware via USB-C OTG cable (Zero Wi-Fi). */
    fun connectUsb() {
        viewModelScope.launch { connectionManager.connectUsb() }
    }

    fun isUsbDeviceAttached(): Boolean = connectionManager.isUsbDeviceAttached()

    /** Connect to a real pod by SSID. */
    fun connectToSsid(ssid: String) {
        viewModelScope.launch { connectionManager.connect(ssid) }
    }

    /** Start demo mode — no real hardware required. */
    fun connectDemo() {
        viewModelScope.launch { connectionManager.connect(null) }
    }

    companion object {
        fun factory(context: Context) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return ConnectViewModel(ConnectionManager.getInstance(context)) as T
            }
        }
    }
}
