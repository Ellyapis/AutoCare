package com.example.autocare.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate

@Entity(
    tableName = "vehicle_documents",
    foreignKeys = [ForeignKey(
        entity = VehicleEntity::class,
        parentColumns = ["id"],
        childColumns = ["vehicleId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["vehicleId", "expirationDate"])],
)
data class VehicleDocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Null only for the owner's personal driver license. */
    val vehicleId: Long?,
    val title: String,
    val documentType: String,
    val issueDate: LocalDate? = null,
    val expirationDate: LocalDate? = null,
    val documentNumber: String? = null,
    val filePath: String? = null,
    val mimeType: String = "image/*",
    val comment: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)
