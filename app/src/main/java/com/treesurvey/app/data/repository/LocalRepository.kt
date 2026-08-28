package com.treesurvey.app.data.repository

import android.content.Context
import com.treesurvey.app.data.db.AppDatabase
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.domain.model.MeasurementMode
import kotlinx.coroutines.flow.Flow

/**
 * LocalRepository wraps the Room database and app-private file storage.
 *
 * All operations run on the IO dispatcher via Room's built-in suspension.
 */
class LocalRepository(context: Context) {

    private val dao = AppDatabase.getInstance(context).measurementDao()

    /** Insert or replace a measurement record. */
    suspend fun saveMeasurement(entity: MeasurementEntity) {
        dao.insert(entity)
    }

    /** Observe all measurements ordered by newest first. */
    fun allMeasurements(): Flow<List<MeasurementEntity>> = dao.getAllFlow()

    /** Observe measurements filtered by mode. */
    fun measurementsByMode(mode: MeasurementMode): Flow<List<MeasurementEntity>> =
        dao.getByModeFlow(mode)

    /** Look up a single measurement by its ID. */
    suspend fun findById(id: String): MeasurementEntity? = dao.getById(id)

    /** Mark a measurement as accepted or retaken. */
    suspend fun setAccepted(id: String, accepted: Boolean) {
        dao.updateAccepted(id, accepted)
    }

    /** Delete a single measurement record. */
    suspend fun delete(id: String) {
        dao.deleteById(id)
    }

    companion object {
        @Volatile
        private var INSTANCE: LocalRepository? = null

        fun getInstance(context: Context): LocalRepository =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: LocalRepository(context).also { INSTANCE = it }
            }
    }
}
