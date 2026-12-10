package com.example.autocare.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.autocare.data.local.entity.ReminderEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders WHERE vehicleId = :vehicleId ORDER BY dueDate, dueMileageKm, id")
    fun observeForVehicle(vehicleId: Long): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE id = :reminderId AND vehicleId = :vehicleId")
    suspend fun getById(vehicleId: Long, reminderId: Long): ReminderEntity?

    @Query("SELECT * FROM reminders WHERE vehicleId = :vehicleId AND sourceServiceRecordId = :serviceRecordId LIMIT 1")
    suspend fun getForService(vehicleId: Long, serviceRecordId: Long): ReminderEntity?

    @Query("DELETE FROM reminders WHERE vehicleId = :vehicleId AND sourceServiceRecordId = :serviceRecordId")
    suspend fun deleteForService(vehicleId: Long, serviceRecordId: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(reminder: ReminderEntity): Long

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun update(reminder: ReminderEntity): Int

    @Query("DELETE FROM reminders WHERE id = :reminderId AND vehicleId = :vehicleId")
    suspend fun deleteById(vehicleId: Long, reminderId: Long): Int
}
