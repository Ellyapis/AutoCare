package com.example.autocare.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.autocare.data.local.entity.ServicePartEntity

@Dao
interface ServicePartDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(parts: List<ServicePartEntity>)

    @Query("DELETE FROM service_parts WHERE serviceRecordId = :serviceRecordId")
    suspend fun deleteForRecord(serviceRecordId: Long)

    @Query("SELECT * FROM service_parts WHERE serviceRecordId = :serviceRecordId ORDER BY id")
    suspend fun getForRecord(serviceRecordId: Long): List<ServicePartEntity>
}
