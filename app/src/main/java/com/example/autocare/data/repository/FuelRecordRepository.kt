package com.example.autocare.data.repository

import androidx.room.withTransaction
import com.example.autocare.data.local.AutoCareDatabase
import com.example.autocare.data.local.entity.FuelRecordEntity
import com.example.autocare.data.model.VehicleFuelType
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

class FuelRecordRepository(private val database: AutoCareDatabase) {
    private val dao = database.fuelRecordDao()
    private val vehicles = database.vehicleDao()
    private val sequence = MileageSequenceValidator(dao, database.serviceRecordDao())
    fun observeForVehicle(vehicleId: Long): Flow<List<FuelRecordEntity>> = dao.observeForVehicle(vehicleId)

    suspend fun get(vehicleId: Long, recordId: Long): FuelRecordEntity? = dao.getById(vehicleId, recordId)

    suspend fun add(record: FuelRecordEntity): Long {
        validate(record)
        val amount = FuelCostCalculator.totalCostKopecks(record.fuelVolumeMl, record.pricePerLiterKopecks)
        return database.withTransaction {
            val vehicle = vehicles.getById(record.vehicleId) ?: throw RepositoryException.VehicleNotFound
            sequence.validate(record.vehicleId, record.date, record.mileageKm)
            val id = dao.insert(record.copy(id = 0, totalCostKopecks = amount))
            id
        }
    }

    suspend fun update(record: FuelRecordEntity) {
        validate(record)
        val amount = FuelCostCalculator.totalCostKopecks(record.fuelVolumeMl, record.pricePerLiterKopecks)
        database.withTransaction {
            val existing = dao.getById(record.vehicleId, record.id) ?: throw RepositoryException.RecordNotFound
            val vehicle = vehicles.getById(record.vehicleId) ?: throw RepositoryException.VehicleNotFound
            sequence.validate(record.vehicleId, record.date, record.mileageKm, excludedFuelRecordId = record.id)
            check(dao.update(record.copy(totalCostKopecks = amount, updatedAt = System.currentTimeMillis())) == 1)
            check(existing.vehicleId == record.vehicleId)
        }
    }

    suspend fun delete(vehicleId: Long, recordId: Long): Boolean = dao.deleteById(vehicleId, recordId) == 1

    suspend fun shouldOfferOdometerUpdate(vehicleId: Long, mileageKm: Long): Boolean =
        vehicles.getById(vehicleId)?.let { mileageKm > it.currentMileageKm } == true

    suspend fun confirmOdometerUpdate(vehicleId: Long, recordId: Long, mileageKm: Long): Boolean =
        database.withTransaction {
            val saved = dao.getById(vehicleId, recordId)
            if (saved?.mileageKm != mileageKm) return@withTransaction false
            vehicles.advanceMileage(vehicleId, mileageKm, System.currentTimeMillis()) == 1
        }

    private suspend fun validate(record: FuelRecordEntity) {
        if (record.mileageKm < 0) throw RepositoryException.InvalidMileage
        if (record.fuelVolumeMl <= 0) throw RepositoryException.InvalidFuelVolume
        if (record.pricePerLiterKopecks < 0 || record.totalCostKopecks < 0) {
            throw RepositoryException.InvalidAmount
        }
        if (record.date.isAfter(LocalDate.now())) throw RepositoryException.InvalidFuelDate
        val vehicle = vehicles.getById(record.vehicleId) ?: throw RepositoryException.VehicleNotFound
        val allowed = allowedFuelTypes(vehicle.fuelType)
        if (record.fuelType !in allowed) throw RepositoryException.InvalidFuelType
    }

    private fun allowedFuelTypes(storedType: String): Set<String> = when (VehicleFuelType.fromStoredValue(storedType)) {
        VehicleFuelType.GASOLINE, VehicleFuelType.HYBRID_GASOLINE -> setOf("АИ-92", "АИ-95", "АИ-98", "АИ-100", "Другой бензин")
        VehicleFuelType.DIESEL, VehicleFuelType.HYBRID_DIESEL -> setOf("Дизельное топливо")
        VehicleFuelType.GAS -> setOf("Газ")
        VehicleFuelType.ELECTRIC, null -> emptySet()
    }
}
