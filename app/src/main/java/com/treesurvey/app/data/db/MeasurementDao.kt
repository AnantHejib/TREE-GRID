package com.treesurvey.app.data.db

import androidx.room.*
import com.treesurvey.app.domain.model.MeasurementMode
import kotlinx.coroutines.flow.Flow

@Dao
interface MeasurementDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(measurement: MeasurementEntity)

    @Query("SELECT * FROM measurements ORDER BY timestampMs DESC")
    fun getAllFlow(): Flow<List<MeasurementEntity>>

    @Query("SELECT * FROM measurements WHERE mode = :mode ORDER BY timestampMs DESC")
    fun getByModeFlow(mode: MeasurementMode): Flow<List<MeasurementEntity>>

    @Query("SELECT * FROM measurements WHERE measurementId = :id LIMIT 1")
    suspend fun getById(id: String): MeasurementEntity?

    @Query("SELECT * FROM measurements WHERE sessionId = :sessionId AND mode = :mode AND accepted = 1 ORDER BY timestampMs DESC LIMIT 1")
    suspend fun getAcceptedBySessionAndMode(sessionId: String, mode: MeasurementMode): MeasurementEntity?

    @Query("UPDATE measurements SET accepted = :accepted WHERE measurementId = :id")
    suspend fun updateAccepted(id: String, accepted: Boolean)

    @Query("DELETE FROM measurements WHERE measurementId = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT COUNT(*) FROM measurements WHERE accepted = 1")
    suspend fun acceptedCount(): Int
}
