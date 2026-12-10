package com.example.autocare.data.repository

import androidx.room.withTransaction
import com.example.autocare.data.files.MediaFileStore
import com.example.autocare.data.local.AutoCareDatabase
import com.example.autocare.data.local.entity.VehicleEntity
import com.example.autocare.data.model.VehicleRegistrationNumber
import kotlinx.coroutines.flow.Flow

class VehicleRepository(
    private val database: AutoCareDatabase,
    mediaFileStore: MediaFileStore,
) {
    private val vehicleDao = database.vehicleDao()
    private val cleanup = MediaFileCleanup(mediaFileStore, database.mediaPathDao())
    private val mileageValidator = MileageSequenceValidator(database.fuelRecordDao(), database.serviceRecordDao())

    fun observeVehicles(): Flow<List<VehicleEntity>> = vehicleDao.observeAll()

    fun observeVehicle(vehicleId: Long): Flow<VehicleEntity?> = vehicleDao.observeById(vehicleId)

    suspend fun getVehicle(vehicleId: Long): VehicleEntity? = vehicleDao.getById(vehicleId)

    suspend fun addVehicle(vehicle: VehicleEntity, stagedFiles: Collection<String> = emptyList()): Long {
        validateRegistration(vehicle.registrationNumber)
        return database.withStagedFiles(cleanup, stagedFiles) {
            if (vehicle.currentMileageKm < 0) throw RepositoryException.InvalidMileage
            vehicleDao.insert(vehicle.copy(id = 0))
        }
    }

    suspend fun updateVehicle(
        vehicle: VehicleEntity,
        confirmMileageDecrease: Boolean = false,
        stagedFiles: Collection<String> = emptyList(),
    ) {
        var oldImagePath: String? = null
        database.withStagedFiles(cleanup, stagedFiles) {
            if (vehicle.currentMileageKm < 0) throw RepositoryException.InvalidMileage
            val old = vehicleDao.getById(vehicle.id) ?: throw RepositoryException.VehicleNotFound
            if (vehicle.registrationNumber != old.registrationNumber) validateRegistration(vehicle.registrationNumber)
            if (vehicle.currentMileageKm < old.currentMileageKm && !confirmMileageDecrease) {
                throw RepositoryException.MileageDecreaseNeedsConfirmation
            }
            if (vehicle.currentMileageKm < old.currentMileageKm) {
                val highestRecorded = mileageValidator.highestRecordedMileage(vehicle.id)
                if (highestRecorded != null && highestRecorded > vehicle.currentMileageKm) {
                    throw RepositoryException.MileageSequenceMismatch
                }
            }
            oldImagePath = old.imagePath.takeIf { it != vehicle.imagePath }
            check(vehicleDao.update(vehicle.copy(updatedAt = System.currentTimeMillis())) == 1)
        }
        oldImagePath?.let { cleanup.afterCommit(listOf(it)) }
    }

    suspend fun advanceMileage(vehicleId: Long, mileageKm: Long) = database.withTransaction {
        val vehicle = vehicleDao.getById(vehicleId) ?: throw RepositoryException.VehicleNotFound
        if (mileageKm < vehicle.currentMileageKm) throw RepositoryException.InvalidMileage
        vehicleDao.advanceMileage(vehicleId, mileageKm, System.currentTimeMillis())
    }

    private fun validateRegistration(value: String?) {
        if (value != null && value.isNotBlank() && !VehicleRegistrationNumber.isValidRussian(value)) {
            throw RepositoryException.InvalidRegistrationNumber
        }
    }

    suspend fun updateCurrentMileage(
        vehicleId: Long,
        newMileageKm: Long,
        confirmDecrease: Boolean = false,
    ) {
        if (newMileageKm < 0) throw RepositoryException.InvalidMileage
        database.withTransaction {
            val old = vehicleDao.getById(vehicleId) ?: throw RepositoryException.VehicleNotFound
            if (newMileageKm < old.currentMileageKm && !confirmDecrease) {
                throw RepositoryException.MileageDecreaseNeedsConfirmation
            }
            val highestRecorded = mileageValidator.highestRecordedMileage(vehicleId)
            if (highestRecorded != null && highestRecorded > newMileageKm) {
                throw RepositoryException.MileageSequenceMismatch
            }
            check(vehicleDao.update(old.copy(currentMileageKm = newMileageKm, updatedAt = System.currentTimeMillis())) == 1)
        }
    }

    suspend fun deleteVehicle(vehicleId: Long): Boolean {
        lateinit var deletedPaths: List<String>
        val deleted = database.withTransaction {
            if (!vehicleDao.exists(vehicleId)) return@withTransaction false
            deletedPaths = database.mediaPathDao().getForVehicle(vehicleId)
            vehicleDao.deleteById(vehicleId) == 1
        }
        if (deleted) cleanup.afterCommit(deletedPaths)
        return deleted
    }
}
