package com.example.autocare.data.local.converter

import androidx.room.TypeConverter
import java.time.LocalDate

/** Stores date-only values in canonical ISO-8601 form (yyyy-MM-dd). */
class DateConverters {
    @TypeConverter
    fun fromLocalDate(value: LocalDate?): String? = value?.toString()

    @TypeConverter
    fun toLocalDate(value: String?): LocalDate? = value?.let(LocalDate::parse)
}
