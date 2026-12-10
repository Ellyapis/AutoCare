package com.example.autocare.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.autocare.data.local.entity.ServicePhotoEntity

@Dao
interface ServicePhotoDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(photo: ServicePhotoEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(photos: List<ServicePhotoEntity>): List<Long>

    @Query("SELECT * FROM service_photos WHERE serviceRecordId = :recordId ORDER BY id")
    suspend fun getForRecord(recordId: Long): List<ServicePhotoEntity>

    @Query("SELECT filePath FROM service_photos WHERE serviceRecordId = :recordId")
    suspend fun getPathsForRecord(recordId: Long): List<String>

    @Query("DELETE FROM service_photos WHERE id = :photoId AND serviceRecordId = :recordId")
    suspend fun deletePhoto(recordId: Long, photoId: Long): Int

    @Query("DELETE FROM service_photos WHERE serviceRecordId = :recordId")
    suspend fun deleteForRecord(recordId: Long): Int
}
