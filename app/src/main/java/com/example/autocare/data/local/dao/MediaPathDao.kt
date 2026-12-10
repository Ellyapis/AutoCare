package com.example.autocare.data.local.dao

import androidx.room.Dao
import androidx.room.Query

@Dao
interface MediaPathDao {
    @Query(
        "SELECT imagePath FROM vehicles WHERE id = :vehicleId AND imagePath IS NOT NULL " +
            "UNION ALL SELECT imagePath FROM expenses WHERE vehicleId = :vehicleId AND imagePath IS NOT NULL " +
            "UNION ALL SELECT filePath FROM vehicle_documents WHERE vehicleId = :vehicleId AND filePath IS NOT NULL " +
            "UNION ALL SELECT service_photos.filePath FROM service_photos " +
            "INNER JOIN service_records ON service_records.id = service_photos.serviceRecordId " +
            "WHERE service_records.vehicleId = :vehicleId",
    )
    suspend fun getForVehicle(vehicleId: Long): List<String>

    @Query(
        "SELECT EXISTS(" +
            "SELECT 1 FROM vehicles WHERE imagePath = :path " +
            "UNION ALL SELECT 1 FROM expenses WHERE imagePath = :path " +
            "UNION ALL SELECT 1 FROM vehicle_documents WHERE filePath = :path " +
            "UNION ALL SELECT 1 FROM service_photos WHERE filePath = :path)",
    )
    suspend fun isReferenced(path: String): Boolean
}
