package com.example.autocare.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.example.autocare.data.local.entity.ServiceRecordEntity
import com.example.autocare.data.local.entity.ServiceRecordWithPhotos
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

@Dao
interface ServiceRecordDao {
    @Transaction
    @Query("SELECT * FROM service_records WHERE vehicleId = :vehicleId ORDER BY date DESC, id DESC")
    fun observeForVehicle(vehicleId: Long): Flow<List<ServiceRecordWithPhotos>>

    @Query("SELECT * FROM service_records WHERE id = :recordId AND vehicleId = :vehicleId")
    suspend fun getById(vehicleId: Long, recordId: Long): ServiceRecordEntity?

    @Query("SELECT * FROM service_records WHERE vehicleId = :vehicleId ORDER BY date ASC, id ASC")
    suspend fun getMileageHistory(vehicleId: Long): List<ServiceRecordEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(record: ServiceRecordEntity): Long

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun update(record: ServiceRecordEntity): Int

    @Query("DELETE FROM service_records WHERE id = :recordId AND vehicleId = :vehicleId")
    suspend fun deleteById(vehicleId: Long, recordId: Long): Int

    @Query("SELECT filePath FROM service_photos WHERE serviceRecordId = :recordId")
    suspend fun getPhotoPaths(recordId: Long): List<String>
}
