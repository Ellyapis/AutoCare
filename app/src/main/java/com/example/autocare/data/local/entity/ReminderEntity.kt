package com.example.autocare.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate

@Entity(
    tableName = "reminders",
    foreignKeys = [ForeignKey(
        entity = VehicleEntity::class,
        parentColumns = ["id"],
        childColumns = ["vehicleId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [
        Index(value = ["vehicleId", "dueDate", "dueMileageKm"]),
        Index(value = ["sourceServiceRecordId"], unique = true),
    ],
)
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    val title: String,
    val description: String? = null,
    val dueDate: LocalDate? = null,
    val dueMileageKm: Long? = null,
    val sourceServiceRecordId: Long? = null,
    /** Persist only PENDING or COMPLETED. Overdue is derived from due values and vehicle state. */
    val status: String = PENDING,
    val notificationEnabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    companion object {
        const val PENDING = "PENDING"
        const val COMPLETED = "COMPLETED"
    }
}
