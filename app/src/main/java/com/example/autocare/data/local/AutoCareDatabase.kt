package com.example.autocare.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.example.autocare.data.local.converter.DateConverters
import com.example.autocare.data.local.dao.ExpenseDao
import com.example.autocare.data.local.dao.FuelRecordDao
import com.example.autocare.data.local.dao.MediaPathDao
import com.example.autocare.data.local.dao.ReminderDao
import com.example.autocare.data.local.dao.ServicePhotoDao
import com.example.autocare.data.local.dao.ServicePartDao
import com.example.autocare.data.local.dao.ServiceRecordDao
import com.example.autocare.data.local.dao.VehicleDao
import com.example.autocare.data.local.dao.VehicleDocumentDao
import com.example.autocare.data.local.dao.DocumentReminderDao
import com.example.autocare.data.local.entity.ExpenseEntity
import com.example.autocare.data.local.entity.FuelRecordEntity
import com.example.autocare.data.local.entity.ReminderEntity
import com.example.autocare.data.local.entity.ServicePhotoEntity
import com.example.autocare.data.local.entity.ServiceRecordEntity
import com.example.autocare.data.local.entity.ServicePartEntity
import com.example.autocare.data.local.entity.VehicleDocumentEntity
import com.example.autocare.data.local.entity.DocumentReminderEntity
import com.example.autocare.data.local.entity.VehicleEntity

internal const val DATABASE_VERSION = 3

@Database(
    entities = [
        VehicleEntity::class,
        FuelRecordEntity::class,
        ExpenseEntity::class,
        ServiceRecordEntity::class,
        ServicePartEntity::class,
        ServicePhotoEntity::class,
        ReminderEntity::class,
        VehicleDocumentEntity::class,
        DocumentReminderEntity::class,
    ],
    version = DATABASE_VERSION,
    exportSchema = true,
)
@TypeConverters(DateConverters::class)
abstract class AutoCareDatabase : RoomDatabase() {
    abstract fun vehicleDao(): VehicleDao
    abstract fun fuelRecordDao(): FuelRecordDao
    abstract fun mediaPathDao(): MediaPathDao
    abstract fun expenseDao(): ExpenseDao
    abstract fun serviceRecordDao(): ServiceRecordDao
    abstract fun servicePhotoDao(): ServicePhotoDao
    abstract fun servicePartDao(): ServicePartDao
    abstract fun reminderDao(): ReminderDao
    abstract fun vehicleDocumentDao(): VehicleDocumentDao
    abstract fun documentReminderDao(): DocumentReminderDao
}
