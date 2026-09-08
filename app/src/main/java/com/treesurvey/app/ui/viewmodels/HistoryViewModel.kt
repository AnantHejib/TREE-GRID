package com.treesurvey.app.ui.viewmodels

import android.content.Context
import androidx.lifecycle.*
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.data.repository.LocalRepository
import com.treesurvey.app.domain.model.MeasurementMode
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class HistoryViewModel(private val localRepository: LocalRepository) : ViewModel() {

    private val _filterMode = MutableStateFlow<MeasurementMode?>(null)
    val filterMode: StateFlow<MeasurementMode?> = _filterMode.asStateFlow()

    val errorMessage = MutableStateFlow<String?>(null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val measurements: StateFlow<List<MeasurementEntity>> = _filterMode
        .flatMapLatest { mode ->
            if (mode == null) localRepository.allMeasurements()
            else localRepository.measurementsByMode(mode)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun setCoordinates(entity: MeasurementEntity, latitude: Double, longitude: Double) {
        if (!com.treesurvey.app.domain.SurveyLocation.validCoordinates(latitude, longitude)) return
        viewModelScope.launch {
            try {
                localRepository.saveMeasurement(entity.copy(latitude = latitude, longitude = longitude,
                    locationAccuracyM = null, locationTimestampMs = System.currentTimeMillis(), locationSource = "manual"))
                errorMessage.value = null
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { errorMessage.value = "Could not save coordinates. Please retry." }
        }
    }

    fun setFilter(mode: MeasurementMode?) {
        _filterMode.value = mode
    }

    fun delete(measurementId: String) {
        viewModelScope.launch {
            try { localRepository.delete(measurementId); errorMessage.value = null }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { errorMessage.value = "Could not delete this measurement. Please retry." }
        }
    }

    companion object {
        fun factory(context: Context) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return HistoryViewModel(LocalRepository.getInstance(context)) as T
            }
        }
    }
}
