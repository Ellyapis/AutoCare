package com.example.autocare.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.autocare.data.local.entity.VehicleEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface VehicleDao {
    @Query("SELECT * FROM vehicles ORDER BY updatedAt DESC, id DESC")
    fun observeAll(): Flow<List<VehicleEntity>>

    @Query("SELECT * FROM vehicles WHERE id = :vehicleId")
    fun observeById(vehicleId: Long): Flow<VehicleEntity?>

    @Query("SELECT * FROM vehicles WHERE id = :vehicleId")
    suspend fun getById(vehicleId: Long): VehicleEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM vehicles WHERE id = :vehicleId)")
    suspend fun exists(vehicleId: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(vehicle: VehicleEntity): Long

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun update(vehicle: VehicleEntity): Int

    @Query(
        "UPDATE vehicles SET currentMileageKm = :mileageKm, updatedAt = :updatedAt " +
            "WHERE id = :vehicleId AND currentMileageKm < :mileageKm",
    )
    suspend fun advanceMileage(vehicleId: Long, mileageKm: Long, updatedAt: Long): Int

    @Query("DELETE FROM vehicles WHERE id = :vehicleId")
    suspend fun deleteById(vehicleId: Long): Int
}
