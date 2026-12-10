package com.example.autocare

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.autocare.data.local.AutoCareDatabase
import com.example.autocare.data.local.MIGRATION_2_3
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AutoCareDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test fun migrationKeepsExistingVehicleDocumentsAndAllowsOwnerScope() {
        helper.createDatabase(TEST_DATABASE, 2).apply {
            execSQL("INSERT INTO vehicles(id,brand,model,fuelType,currentMileageKm,createdAt,updatedAt) VALUES(1,'Lada','Vesta','GASOLINE',1000,1,1)")
            execSQL("INSERT INTO vehicle_documents(id,vehicleId,title,documentType,createdAt,updatedAt) VALUES(7,1,'Old policy','OSAGO',2,2)")
            execSQL("INSERT INTO reminders(id,vehicleId,title,dueDate,dueMileageKm,sourceServiceRecordId,status,notificationEnabled,createdAt,updatedAt) VALUES(3,1,'Old service','2030-01-01',NULL,NULL,'PENDING',1,2,2)")
            close()
        }
        helper.runMigrationsAndValidate(TEST_DATABASE, 3, true, MIGRATION_2_3).use { db ->
            db.query("SELECT vehicleId,title,mimeType FROM vehicle_documents WHERE id=7").use { cursor ->
                check(cursor.moveToFirst())
                assertEquals(1L, cursor.getLong(0))
                assertEquals("Old policy", cursor.getString(1))
                assertEquals("image/*", cursor.getString(2))
            }
            db.execSQL("INSERT INTO vehicle_documents(id,vehicleId,title,documentType,mimeType,createdAt,updatedAt) VALUES(8,NULL,'Driver license','DRIVER_LICENSE','application/pdf',3,3)")
            db.query("SELECT vehicleId FROM vehicle_documents WHERE id=8").use { cursor ->
                check(cursor.moveToFirst())
                assertEquals(true, cursor.isNull(0))
            }
            db.query("SELECT COUNT(*) FROM reminders WHERE id=3 AND vehicleId=1").use { cursor ->
                check(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
        }
    }

    private companion object { const val TEST_DATABASE = "document-migration-test" }
}
