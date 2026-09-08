package com.treesurvey.app.ui.viewmodels

import android.content.Context
import androidx.lifecycle.*
import com.treesurvey.app.domain.model.AppState
import com.treesurvey.app.network.ConnectionManager
import com.treesurvey.app.network.TelemetryStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HomeViewModel(
    private val connectionManager: ConnectionManager,
    private val telemetryStore: TelemetryStore,
    private val repository: com.treesurvey.app.data.repository.LocalRepository
) : ViewModel() {

    val records = repository.allMeasurements().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val appState = connectionManager.appState.stateIn(viewModelScope, SharingStarted.Eagerly, AppState.READY)
    val handshake = connectionManager.handshake.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val telemetry = telemetryStore.latest.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun disconnect() {
        viewModelScope.launch { connectionManager.disconnect() }
    }

    companion object {
        fun factory(context: Context) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return HomeViewModel(
                    ConnectionManager.getInstance(context),
                    TelemetryStore.instance,
                    com.treesurvey.app.data.repository.LocalRepository.getInstance(context)
                ) as T
            }
        }
    }
}
