package com.example.autocare.data.repository

import androidx.room.withTransaction
import com.example.autocare.data.files.MediaFileStore
import com.example.autocare.data.local.AutoCareDatabase
import com.example.autocare.data.local.entity.ReminderEntity
import com.example.autocare.data.local.entity.ServicePartEntity
import com.example.autocare.data.local.entity.ServicePhotoEntity
import com.example.autocare.data.local.entity.ServiceRecordEntity
import com.example.autocare.data.local.entity.ServiceRecordWithPhotos
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

class ServiceRecordRepository(private val database: AutoCareDatabase, mediaFileStore: MediaFileStore) {
    private val dao = database.serviceRecordDao()
    private val photoDao = database.servicePhotoDao()
    private val partDao = database.servicePartDao()
    private val reminderDao = database.reminderDao()
    private val vehicles = database.vehicleDao()
    private val cleanup = MediaFileCleanup(mediaFileStore, database.mediaPathDao())
    private val sequence = MileageSequenceValidator(database.fuelRecordDao(), dao)

    fun observeForVehicle(vehicleId: Long): Flow<List<ServiceRecordWithPhotos>> = dao.observeForVehicle(vehicleId)

    suspend fun get(vehicleId: Long, recordId: Long): ServiceRecordEntity? = dao.getById(vehicleId, recordId)

    suspend fun getDetails(vehicleId: Long, recordId: Long): ServiceRecordWithPhotos? =
        observeForVehicle(vehicleId).first().firstOrNull { it.serviceRecord.id == recordId }

    suspend fun getReminder(vehicleId: Long, recordId: Long): ReminderEntity? {
        requireOwnedRecord(vehicleId, recordId)
        return reminderDao.getForService(vehicleId, recordId)
    }

    suspend fun add(
        record: ServiceRecordEntity,
        stagedPhotoPaths: List<String> = emptyList(),
        parts: List<ServicePartEntity> = emptyList(),
        reminder: ReminderEntity? = null,
        completedReminderId: Long? = null,
    ): Long = database.withStagedFiles(cleanup, stagedPhotoPaths) {
        validate(record, parts, reminder)
        val vehicle = vehicles.getById(record.vehicleId) ?: throw RepositoryException.VehicleNotFound
        val completedReminder = completedReminderId?.let { reminderId ->
            reminderDao.getById(record.vehicleId, reminderId)?.takeIf { it.status == ReminderEntity.PENDING }
                ?: throw RepositoryException.ServiceReminderNotPending
        }
        sequence.validate(record.vehicleId, record.date, requireNotNull(record.mileageKm))
        val total = ServicePartCostCalculator.totalCostKopecks(record.laborCostKopecks, ServicePartCostCalculator.totalPartsCostKopecks(parts), record.costKopecks.takeIf { record.totalCostManual })
        val recordId = dao.insert(record.copy(id = 0, costKopecks = total))
        if (parts.isNotEmpty()) partDao.insertAll(parts.map { it.copy(id = 0, serviceRecordId = recordId) })
        if (stagedPhotoPaths.isNotEmpty()) photoDao.insertAll(stagedPhotoPaths.map { ServicePhotoEntity(serviceRecordId = recordId, filePath = it) })
        saveLinkedReminder(record.vehicleId, recordId, reminder)
        if (completedReminder != null) {
            check(reminderDao.update(completedReminder.copy(
                status = ReminderEntity.COMPLETED,
                updatedAt = System.currentTimeMillis(),
            )) == 1)
        }
        record.mileageKm?.let { mileage ->
            if (mileage > vehicle.currentMileageKm) vehicles.update(vehicle.copy(currentMileageKm = mileage, updatedAt = System.currentTimeMillis()))
        }
        recordId
    }

    suspend fun update(
        record: ServiceRecordEntity,
        parts: List<ServicePartEntity>? = null,
        reminder: ReminderEntity? = null,
        updateReminder: Boolean = false,
        stagedPhotoPaths: List<String> = emptyList(),
        preserveCost: Boolean = false,
    ) = database.withStagedFiles(cleanup, stagedPhotoPaths) {
        database.withTransaction {
            val existing = dao.getById(record.vehicleId, record.id) ?: throw RepositoryException.RecordNotFound
            val vehicle = vehicles.getById(record.vehicleId) ?: throw RepositoryException.VehicleNotFound
            validate(record, parts.orEmpty(), reminder, allowMissingMileage = existing.mileageKm == null)
            val mileage = record.mileageKm
            if (mileage != null && (mileage != existing.mileageKm || record.date != existing.date)) {
                sequence.validate(record.vehicleId, record.date, mileage, excludedServiceRecordId = record.id)
            }
            val updated = if (preserveCost) {
                record.copy(
                    costKopecks = existing.costKopecks,
                    laborCostKopecks = existing.laborCostKopecks,
                    totalCostManual = existing.totalCostManual,
                )
            } else {
                val effectiveParts = parts ?: partDao.getForRecord(record.id)
                record.copy(costKopecks = ServicePartCostCalculator.totalCostKopecks(
                    record.laborCostKopecks,
                    ServicePartCostCalculator.totalPartsCostKopecks(effectiveParts),
                    record.costKopecks.takeIf { record.totalCostManual },
                ))
            }
            check(dao.update(updated.copy(updatedAt = System.currentTimeMillis())) == 1)
            if (parts != null) {
                partDao.deleteForRecord(record.id)
                if (parts.isNotEmpty()) partDao.insertAll(parts.map { it.copy(id = 0, serviceRecordId = record.id) })
            }
            if (stagedPhotoPaths.isNotEmpty()) photoDao.insertAll(stagedPhotoPaths.map { ServicePhotoEntity(serviceRecordId = record.id, filePath = it) })
            if (updateReminder) saveLinkedReminder(record.vehicleId, record.id, reminder)
            if (mileage != null && mileage > vehicle.currentMileageKm) {
                vehicles.update(vehicle.copy(currentMileageKm = mileage, updatedAt = System.currentTimeMillis()))
            }
            check(existing.vehicleId == record.vehicleId)
        }
    }

