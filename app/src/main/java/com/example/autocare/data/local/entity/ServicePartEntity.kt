package com.example.autocare.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "service_parts",
    foreignKeys = [ForeignKey(
        entity = ServiceRecordEntity::class,
        parentColumns = ["id"],
        childColumns = ["serviceRecordId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("serviceRecordId")],
)
data class ServicePartEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val serviceRecordId: Long,
    val name: String,
    val quantity: Long,
    val unitPriceKopecks: Long,
)
