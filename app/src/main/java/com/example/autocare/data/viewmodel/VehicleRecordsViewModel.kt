package com.example.autocare.data.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.autocare.SelectedVehicleRepository
import com.example.autocare.data.files.InternalMediaFileStore
import com.example.autocare.data.local.AutoCareDatabaseProvider
import com.example.autocare.data.local.entity.ExpenseEntity
import com.example.autocare.data.local.entity.FuelRecordEntity
import com.example.autocare.data.local.entity.ReminderEntity
import com.example.autocare.data.local.entity.ServiceRecordWithPhotos
import com.example.autocare.data.local.entity.ServicePartEntity
import com.example.autocare.data.local.entity.VehicleDocumentEntity
import com.example.autocare.data.repository.ExpenseRepository
import com.example.autocare.data.repository.FuelRecordRepository
import com.example.autocare.data.repository.ReminderRepository
import com.example.autocare.data.repository.ReminderWithState
import com.example.autocare.data.repository.ServiceRecordRepository
import com.example.autocare.data.repository.StatisticsRepository
import kotlinx.coroutines.flow.map
import com.example.autocare.data.files.MediaFileStore
import com.example.autocare.data.local.entity.ServiceRecordEntity
import com.example.autocare.data.repository.VehicleDocumentRepository
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import com.example.autocare.data.work.ReminderNotificationWorker

