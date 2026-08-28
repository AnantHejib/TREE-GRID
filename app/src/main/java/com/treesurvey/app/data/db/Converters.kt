package com.treesurvey.app.data.db

import androidx.room.TypeConverter
import com.treesurvey.app.domain.model.MeasurementMode

class Converters {
    @TypeConverter
    fun fromMeasurementMode(mode: MeasurementMode): String = mode.name

    @TypeConverter
    fun toMeasurementMode(value: String): MeasurementMode = MeasurementMode.valueOf(value)
}
