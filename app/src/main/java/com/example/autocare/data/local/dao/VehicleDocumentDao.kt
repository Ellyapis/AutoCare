package com.example.autocare.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.autocare.data.local.entity.VehicleDocumentEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface VehicleDocumentDao {
    @Query("SELECT * FROM vehicle_documents WHERE vehicleId = :vehicleId ORDER BY expirationDate, id")
    fun observeForVehicle(vehicleId: Long): Flow<List<VehicleDocumentEntity>>

    @Query("SELECT * FROM vehicle_documents WHERE vehicleId IS NULL ORDER BY expirationDate, id")
    fun observeOwnerDocuments(): Flow<List<VehicleDocumentEntity>>

    @Query("SELECT * FROM vehicle_documents WHERE id = :documentId AND vehicleId = :vehicleId")
    suspend fun getById(vehicleId: Long?, documentId: Long): VehicleDocumentEntity?

    @Query("SELECT * FROM vehicle_documents WHERE id = :documentId")
    suspend fun getById(documentId: Long): VehicleDocumentEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(document: VehicleDocumentEntity): Long

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun update(document: VehicleDocumentEntity): Int

    @Query("DELETE FROM vehicle_documents WHERE id = :documentId AND vehicleId = :vehicleId")
    suspend fun deleteById(vehicleId: Long?, documentId: Long): Int

    @Query("DELETE FROM vehicle_documents WHERE id = :documentId")
    suspend fun deleteById(documentId: Long): Int
}
