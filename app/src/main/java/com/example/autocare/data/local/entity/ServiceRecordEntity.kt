package com.example.autocare.data.local.entity

import androidx.room.Embedded
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import java.time.LocalDate

@Entity(
    tableName = "service_records",
    foreignKeys = [ForeignKey(
        entity = VehicleEntity::class,
        parentColumns = ["id"],
        childColumns = ["vehicleId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["vehicleId", "date"])],
)
data class ServiceRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: Long,
    val title: String,
    @ColumnInfo(defaultValue = "'Другое'") val serviceType: String = "Другое",
    val date: LocalDate,
    val mileageKm: Long? = null,
    /** Informational only: this amount is deliberately excluded from financial totals. */
    val costKopecks: Long? = null,
    @ColumnInfo(defaultValue = "1") val totalCostManual: Boolean = true,
    /** Optional labour-only amount; costKopecks remains the informational final amount. */
    val laborCostKopecks: Long? = null,
    val serviceName: String? = null,
    val comment: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

data class ServiceRecordWithPhotos(
    @Embedded val serviceRecord: ServiceRecordEntity,
    @Relation(parentColumn = "id", entityColumn = "serviceRecordId")
    val photos: List<ServicePhotoEntity>,
    @Relation(parentColumn = "id", entityColumn = "serviceRecordId")
    val parts: List<ServicePartEntity>,
)
