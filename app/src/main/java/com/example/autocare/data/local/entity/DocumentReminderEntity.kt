package com.example.autocare.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "document_reminders",
    foreignKeys = [ForeignKey(
        entity = VehicleDocumentEntity::class,
        parentColumns = ["id"],
        childColumns = ["documentId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("documentId", unique = true)],
)
data class DocumentReminderEntity(
    @PrimaryKey val documentId: Long,
    /** Comma separated day offsets chosen from 30,14,7,1,0. */
    val notifyDaysBefore: String = "30,14,7,1,0",
    val enabled: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis(),
)