    suspend fun addPhotos(vehicleId: Long, recordId: Long, stagedPaths: List<String>) {
        if (stagedPaths.isEmpty()) return
        database.withStagedFiles(cleanup, stagedPaths) {
            requireOwnedRecord(vehicleId, recordId)
            photoDao.insertAll(stagedPaths.map { ServicePhotoEntity(serviceRecordId = recordId, filePath = it) })
        }
    }

    suspend fun discardStagedPhoto(path: String) = database.withTransaction {
        cleanup.rollbackStaged(listOf(path))
    }

    suspend fun removePhoto(vehicleId: Long, recordId: Long, photoId: Long): Boolean {
        var path: String? = null
        val removed = database.withTransaction {
            requireOwnedRecord(vehicleId, recordId)
            path = photoDao.getForRecord(recordId).firstOrNull { it.id == photoId }?.filePath ?: return@withTransaction false
            photoDao.deletePhoto(recordId, photoId) == 1
        }
        if (removed) path?.let { cleanup.afterCommit(listOf(it)) }
        return removed
    }

    suspend fun delete(vehicleId: Long, recordId: Long): Boolean {
        lateinit var paths: List<String>
        val deleted = database.withTransaction {
            if (dao.getById(vehicleId, recordId) == null) return@withTransaction false
            paths = photoDao.getPathsForRecord(recordId)
            reminderDao.deleteForService(vehicleId, recordId)
            dao.deleteById(vehicleId, recordId) == 1
        }
        if (deleted) cleanup.afterCommit(paths)
        return deleted
    }

    private suspend fun requireOwnedRecord(vehicleId: Long, recordId: Long) {
        if (dao.getById(vehicleId, recordId) == null) throw RepositoryException.RecordNotFound
    }

    private suspend fun saveLinkedReminder(vehicleId: Long, serviceRecordId: Long, reminder: ReminderEntity?) {
        val current = reminderDao.getForService(vehicleId, serviceRecordId)
        if (reminder == null) {
            if (current != null) reminderDao.deleteById(vehicleId, current.id)
            return
        }
        val scheduleChanged = current != null &&
            (current.title != reminder.title || current.dueDate != reminder.dueDate || current.dueMileageKm != reminder.dueMileageKm)
        val status = if (current == null || scheduleChanged) ReminderEntity.PENDING else current.status
        val linked = reminder.copy(vehicleId = vehicleId, sourceServiceRecordId = serviceRecordId, status = status)
        if (current == null) reminderDao.insert(linked.copy(id = 0)) else reminderDao.update(linked.copy(id = current.id, updatedAt = System.currentTimeMillis()))
    }

    private fun validate(
        record: ServiceRecordEntity,
        parts: List<ServicePartEntity>,
        reminder: ReminderEntity?,
        allowMissingMileage: Boolean = false,
    ) {
        if (record.serviceType.isBlank()) throw RepositoryException.InvalidServiceType
        val mileage = record.mileageKm
        if (mileage?.let { it < 0L } ?: !allowMissingMileage) {
            throw RepositoryException.InvalidMileage
        }
        if (record.date.isAfter(LocalDate.now())) throw RepositoryException.InvalidServiceDate
        if (record.costKopecks != null && record.costKopecks < 0 || record.laborCostKopecks != null && record.laborCostKopecks < 0) throw RepositoryException.InvalidAmount
        parts.forEach {
            if (it.name.isBlank()) throw RepositoryException.InvalidServicePart
            if (it.quantity <= 0) throw RepositoryException.InvalidServicePart
            if (it.unitPriceKopecks < 0) throw RepositoryException.InvalidAmount
        }
        if (reminder != null) {
            if (reminder.title.isBlank() || reminder.dueDate == null && reminder.dueMileageKm == null) throw RepositoryException.InvalidReminder
            if (reminder.dueMileageKm != null &&
                (reminder.dueMileageKm < 0 || mileage != null && reminder.dueMileageKm < mileage)
            ) throw RepositoryException.InvalidReminder
            if (reminder.dueDate != null && reminder.dueDate.isBefore(record.date)) throw RepositoryException.InvalidReminder
        }
    }

    companion object {
        val SERVICE_TYPES = listOf(
            "Замена масла", "Замена масляного фильтра", "Замена воздушного фильтра", "Замена салонного фильтра",
            "Замена топливного фильтра", "Замена тормозных колодок", "Замена тормозных дисков", "Замена шин",
            "Ремонт двигателя", "Ремонт ходовой", "Ремонт тормозной системы", "Ремонт электрики",
            "Диагностика", "Плановое ТО", "Другое",
        )
    }
}
