package com.example.autocare.data.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.autocare.SelectedVehicleRepository
import com.example.autocare.data.files.InternalMediaFileStore
import com.example.autocare.data.local.AutoCareDatabaseProvider
import com.example.autocare.data.local.entity.VehicleEntity
import com.example.autocare.data.repository.VehicleRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale

class VehicleViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AutoCareDatabaseProvider.get(application)
    private val repository = VehicleRepository(database, InternalMediaFileStore(application))
    private val mediaStore = InternalMediaFileStore(application)
    private val selection = SelectedVehicleRepository(application, database.vehicleDao())

    val vehicles: StateFlow<List<VehicleEntity>> = repository.observeVehicles()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val selectedVehicleId: StateFlow<Long?> = selection.selectedVehicleId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val selectedVehicle: StateFlow<VehicleEntity?> = combine(vehicles, selectedVehicleId) { all, selectedId ->
        all.firstOrNull { it.id == selectedId } ?: all.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            combine(vehicles, selectedVehicleId) { all, selectedId -> all to selectedId }
                .collectLatest { (all, selectedId) ->
                    if (all.isNotEmpty() && all.none { it.id == selectedId }) selection.select(all.first().id)
                }
        }
    }

    fun selectVehicle(vehicleId: Long) {
        viewModelScope.launch { selection.select(vehicleId) }
    }

    suspend fun importVehiclePhoto(uri: Uri): String {
        val resolver = getApplication<Application>().contentResolver
        val input = requireNotNull(resolver.openInputStream(uri)) { "Не удалось открыть фотографию" }
        val extension = resolver.getType(uri)?.substringAfterLast('/')?.lowercase(Locale.ROOT)
            ?.takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "jpg"
        return mediaStore.copyImageFrom(input, "vehicles", extension)
    }

    suspend fun discardStagedVehiclePhoto(relativePath: String) = mediaStore.delete(relativePath)

    suspend fun addVehicle(vehicle: VehicleEntity, stagedFiles: Collection<String> = emptyList()): Long {
        val id = repository.addVehicle(vehicle, stagedFiles)
        if (selectedVehicleId.value?.let { database.vehicleDao().exists(it) } != true) selection.select(id)
        return id
    }

    suspend fun updateVehicle(
        vehicle: VehicleEntity,
        confirmMileageDecrease: Boolean = false,
        stagedFiles: Collection<String> = emptyList(),
    ) {
        repository.updateVehicle(vehicle, confirmMileageDecrease, stagedFiles)
        com.example.autocare.data.work.ReminderNotificationWorker.checkNow(getApplication(), vehicle.id)
    }

    suspend fun advanceMileage(vehicleId: Long, mileageKm: Long) {
        repository.advanceMileage(vehicleId, mileageKm)
        com.example.autocare.data.work.ReminderNotificationWorker.checkNow(getApplication(), vehicleId)
    }

    suspend fun deleteVehicle(vehicleId: Long): Boolean {
        val deleted = repository.deleteVehicle(vehicleId)
        if (deleted && selectedVehicleId.value == vehicleId) {
            val next = vehicles.value.firstOrNull { it.id != vehicleId }
            if (next == null) selection.clearIfSelected(vehicleId) else selection.select(next.id)
        }
        return deleted
    }
}
