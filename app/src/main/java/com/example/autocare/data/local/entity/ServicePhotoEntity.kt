package com.example.autocare.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "service_photos",
    foreignKeys = [ForeignKey(
        entity = ServiceRecordEntity::class,
        parentColumns = ["id"],
        childColumns = ["serviceRecordId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["serviceRecordId"])],
)
data class ServicePhotoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val serviceRecordId: Long,
    val filePath: String,
    val createdAt: Long = System.currentTimeMillis(),
)
