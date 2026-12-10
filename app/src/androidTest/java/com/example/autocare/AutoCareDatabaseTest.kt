package com.example.autocare.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.database.sqlite.SQLiteConstraintException
import com.example.autocare.data.files.InternalMediaFileStore
import com.example.autocare.data.local.converter.DateConverters
import com.example.autocare.data.local.MIGRATION_1_2
import com.example.autocare.data.local.entity.ExpenseEntity
import com.example.autocare.data.local.entity.FuelRecordEntity
import com.example.autocare.data.local.entity.ReminderEntity
import com.example.autocare.data.local.entity.ServiceRecordEntity
import com.example.autocare.data.local.entity.ServicePartEntity
import com.example.autocare.data.local.entity.VehicleDocumentEntity
import com.example.autocare.data.local.entity.VehicleEntity
import com.example.autocare.data.repository.ExpenseRepository
import com.example.autocare.data.repository.FuelCostCalculator
import com.example.autocare.data.repository.FuelConsumptionCalculator
import com.example.autocare.data.repository.FuelRecordRepository
import com.example.autocare.data.repository.ReminderDisplayStatus
import com.example.autocare.data.repository.ReminderRepository
import com.example.autocare.data.repository.RepositoryException
import com.example.autocare.data.repository.ServiceRecordRepository
import com.example.autocare.data.repository.VehicleDocumentRepository
import com.example.autocare.data.repository.VehicleRepository
import com.example.autocare.data.repository.isOverdue
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutoCareDatabaseTest {
    private lateinit var app: Context
    private lateinit var database: AutoCareDatabase
    private lateinit var fileStore: InternalMediaFileStore

    @Before
    fun setUp() {
        app = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(app, AutoCareDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        fileStore = InternalMediaFileStore(app)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun storesRecordsSeparatelyAndCascadeDeletesOnlySelectedVehicle() = runBlocking {
        val vehicleRepository = VehicleRepository(database, fileStore)
        val expenseRepository = ExpenseRepository(database, fileStore)
        val fuelRepository = FuelRecordRepository(database)
        val serviceRepository = ServiceRecordRepository(database, fileStore)
        val documentRepository = VehicleDocumentRepository(database, fileStore)
        val reminderRepository = ReminderRepository(database)

        val vehiclePhoto = stagedFile("vehicles")
        val firstVehicleId = vehicleRepository.addVehicle(vehicle(imagePath = vehiclePhoto), listOf(vehiclePhoto))
        val secondVehicleId = vehicleRepository.addVehicle(vehicle("Вторая", mileage = 500L))

        val receipt = stagedFile("expenses")
        expenseRepository.add(
            ExpenseEntity(
                vehicleId = firstVehicleId,
                category = "PARKING",
                title = "Парковка",
                amountKopecks = 10_000,
                date = LocalDate.parse("2026-02-02"),
                imagePath = receipt,
            ),
            listOf(receipt),
        )
        fuelRepository.add(fuel(firstVehicleId, "2026-01-10", 1_000, 1_000, 20_000))
        fuelRepository.add(fuel(secondVehicleId, "2026-01-10", 500, 1_000, 20_000))

        val servicePhoto = stagedFile("service")
        serviceRepository.add(
            ServiceRecordEntity(
                vehicleId = firstVehicleId,
                title = "Замена масла",
                date = LocalDate.parse("2026-03-01"),
                mileageKm = 2_000,
                costKopecks = 400_000,
            ),
            listOf(servicePhoto),
        )
        reminderRepository.add(
            ReminderEntity(
                vehicleId = firstVehicleId,
                title = "Страховка",
                dueDate = LocalDate.parse("2026-12-31"),
            ),
        )
        val documentPath = stagedFile("documents")
        documentRepository.add(
            VehicleDocumentEntity(
                vehicleId = firstVehicleId,
                title = "Полис",
                documentType = "INSURANCE",
                filePath = documentPath,
            ),
            listOf(documentPath),
        )

        assertEquals(1, database.fuelRecordDao().observeForVehicle(firstVehicleId).first().size)
        assertEquals(1, database.fuelRecordDao().observeForVehicle(secondVehicleId).first().size)
        assertEquals(1, expenseRepository.observeForVehicle(firstVehicleId).first().size)
        assertEquals(1, serviceRepository.observeForVehicle(firstVehicleId).first().size)
        assertEquals(1, reminderRepository.observeForVehicle(firstVehicleId).first().size)
        assertEquals(1, documentRepository.observeForVehicle(firstVehicleId).first().size)

        // Fuel record (20,000) + ordinary expense (10,000); service cost is informational only.
        assertEquals(30_000L, expenseRepository.getTotalSpending(
            firstVehicleId,
            LocalDate.parse("2026-01-01"),
            LocalDate.parse("2026-12-31"),
        ))
        assertThrows(RepositoryException.FuelExpenseMustBeFuelRecord::class.java) {
            runBlocking {
                expenseRepository.add(
                    ExpenseEntity(
                        vehicleId = firstVehicleId,
                        category = "FUEL",
                        title = "Заправка",
                        amountKopecks = 20_000,
                        date = LocalDate.parse("2026-02-02"),
                    ),
                )
            }
        }

        assertTrue(vehicleRepository.deleteVehicle(firstVehicleId))
        assertTrue(database.fuelRecordDao().observeForVehicle(firstVehicleId).first().isEmpty())
        assertTrue(expenseRepository.observeForVehicle(firstVehicleId).first().isEmpty())
        assertTrue(serviceRepository.observeForVehicle(firstVehicleId).first().isEmpty())
        assertTrue(reminderRepository.observeForVehicle(firstVehicleId).first().isEmpty())
        assertTrue(documentRepository.observeForVehicle(firstVehicleId).first().isEmpty())
        assertNotNull(vehicleRepository.getVehicle(secondVehicleId))
        listOf(vehiclePhoto, receipt, servicePhoto, documentPath).forEach { assertFalse(file(it).exists()) }
    }

    @Test
    fun fuelBackfillEditDeleteAndVehicleIsolationRecalculateFromCurrentHistory() = runBlocking<Unit> {
        val vehicles = VehicleRepository(database, fileStore)
        val repository = FuelRecordRepository(database)
        val firstCar = vehicles.addVehicle(vehicle())
        val secondCar = vehicles.addVehicle(vehicle("Other"))

        fun entry(car: Long, day: String, km: Long, ml: Long, full: Boolean) = FuelRecordEntity(
            vehicleId = car, date = LocalDate.parse(day), mileageKm = km,
            fuelVolumeMl = ml, pricePerLiterKopecks = 5_000, totalCostKopecks = 0,
            isFullTank = full, fuelType = "АИ-95",
        )

        repository.add(entry(firstCar, "2026-01-01", 100, 40_000, true))
        repository.add(entry(firstCar, "2026-01-03", 300, 30_000, true))
        val backfilledId = repository.add(entry(firstCar, "2026-01-02", 200, 10_000, false))
        repository.add(entry(secondCar, "2026-01-01", 100, 9_000, true))
        repository.add(entry(secondCar, "2026-01-03", 300, 9_000, true))

        val firstHistory = database.fuelRecordDao().observeForVehicle(firstCar).first()
        val secondHistory = database.fuelRecordDao().observeForVehicle(secondCar).first()
        assertEquals(3, firstHistory.size)
        assertEquals(2, secondHistory.size)
        assertEquals(20.0, FuelConsumptionCalculator.averageLitresPer100Km(firstHistory)!!, .001)

        val edited = requireNotNull(repository.get(firstCar, backfilledId)).copy(fuelVolumeMl = 20_000)
        repository.update(edited)
        assertEquals(25.0, FuelConsumptionCalculator.averageLitresPer100Km(database.fuelRecordDao().observeForVehicle(firstCar).first())!!, .001)

        assertTrue(repository.delete(firstCar, backfilledId))
        assertEquals(15.0, FuelConsumptionCalculator.averageLitresPer100Km(database.fuelRecordDao().observeForVehicle(firstCar).first())!!, .001)
        assertEquals(350_000L, database.fuelRecordDao().getFuelTotal(firstCar, LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-31")))

        repository.add(entry(firstCar, "2026-01-04", 400, 5_000, false))
        repository.add(entry(firstCar, "2026-01-04", 350, 5_000, false))
        val sameDay = database.fuelRecordDao().observeForVehicle(firstCar).first().filter { it.date == LocalDate.parse("2026-01-04") }
        assertEquals(listOf(400L, 350L), sameDay.map { it.mileageKm })
        assertThrows(RepositoryException.MileageSequenceMismatch::class.java) {
            runBlocking { repository.add(entry(firstCar, "2026-01-04", 250, 5_000, false)) }
        }
    }

    @Test
    fun failedDatabaseInsertRollsBackNewFileWithoutRemovingExistingFile() = runBlocking {
        val vehicleRepository = VehicleRepository(database, fileStore)
        val expenseRepository = ExpenseRepository(database, fileStore)
        val vehicleId = vehicleRepository.addVehicle(vehicle())
        val storedImage = stagedFile("expenses")
        val expenseId = expenseRepository.add(
            ExpenseEntity(
                vehicleId = vehicleId,
                category = "OTHER",
                title = "Чек",
                amountKopecks = 500,
                date = LocalDate.parse("2026-04-01"),
                imagePath = storedImage,
            ),
            listOf(storedImage),
        )
        val uncommittedFile = stagedFile("expenses")

        assertThrows(RepositoryException.VehicleNotFound::class.java) {
            runBlocking {
                expenseRepository.add(
                    ExpenseEntity(
                        vehicleId = 999_999,
                        category = "OTHER",
                        title = "Не сохранится",
                        amountKopecks = 500,
                        date = LocalDate.parse("2026-04-02"),
                        imagePath = uncommittedFile,
                    ),
                    listOf(uncommittedFile),
                )
            }
        }

        assertTrue(file(storedImage).exists())
        assertFalse(file(uncommittedFile).exists())
        assertNotNull(expenseRepository.observeForVehicle(vehicleId).first().singleOrNull { it.id == expenseId })
    }

    @Test
    fun repositoriesSupportScopedCreateReadUpdateAndDelete() = runBlocking {
        val vehicles = VehicleRepository(database, fileStore)
        val fuels = FuelRecordRepository(database)
        val expenses = ExpenseRepository(database, fileStore)
        val services = ServiceRecordRepository(database, fileStore)
        val reminders = ReminderRepository(database)
        val documents = VehicleDocumentRepository(database, fileStore)
        val vehicleId = vehicles.addVehicle(vehicle())
        val otherVehicleId = vehicles.addVehicle(vehicle("Другой"))

        val fuelId = fuels.add(fuel(vehicleId, "2026-01-01", 100, 1_000, 20_000))
        val fuelRecord = fuels.get(vehicleId, fuelId)!!
        assertTrue(fuels.get(otherVehicleId, fuelId) == null)
        fuels.update(fuelRecord.copy(comment = "Исправлено"))
        assertEquals("Исправлено", fuels.get(vehicleId, fuelId)?.comment)
        assertTrue(fuels.delete(vehicleId, fuelId))
        assertFalse(fuels.delete(vehicleId, fuelId))

        val expenseId = expenses.add(
            ExpenseEntity(
                vehicleId = vehicleId,
                category = "PARKING",
                title = "Парковка",
                amountKopecks = 1_000,
                date = LocalDate.parse("2026-01-01"),
            ),
        )
        val expense = expenses.observeForVehicle(vehicleId).first().single()
        expenses.update(expense.copy(title = "Парковка исправлена"))
        assertEquals("Парковка исправлена", expenses.observeForVehicle(vehicleId).first().single().title)
        assertTrue(expenses.delete(vehicleId, expenseId))

        val serviceId = services.add(
            ServiceRecordEntity(vehicleId = vehicleId, title = "Осмотр", date = LocalDate.parse("2026-02-01"), mileageKm = 0),
        )
        val service = services.observeForVehicle(vehicleId).first().single()
        services.update(service.serviceRecord.copy(title = "Проверка"))
        assertEquals("Проверка", services.observeForVehicle(vehicleId).first().single().serviceRecord.title)
        assertTrue(services.delete(vehicleId, serviceId))

        val reminderId = reminders.add(
            ReminderEntity(vehicleId = vehicleId, title = "Страховка", dueDate = LocalDate.parse("2026-12-31")),
        )
        assertTrue(reminders.complete(vehicleId, reminderId))
        assertEquals(ReminderEntity.COMPLETED, reminders.observeForVehicle(vehicleId).first().single().status)
        assertTrue(reminders.delete(vehicleId, reminderId))

        val documentId = documents.add(
            VehicleDocumentEntity(vehicleId = vehicleId, title = "СТС", documentType = "REGISTRATION"),
        )
        val document = documents.observeForVehicle(vehicleId).first().single()
        documents.update(document.copy(title = "Свидетельство"))
        assertEquals("Свидетельство", documents.observeForVehicle(vehicleId).first().single().title)
        assertTrue(documents.delete(vehicleId, documentId))

        assertFalse(fuels.delete(otherVehicleId, fuelId))
        assertTrue(vehicles.getVehicle(otherVehicleId) != null)
    }

    @Test
    fun servicePartsReminderAndPhotosAreAtomicAndStayOutOfExpenseTotals() = runBlocking {
        val vehicles = VehicleRepository(database, fileStore)
        val service = ServiceRecordRepository(database, fileStore)
        val expenses = ExpenseRepository(database, fileStore)
        val carId = vehicles.addVehicle(vehicle())
        val photo = stagedFile("services")
        val parts = listOf(
            ServicePartEntity(serviceRecordId = 0, name = "Фильтр", quantity = 2, unitPriceKopecks = 1_500),
            ServicePartEntity(serviceRecordId = 0, name = "Масло", quantity = 4, unitPriceKopecks = 2_000),
        )
        val reminder = ReminderEntity(vehicleId = carId, title = "Следующее ТО", dueDate = LocalDate.parse("2027-01-01"), dueMileageKm = 10_000)
        val record = ServiceRecordEntity(
            vehicleId = carId, title = "Замена масла", serviceType = "Замена масла", date = LocalDate.parse("2026-01-01"),
            mileageKm = 1_000, laborCostKopecks = 5_000, totalCostManual = false,
        )
        val id = service.add(record, listOf(photo), parts, reminder)
        var details = requireNotNull(service.getDetails(carId, id))
        assertEquals(16_000L, details.serviceRecord.costKopecks)
        assertEquals(2, details.parts.size)
        assertTrue(file(photo).exists())
        assertEquals(1, database.reminderDao().observeForVehicle(carId).first().count { it.sourceServiceRecordId == id })
        assertEquals(0L, expenses.getTotalSpending(carId, LocalDate.parse("2026-01-01"), LocalDate.parse("2027-01-01")))

        val secondId = service.add(record.copy(id = 0, title = "Та же фотография", date = LocalDate.parse("2026-01-02"), mileageKm = 1_100), listOf(photo))

        val editedParts = listOf(parts.first().copy(quantity = 3), parts.last())
        service.update(details.serviceRecord.copy(title = "Замена комплекта"), editedParts, reminder)
        assertEquals(1, database.reminderDao().observeForVehicle(carId).first().count { it.sourceServiceRecordId == id })
        details = requireNotNull(service.getDetails(carId, id))
        assertEquals("Замена комплекта", details.serviceRecord.title)
        service.update(details.serviceRecord.copy(costKopecks = 25_000, totalCostManual = true), parts = null)
        details = requireNotNull(service.getDetails(carId, id))
        assertEquals(25_000L, details.serviceRecord.costKopecks)
        assertEquals(2, details.parts.size) // простой режим не удаляет уже сохранённые позиции
        assertEquals(0L, expenses.getTotalSpending(carId, LocalDate.parse("2026-01-01"), LocalDate.parse("2027-01-01")))
        service.update(details.serviceRecord.copy(costKopecks = null, totalCostManual = false), editedParts)
        details = requireNotNull(service.getDetails(carId, id))
        assertEquals(17_500L, details.serviceRecord.costKopecks)
        assertEquals(0L, expenses.getTotalSpending(carId, LocalDate.parse("2026-01-01"), LocalDate.parse("2027-01-01")))
        val reminderRepository = ReminderRepository(database)
        val linked = database.reminderDao().observeForVehicle(carId).first().single { it.sourceServiceRecordId == id }
        assertTrue(reminderRepository.complete(carId, linked.id))
        service.update(details.serviceRecord, editedParts, reminder)
        assertEquals(ReminderEntity.COMPLETED, database.reminderDao().observeForVehicle(carId).first().single { it.sourceServiceRecordId == id }.status)
        service.update(details.serviceRecord, editedParts, reminder.copy(dueDate = LocalDate.parse("2027-02-01")))
        assertEquals(ReminderEntity.PENDING, database.reminderDao().observeForVehicle(carId).first().single { it.sourceServiceRecordId == id }.status)
        assertTrue(service.delete(carId, id))
        assertTrue(database.reminderDao().observeForVehicle(carId).first().none { it.sourceServiceRecordId == id })
        assertTrue(file(photo).exists())
        assertTrue(service.delete(carId, secondId))
        assertFalse(file(photo).exists())
    }

    @Test
    fun serviceRepositoryRejectsInvalidRequiredValuesAndCrossVehicleChanges() = runBlocking {
        val vehicles = VehicleRepository(database, fileStore)
        val service = ServiceRecordRepository(database, fileStore)
        val owner = vehicles.addVehicle(vehicle())
        val other = vehicles.addVehicle(vehicle("Other"))
        val valid = ServiceRecordEntity(vehicleId = owner, title = "Проверка", date = LocalDate.now(), mileageKm = 0)

        assertThrows(RepositoryException.InvalidMileage::class.java) { runBlocking { service.add(valid.copy(mileageKm = null)) } }
        assertThrows(RepositoryException.InvalidServiceDate::class.java) { runBlocking { service.add(valid.copy(date = LocalDate.now().plusDays(1))) } }
        assertThrows(RepositoryException.InvalidAmount::class.java) { runBlocking { service.add(valid.copy(costKopecks = -1)) } }
        assertThrows(RepositoryException.InvalidServicePart::class.java) {
            runBlocking { service.add(valid, parts = listOf(ServicePartEntity(serviceRecordId = 0, name = "Фильтр", quantity = 0, unitPriceKopecks = 100))) }
        }
        assertThrows(RepositoryException.VehicleNotFound::class.java) { runBlocking { service.add(valid.copy(vehicleId = Long.MAX_VALUE)) } }

        val recordId = service.add(valid)
        assertThrows(RepositoryException.RecordNotFound::class.java) { runBlocking { service.update(valid.copy(id = recordId, vehicleId = other, mileageKm = 0)) } }
        assertEquals(null, service.get(other, recordId))
    }

    @Test
    fun migrationFromVersionOnePreservesServiceRowsAndAddsNewColumns() {
        val helper = MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            AutoCareDatabase::class.java,
            emptyList(),
        )
        val dbName = "service_migration_test.db"
        helper.createDatabase(dbName, 1).use { old ->
            old.execSQL("INSERT INTO vehicles (id, brand, model, fuelType, currentMileageKm, createdAt, updatedAt) VALUES (1, 'A', 'B', 'Бензин', 100, 1, 1)")
            old.execSQL("INSERT INTO service_records (id, vehicleId, title, date, mileageKm, costKopecks, createdAt, updatedAt) VALUES (1, 1, 'ТО', '2026-01-01', 100, 50000, 1, 1)")
        }
        helper.runMigrationsAndValidate(dbName, 2, true, MIGRATION_1_2).use { migrated ->
            val cursor = migrated.query("SELECT title, serviceType, totalCostManual FROM service_records WHERE id = 1")
            cursor.use {
                assertTrue(it.moveToFirst())
                assertEquals("ТО", it.getString(0))
                assertEquals("Другое", it.getString(1))
                assertEquals(1, it.getInt(2))
            }
            val tables = migrated.query("SELECT name FROM sqlite_master WHERE type='table'")
            tables.use { result ->
                val names = mutableSetOf<String>()
                while (result.moveToNext()) names += result.getString(0)
                assertTrue(names.contains("service_parts"))
            }
        }
    }

    @Test
    fun foreignKeysRejectRecordsForUnknownVehicle() {
        runBlocking {
            assertThrows(SQLiteConstraintException::class.java) {
                runBlocking {
                    database.fuelRecordDao().insert(fuel(987_654, "2026-01-01", 0, 1_000, 10_000))
                }
            }
        }
    }

    @Test
    fun mileageChecksPreventNegativeSequenceBreakAndSilentDecrease() = runBlocking {
        val vehicles = VehicleRepository(database, fileStore)
        val fuels = FuelRecordRepository(database)
        val services = ServiceRecordRepository(database, fileStore)
        val vehicleId = vehicles.addVehicle(vehicle(mileage = 500))

        fuels.add(fuel(vehicleId, "2026-01-01", 1_000, 1_000, 20_000))
        services.add(
            ServiceRecordEntity(vehicleId = vehicleId, title = "ТО", date = LocalDate.parse("2026-03-01"), mileageKm = 2_000),
        )

        assertThrows(RepositoryException.MileageSequenceMismatch::class.java) {
            runBlocking { fuels.add(fuel(vehicleId, "2026-02-01", 3_000, 1_000, 20_000)) }
        }
        assertThrows(RepositoryException.MileageDecreaseNeedsConfirmation::class.java) {
            runBlocking { vehicles.updateCurrentMileage(vehicleId, 1_500) }
        }
        assertThrows(RepositoryException.MileageSequenceMismatch::class.java) {
            runBlocking { vehicles.updateCurrentMileage(vehicleId, 1_500, confirmDecrease = true) }
        }
        assertThrows(RepositoryException.InvalidMileage::class.java) {
            runBlocking { fuels.add(fuel(vehicleId, "2026-04-01", -1, 1_000, 20_000)) }
        }

        val unrecordedVehicle = vehicles.addVehicle(vehicle("Без записей", mileage = 5_000))
        assertThrows(RepositoryException.MileageDecreaseNeedsConfirmation::class.java) {
            runBlocking { vehicles.updateCurrentMileage(unrecordedVehicle, 4_000) }
        }
        vehicles.updateCurrentMileage(unrecordedVehicle, 4_000, confirmDecrease = true)
        assertEquals(4_000L, vehicles.getVehicle(unrecordedVehicle)?.currentMileageKm)
    }

    @Test
    fun fuelOdometerConfirmationOnlyAdvancesAndUpdatesServiceReminderState() = runBlocking {
        val vehicles = VehicleRepository(database, fileStore)
        val fuels = FuelRecordRepository(database)
        val reminders = ReminderRepository(database)
        val vehicleId = vehicles.addVehicle(vehicle(mileage = 1_000))
        val otherVehicle = vehicles.addVehicle(vehicle(mileage = 500))
        reminders.add(ReminderEntity(vehicleId = vehicleId, title = "ТО", dueMileageKm = 2_500))

        val savedId = fuels.add(fuel(vehicleId, "2026-01-02", 1_600, 1_000, 20_000))
        assertTrue(fuels.shouldOfferOdometerUpdate(vehicleId, 1_600))
        assertEquals(1_000L, vehicles.getVehicle(vehicleId)?.currentMileageKm)
        assertEquals(1_500L, reminders.observeWithOverdueState(vehicleId).first().single().remainingMileageKm)
        assertFalse(fuels.confirmOdometerUpdate(otherVehicle, savedId, 1_600))
        assertFalse(fuels.confirmOdometerUpdate(vehicleId, savedId, 1_700))

        assertTrue(fuels.confirmOdometerUpdate(vehicleId, savedId, 1_600))
        val soon = reminders.observeWithOverdueState(vehicleId).first().single()
        assertEquals(900L, soon.remainingMileageKm)
        assertEquals(ReminderDisplayStatus.SOON, soon.displayStatus)
        assertFalse(fuels.confirmOdometerUpdate(vehicleId, savedId, 1_600))

        val olderId = fuels.add(fuel(vehicleId, "2026-01-01", 1_200, 1_000, 20_000))
        assertFalse(fuels.shouldOfferOdometerUpdate(vehicleId, 1_200))
        assertFalse(fuels.confirmOdometerUpdate(vehicleId, olderId, 1_200))
        assertEquals(1_600L, vehicles.getVehicle(vehicleId)?.currentMileageKm)

        vehicles.updateCurrentMileage(vehicleId, 2_600)
        assertFalse(fuels.confirmOdometerUpdate(vehicleId, savedId, 1_600))
        val due = reminders.observeWithOverdueState(vehicleId).first().single()
        assertEquals(0L, due.remainingMileageKm)
        assertEquals(ReminderDisplayStatus.OVERDUE, due.displayStatus)
        assertEquals(2_600L, vehicles.getVehicle(vehicleId)?.currentMileageKm)
    }

    @Test
    fun moneyDateConversionAndAutomaticReminderOverdueAreStable() {
        assertEquals(12_345L, FuelCostCalculator.totalCostKopecks(1_000, 12_345))
        assertEquals(1L, FuelCostCalculator.totalCostKopecks(1, 500))
        assertEquals(0L, FuelCostCalculator.totalCostKopecks(1, 499))

        val converter = DateConverters()
        val date = LocalDate.parse("2024-02-29")
        assertEquals("2024-02-29", converter.fromLocalDate(date))
        assertEquals(date, converter.toLocalDate("2024-02-29"))

        val reminder = ReminderEntity(
            vehicleId = 1,
            title = "Замена масла",
            dueDate = LocalDate.parse("2026-04-01"),
            dueMileageKm = 10_000,
        )
        assertTrue(reminder.isOverdue(LocalDate.parse("2026-04-02"), 9_000))
        assertTrue(reminder.isOverdue(LocalDate.parse("2026-03-31"), 10_000))
        assertFalse(reminder.isOverdue(LocalDate.parse("2026-03-31"), 9_999))
        assertFalse(reminder.copy(status = ReminderEntity.COMPLETED).isOverdue(LocalDate.parse("2027-01-01"), 20_000))
    }

    @Test
    fun negativeAmountsAreRejectedAndQueriesAreIndexedByVehicleAndPeriod() = runBlocking {
        val vehicles = VehicleRepository(database, fileStore)
        val expenses = ExpenseRepository(database, fileStore)
        val vehicleId = vehicles.addVehicle(vehicle())

        assertThrows(RepositoryException.InvalidAmount::class.java) {
            runBlocking {
                expenses.add(
                    ExpenseEntity(
                        vehicleId = vehicleId,
                        category = "PARKING",
                        title = "Неверная сумма",
                        amountKopecks = -1,
                        date = LocalDate.now(),
                    ),
                )
            }
        }
        val cursor = database.openHelper.readableDatabase.query(
            "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'expenses'",
        )
        val indexes = mutableSetOf<String>()
        cursor.use {
            while (it.moveToNext()) indexes.add(it.getString(0))
        }
        assertTrue(indexes.contains("index_expenses_vehicleId_date"))
        assertTrue(indexes.contains("index_expenses_vehicleId_category_date"))
    }

    private suspend fun stagedFile(directory: String): String =
        fileStore.copyFrom(ByteArrayInputStream(byteArrayOf(1, 2, 3)), directory, "jpg")

    private fun file(relativePath: String): File = File(app.filesDir, relativePath)

    private fun vehicle(
        brand: String = "Марка",
        mileage: Long = 0,
        imagePath: String? = null,
    ) = VehicleEntity(
        brand = brand,
        model = "Модель",
        fuelType = "GASOLINE_95",
        currentMileageKm = mileage,
        imagePath = imagePath,
    )

    private fun fuel(
        vehicleId: Long,
        date: String,
        mileageKm: Long,
        fuelVolumeMl: Long,
        pricePerLiterKopecks: Long,
    ) = FuelRecordEntity(
        vehicleId = vehicleId,
        date = LocalDate.parse(date),
        mileageKm = mileageKm,
        fuelVolumeMl = fuelVolumeMl,
        pricePerLiterKopecks = pricePerLiterKopecks,
        totalCostKopecks = 0,
        isFullTank = true,
        fuelType = "АИ-95",
    )
}
