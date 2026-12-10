package com.example.autocare.data.repository

import androidx.room.withTransaction
import com.example.autocare.data.local.AutoCareDatabase
import com.example.autocare.data.local.entity.ReminderEntity
import com.example.autocare.data.local.entity.DocumentReminderEntity
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext

data class ReminderWithState(
    val reminder: ReminderEntity,
    val isOverdue: Boolean,
    val displayStatus: ReminderDisplayStatus,
    val remainingMileageKm: Long?,
    val daysUntilDue: Long?,
)

enum class ReminderDisplayStatus { UPCOMING, SOON, OVERDUE, COMPLETED }

internal const val SERVICE_SOON_DAYS = 30L
internal const val SERVICE_SOON_KM = 1_000L

class ReminderRepository(private val database: AutoCareDatabase) {
    private val dao = database.reminderDao()

    fun observeForVehicle(vehicleId: Long): Flow<List<ReminderEntity>> = dao.observeForVehicle(vehicleId)

    fun observeDocumentReminders(): Flow<List<DocumentReminderEntity>> = database.documentReminderDao().observeAll()

    suspend fun getDocumentReminder(documentId: Long): DocumentReminderEntity? = database.documentReminderDao().get(documentId)

    suspend fun saveDocumentReminder(reminder: DocumentReminderEntity) {
        val documentDao = database.documentReminderDao()
        val current = documentDao.get(reminder.documentId)
        if (current == null) documentDao.insert(reminder) else documentDao.update(reminder.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun removeDocumentReminder(documentId: Long) {
        database.documentReminderDao().delete(documentId)
    }

    fun observeWithOverdueState(vehicleId: Long): Flow<List<ReminderWithState>> =
        combine(
            dao.observeForVehicle(vehicleId),
            database.vehicleDao().observeById(vehicleId),
            currentDateFlow(),
        ) { reminders, vehicle, today ->
            val mileage = vehicle?.currentMileageKm
            reminders.map { reminder ->
                val remaining = if (reminder.status == ReminderEntity.PENDING && mileage != null) {
                    reminder.dueMileageKm?.let { (it - mileage).coerceAtLeast(0L) }
                } else null
                ReminderWithState(
                    reminder, reminder.isOverdue(today, mileage), reminder.displayStatus(today, mileage), remaining,
                    reminder.dueDate?.let { ChronoUnit.DAYS.between(today, it) },
                )
            }
        }

    suspend fun add(reminder: ReminderEntity): Long {
        validate(reminder)
        return database.withTransaction {
            if (!database.vehicleDao().exists(reminder.vehicleId)) throw RepositoryException.VehicleNotFound
            dao.insert(reminder.copy(id = 0, status = ReminderEntity.PENDING))
        }
    }

    suspend fun update(reminder: ReminderEntity) {
        validate(reminder)
        require(reminder.status in setOf(ReminderEntity.PENDING, ReminderEntity.COMPLETED)) {
            "Reminder status must be PENDING or COMPLETED"
        }
        database.withTransaction {
            if (dao.getById(reminder.vehicleId, reminder.id) == null) throw RepositoryException.RecordNotFound
            check(dao.update(reminder.copy(updatedAt = System.currentTimeMillis())) == 1)
        }
    }

    suspend fun complete(vehicleId: Long, reminderId: Long): Boolean = database.withTransaction {
        val reminder = dao.getById(vehicleId, reminderId) ?: return@withTransaction false
        dao.update(reminder.copy(status = ReminderEntity.COMPLETED, updatedAt = System.currentTimeMillis())) == 1
    }

    suspend fun delete(vehicleId: Long, reminderId: Long): Boolean = dao.deleteById(vehicleId, reminderId) == 1

    private fun validate(reminder: ReminderEntity) {
        if (reminder.dueDate == null && reminder.dueMileageKm == null) {
            throw RepositoryException.InvalidReminder
        }
        if (reminder.dueMileageKm != null && reminder.dueMileageKm < 0) {
            throw RepositoryException.InvalidMileage
        }
    }
}

private fun currentDateFlow(): Flow<LocalDate> = flow {
    var lastEmitted: LocalDate? = null
    while (coroutineContext.isActive) {
        val today = LocalDate.now()
        if (today != lastEmitted) {
            emit(today)
            lastEmitted = today
        }
        delay(60_000)
    }
}

fun ReminderEntity.isOverdue(today: LocalDate, currentMileageKm: Long?): Boolean {
    if (status != ReminderEntity.PENDING) return false
    val overdueByDate = dueDate?.isBefore(today) == true
    val overdueByMileage = dueMileageKm != null && currentMileageKm != null && currentMileageKm >= dueMileageKm
    return overdueByDate || overdueByMileage
}

fun ReminderEntity.displayStatus(today: LocalDate, currentMileageKm: Long?): ReminderDisplayStatus {
    if (status == ReminderEntity.COMPLETED) return ReminderDisplayStatus.COMPLETED
    if (isOverdue(today, currentMileageKm)) return ReminderDisplayStatus.OVERDUE
    val soonByDate = dueDate?.let { !it.isBefore(today) && !it.isAfter(today.plusDays(SERVICE_SOON_DAYS)) } == true
    val soonByMileage = dueMileageKm?.let { due -> currentMileageKm != null && due >= currentMileageKm && due - currentMileageKm <= SERVICE_SOON_KM } == true
    return if (soonByDate || soonByMileage) ReminderDisplayStatus.SOON else ReminderDisplayStatus.UPCOMING
}
