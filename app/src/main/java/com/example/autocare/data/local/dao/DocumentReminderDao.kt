package com.example.autocare.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.autocare.data.local.entity.DocumentReminderEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentReminderDao {
    @Query("SELECT * FROM document_reminders WHERE documentId = :documentId")
    suspend fun get(documentId: Long): DocumentReminderEntity?

    @Query("SELECT * FROM document_reminders ORDER BY documentId")
    fun observeAll(): Flow<List<DocumentReminderEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(reminder: DocumentReminderEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun update(reminder: DocumentReminderEntity): Int

    @Query("DELETE FROM document_reminders WHERE documentId = :documentId")
    suspend fun delete(documentId: Long): Int
}
