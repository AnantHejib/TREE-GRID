package com.treesurvey.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.treesurvey.app.domain.model.MeasurementMode

/**
 * Room entity that stores one complete measurement record per the V1 data model.
 *
 * Raw evidence (range, IMU) and derived results are stored together so that
 * the segmentation/geometry algorithms can be re-run on the same data later.
 */
@Entity(tableName = "measurements")
data class MeasurementEntity(
    @PrimaryKey
    val measurementId: String,              // UUID, shared with pod via measurement_id
    val sessionId: String,
    val deviceSerial: String,
    val mode: MeasurementMode,
    val timestampMs: Long,

    // Calibration snapshot
    val calibrationId: String,
    val firmwareVersion: String,
    val modelVersion: String,               // TFLite model version used

    // Raw pod data
    val rangeM: Float,
    val rangeQuality: Float,
    val pitchDeg: Float,
    val rollDeg: Float,
    val batteryPercent: Int,

    // Additional raw samples for Height/Crown (stored as JSON string)
    val rawAnglesJson: String = "",         // e.g. {"baseDeg":5.1,"topDeg":30.2}

    // Image evidence (DBH only)
    val jpegPath: String = "",              // app-private calibrated JPEG
    val thumbnailPath: String = "",

    // Derived result
    val derivedValueCm: Float = 0f,         // DBH in cm, height in cm, crown in cm
    val confidencePercent: Int = 0,
    val qualityFlags: Int = 0,              // bitmask per MeasurementResult.Dbh

    // Audit
    val accepted: Boolean = false,
    val processingDurationMs: Long = 0,
    val algorithmVersion: String = "1.0",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val locationAccuracyM: Float? = null,
    val locationTimestampMs: Long? = null,
    val locationSource: String? = null
)
