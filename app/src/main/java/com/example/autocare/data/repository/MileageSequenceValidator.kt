package com.example.autocare.data.repository

import com.example.autocare.data.local.dao.FuelRecordDao
import com.example.autocare.data.local.dao.ServiceRecordDao
import java.time.LocalDate

internal class MileageSequenceValidator(
    private val fuelRecordDao: FuelRecordDao,
    private val serviceRecordDao: ServiceRecordDao,
) {
    suspend fun validate(
        vehicleId: Long,
        date: LocalDate,
        mileageKm: Long,
        excludedFuelRecordId: Long? = null,
        excludedServiceRecordId: Long? = null,
    ) {
        if (mileageKm < 0) throw RepositoryException.InvalidMileage

        val fuel = fuelRecordDao.getMileageHistory(vehicleId)
            .filterNot { it.id == excludedFuelRecordId }
        val service = serviceRecordDao.getMileageHistory(vehicleId)
            .filterNot { it.id == excludedServiceRecordId }

        val earlier = buildList {
            fuel.filter { it.date < date || (it.date == date && it.mileageKm <= mileageKm) }.forEach { add(it.mileageKm) }
            service.filter { it.date < date || (it.date == date && it.mileageKm?.let { value -> value <= mileageKm } == true) }.mapNotNull { it.mileageKm }.forEach(::add)
        }.maxOrNull()
        val later = buildList {
            fuel.filter { it.date > date || (it.date == date && it.mileageKm >= mileageKm) }.forEach { add(it.mileageKm) }
            service.filter { it.date > date || (it.date == date && it.mileageKm?.let { value -> value >= mileageKm } == true) }.mapNotNull { it.mileageKm }.forEach(::add)
        }.minOrNull()

        if (earlier != null && mileageKm < earlier) {
            throw RepositoryException.MileageSequenceMismatch
        }
        if (later != null && mileageKm > later) {
            throw RepositoryException.MileageSequenceMismatch
        }
    }

    suspend fun highestRecordedMileage(vehicleId: Long): Long? {
        val fuelMaximum = fuelRecordDao.getMileageHistory(vehicleId).maxOfOrNull { it.mileageKm }
        val serviceMaximum = serviceRecordDao.getMileageHistory(vehicleId).mapNotNull { it.mileageKm }.maxOrNull()
        return listOfNotNull(fuelMaximum, serviceMaximum).maxOrNull()
    }
}
