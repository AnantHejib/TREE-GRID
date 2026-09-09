package com.treesurvey.app.ui.viewmodels

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.treesurvey.app.data.repository.LocalRepository
import com.treesurvey.app.domain.model.MeasurementMode
import com.treesurvey.app.network.SurveyApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class SurveyMapViewModel(repository: LocalRepository) : ViewModel() {
    val records = repository.allMeasurements().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val remote = MutableStateFlow<List<JSONObject>>(emptyList())
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow("Local survey points. Connect a server to view shared surveys.")
    // Session-only token: never written to preferences or included in the map WebView.
    var serverUrl = ""
    var token = ""
    private var remoteServer = ""
    val points = combine(records, remote) { local, shared ->
        val points = linkedMapOf<String, JSONObject>()
        shared.forEach { points[it.getJSONObject("properties").getString("id")] = it }
        local.filter { it.accepted && it.mode == MeasurementMode.DBH && it.latitude != null && it.longitude != null }
            .groupBy { it.sessionId }
            .forEach { (treeId, dbhRecords) ->
                val dbh = dbhRecords.maxBy { it.timestampMs }
                points[treeId] = SurveyApiClient.point(dbh, local.filter { it.sessionId == treeId })
            }
        JSONObject().put("type", "FeatureCollection").put("features", JSONArray(points.values.toList())).toString()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, "{\"type\":\"FeatureCollection\",\"features\":[]}")

    fun connect(base: String, accessToken: String, upload: Boolean) {
        if (busy.value) return
        serverUrl = base.trim(); token = accessToken.trim()
        if (remoteServer != serverUrl) remote.value = emptyList()
        busy.value = true
        viewModelScope.launch {
            try {
                val eligible = records.value.filter { it.accepted && it.mode == MeasurementMode.DBH && it.latitude != null && it.longitude != null }
                if (upload) SurveyApiClient.upload(serverUrl, token, eligible)
                remote.value = SurveyApiClient.fetch(serverUrl, token)
                remoteServer = serverUrl
                message.value = if (upload) "Uploaded ${eligible.size} local points. Loaded ${remote.value.size} shared points. Photos stay on this phone."
                    else "Loaded ${remote.value.size} shared survey points."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message.value = e.message ?: "Unable to reach the survey server. Your local records are safe." }
            finally { busy.value = false }
        }
    }
    companion object {
        fun factory(context: Context) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SurveyMapViewModel(LocalRepository.getInstance(context)) as T
        }
    }
}
