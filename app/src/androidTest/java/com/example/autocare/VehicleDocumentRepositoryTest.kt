package com.example.autocare

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.example.autocare.data.files.MediaFileStore
import com.example.autocare.data.local.AutoCareDatabase
import com.example.autocare.data.local.entity.DocumentReminderEntity
import com.example.autocare.data.local.entity.VehicleDocumentEntity
import com.example.autocare.data.local.entity.VehicleEntity
import com.example.autocare.data.repository.VehicleDocumentRepository
import java.io.InputStream
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VehicleDocumentRepositoryTest {
    @Test fun vehicleDocumentsAreIsolatedAndDriverLicenseHasNoVehicle() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AutoCareDatabase::class.java).build()
        try {
            val firstCar = db.vehicleDao().insert(VehicleEntity(brand = "A", model = "One", fuelType = "GASOLINE", currentMileageKm = 1))
            val secondCar = db.vehicleDao().insert(VehicleEntity(brand = "B", model = "Two", fuelType = "GASOLINE", currentMileageKm = 2))
            val repository = VehicleDocumentRepository(db, NoopMediaFileStore)
            repository.add(VehicleDocumentEntity(vehicleId = firstCar, title = "СТС", documentType = "STS"))
            repository.add(VehicleDocumentEntity(vehicleId = secondCar, title = "Полис", documentType = "OSAGO"))
            val licenseId = repository.add(
                VehicleDocumentEntity(vehicleId = null, title = "Удостоверение", documentType = VehicleDocumentRepository.TYPE_DRIVER_LICENSE, expirationDate = LocalDate.of(2030, 1, 1)),
                reminders = DocumentReminderEntity(0, "30,14,7,1,0"),
            )
            assertEquals(1, repository.observeForVehicle(firstCar).first().size)
            assertEquals(1, repository.observeForVehicle(secondCar).first().size)
            val license = repository.get(licenseId)
            assertNull(license?.vehicleId)
            assertEquals(licenseId, db.documentReminderDao().get(licenseId)?.documentId)
            repository.update(license!!.copy(expirationDate = LocalDate.of(2031, 1, 1)), reminders = DocumentReminderEntity(licenseId, "14,7,1"))
            assertEquals("14,7,1", db.documentReminderDao().get(licenseId)?.notifyDaysBefore)
            assertEquals(1, db.documentReminderDao().observeAll().first().size)
            repository.update(license.copy(expirationDate = null), reminders = null)
            assertNull(db.documentReminderDao().get(licenseId))
            repository.delete(null, licenseId)
            assertEquals(0, repository.observeOwnerDocuments().first().size)
        } finally {
            db.close()
        }
    }

    private object NoopMediaFileStore : MediaFileStore {
        override suspend fun copyFrom(input: InputStream, directory: String, extension: String) = error("Not used in this test")
        override suspend fun delete(relativePath: String) = Unit
    }
}