@OptIn(ExperimentalCoroutinesApi::class)
class VehicleRecordsViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AutoCareDatabaseProvider.get(application)
    private val selection = SelectedVehicleRepository(application, database.vehicleDao())
    private val files = InternalMediaFileStore(application)
    private val fuelRepository = FuelRecordRepository(database)
    private val statisticsRepository = StatisticsRepository(database)
    private val expenseRepository = ExpenseRepository(database, files)
    private val serviceRepository = ServiceRecordRepository(database, files)
    private val reminderRepository = ReminderRepository(database)
    private val documentRepository = VehicleDocumentRepository(database, files)

    private val selectedId = selection.selectedVehicleId

    val fuelRecords: StateFlow<List<FuelRecordEntity>> = selectedId.switchMapOrEmpty {
        fuelRepository.observeForVehicle(it)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val expenses: StateFlow<List<ExpenseEntity>> = selectedId.switchMapOrEmpty {
        expenseRepository.observeForVehicle(it)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val serviceRecords: StateFlow<List<ServiceRecordWithPhotos>> = selectedId.switchMapOrEmpty {
        serviceRepository.observeForVehicle(it)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val reminders: StateFlow<List<ReminderEntity>> = selectedId.switchMapOrEmpty {
        reminderRepository.observeForVehicle(it)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val remindersWithState: StateFlow<List<ReminderWithState>> = selectedId.switchMapOrEmpty {
        observeRemindersWithState(it)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun observeRemindersWithState(vehicleId: Long): Flow<List<ReminderWithState>> =
        reminderRepository.observeWithOverdueState(vehicleId)

    val documents: StateFlow<List<VehicleDocumentEntity>> = selectedId.switchMapOrEmpty {
        documentRepository.observeForVehicle(it)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun observeTotalSpending(fromDate: LocalDate, throughDate: LocalDate): Flow<Long> =
        selectedId.flatMapLatest { id ->
            if (id == null) flowOf(0L) else statisticsRepository.observe(id).map { it.during(fromDate, throughDate).totalCost }
        }

    fun observeExpenses(vehicleId: Long) = expenseRepository.observeForVehicle(vehicleId)

    suspend fun getExpense(vehicleId: Long, id: Long) = expenseRepository.get(vehicleId, id)

    suspend fun saveExpense(expense: ExpenseEntity, photo: android.net.Uri?) {
        val path = photo?.let { uri ->
            val resolver = getApplication<Application>().contentResolver
            val extension = android.webkit.MimeTypeMap.getSingleton()
                .getExtensionFromMimeType(resolver.getType(uri)) ?: "jpg"
            val input = requireNotNull(resolver.openInputStream(uri))
            files.copyImageFrom(input, "expenses", extension)
        }
        val record = expense.copy(imagePath = path ?: expense.imagePath)
        if (record.id == 0L) expenseRepository.add(record, listOfNotNull(path))
        else expenseRepository.update(record, listOfNotNull(path))
    }

    suspend fun deleteExpense(vehicleId: Long, id: Long) = expenseRepository.delete(vehicleId, id)

    suspend fun getFuelRecord(vehicleId: Long, id: Long) = database.fuelRecordDao().getById(vehicleId, id)

    suspend fun addFuelRecord(record: FuelRecordEntity): Long = fuelRepository.add(record)
    suspend fun updateFuelRecord(record: FuelRecordEntity) = fuelRepository.update(record)
    suspend fun deleteFuelRecord(vehicleId: Long, recordId: Long): Boolean = fuelRepository.delete(vehicleId, recordId)

    suspend fun shouldOfferFuelOdometerUpdate(vehicleId: Long, mileageKm: Long): Boolean =
        fuelRepository.shouldOfferOdometerUpdate(vehicleId, mileageKm)

    suspend fun confirmFuelOdometerUpdate(vehicleId: Long, recordId: Long, mileageKm: Long) {
        if (fuelRepository.confirmOdometerUpdate(vehicleId, recordId, mileageKm)) {
            ReminderNotificationWorker.checkNow(getApplication(), vehicleId)
        }
    }

    suspend fun addServiceRecord(
        record: ServiceRecordEntity,
        photos: List<String>,
        parts: List<ServicePartEntity>,
        reminder: ReminderEntity?,
        completedReminderId: Long? = null,
    ): Long = serviceRepository.add(record, photos, parts, reminder, completedReminderId)

    suspend fun updateServiceRecord(
        record: ServiceRecordEntity,
        parts: List<ServicePartEntity>?,
        reminder: ReminderEntity?,
        updateReminder: Boolean,
        photos: List<String> = emptyList(),
        preserveCost: Boolean = false,
    ) = serviceRepository.update(record, parts, reminder, updateReminder, photos, preserveCost)

    suspend fun getServiceRecord(vehicleId: Long, recordId: Long): ServiceRecordEntity? = serviceRepository.get(vehicleId, recordId)
    suspend fun getServiceDetails(vehicleId: Long, recordId: Long) = serviceRepository.getDetails(vehicleId, recordId)
    suspend fun getServiceReminder(vehicleId: Long, recordId: Long): ReminderEntity? = serviceRepository.getReminder(vehicleId, recordId)
    suspend fun addServicePhotos(vehicleId: Long, recordId: Long, paths: List<String>) = serviceRepository.addPhotos(vehicleId, recordId, paths)
    suspend fun removeServicePhoto(vehicleId: Long, recordId: Long, photoId: Long) = serviceRepository.removePhoto(vehicleId, recordId, photoId)
    suspend fun deleteServiceRecord(vehicleId: Long, recordId: Long) = serviceRepository.delete(vehicleId, recordId)
    suspend fun saveReminder(reminder: ReminderEntity) {
        if (reminder.id == 0L) reminderRepository.add(reminder) else reminderRepository.update(reminder)
        refreshReminderWorker(reminder.vehicleId)
        ReminderNotificationWorker.checkNow(getApplication(), reminder.vehicleId)
    }

    suspend fun completeReminder(vehicleId: Long, reminderId: Long) = reminderRepository.complete(vehicleId, reminderId)
    suspend fun deleteReminder(vehicleId: Long, reminderId: Long) {
        reminderRepository.delete(vehicleId, reminderId)
        refreshReminderWorker(vehicleId)
    }

    suspend fun refreshReminderWorker(vehicleId: Long) {
        val enabled = reminderRepository.observeForVehicle(vehicleId).first().any { it.status == ReminderEntity.PENDING && it.notificationEnabled }
        ReminderNotificationWorker.schedule(getApplication(), vehicleId, enabled)
    }
    suspend fun importServicePhoto(uri: android.net.Uri): String {
        val resolver = getApplication<Application>().contentResolver
        val input = requireNotNull(resolver.openInputStream(uri)) { "Не удалось открыть фотографию" }
        val extension = resolver.getType(uri)?.substringAfterLast('/')?.lowercase()
            ?.takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "jpg"
        return files.copyImageFrom(input, "services", extension)
    }
    suspend fun discardStagedServicePhoto(path: String) = serviceRepository.discardStagedPhoto(path)
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun <T> Flow<Long?>.switchMapOrEmpty(transform: (Long) -> Flow<T>): Flow<T> =
    flatMapLatest { id -> if (id == null) emptyFlow() else transform(id) }
