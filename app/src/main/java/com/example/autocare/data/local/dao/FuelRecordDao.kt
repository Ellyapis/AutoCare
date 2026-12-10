package com.example.autocare.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.autocare.data.local.entity.FuelRecordEntity
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

@Dao
interface FuelRecordDao {
    @Query("SELECT * FROM fuel_records WHERE vehicleId = :vehicleId ORDER BY date DESC, mileageKm DESC, id DESC")
    fun observeForVehicle(vehicleId: Long): Flow<List<FuelRecordEntity>>

    @Query("SELECT * FROM fuel_records WHERE id = :recordId AND vehicleId = :vehicleId")
    suspend fun getById(vehicleId: Long, recordId: Long): FuelRecordEntity?

    @Query("SELECT * FROM fuel_records WHERE vehicleId = :vehicleId ORDER BY date ASC, mileageKm ASC, id ASC")
    suspend fun getMileageHistory(vehicleId: Long): List<FuelRecordEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(record: FuelRecordEntity): Long

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun update(record: FuelRecordEntity): Int

    @Query("DELETE FROM fuel_records WHERE id = :recordId AND vehicleId = :vehicleId")
    suspend fun deleteById(vehicleId: Long, recordId: Long): Int

    @Query(
        "SELECT COALESCE(SUM(totalCostKopecks), 0) FROM fuel_records " +
            "WHERE vehicleId = :vehicleId AND date >= :fromDate AND date <= :throughDate",
    )
    fun observeFuelTotal(
        vehicleId: Long,
        fromDate: LocalDate,
        throughDate: LocalDate,
    ): Flow<Long>

    @Query(
        "SELECT COALESCE(SUM(totalCostKopecks), 0) FROM fuel_records " +
            "WHERE vehicleId = :vehicleId AND date >= :fromDate AND date <= :throughDate",
    )
    suspend fun getFuelTotal(
        vehicleId: Long,
        fromDate: LocalDate,
        throughDate: LocalDate,
    ): Long
}
