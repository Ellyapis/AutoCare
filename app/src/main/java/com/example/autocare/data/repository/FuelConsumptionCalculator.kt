package com.example.autocare.data.repository

import com.example.autocare.data.local.entity.FuelRecordEntity

object FuelConsumptionCalculator {
    data class Interval(val litresMl: Long, val distanceKm: Long, val endDate: java.time.LocalDate) {
        val litresPer100Km: Double get() = litresMl.toDouble() / 1_000.0 / distanceKm * 100.0
    }

    /** Completed full-tank intervals; initial full fill is a baseline, later fills (including the closing full fill) count. */
    fun completedIntervals(records: List<FuelRecordEntity>): List<Interval> {
        if (records.map { it.vehicleId }.distinct().size > 1) return emptyList()
        val ordered = records.sortedWith(compareBy<FuelRecordEntity> { it.date }.thenBy { it.mileageKm }.thenBy { it.id })
        val results = mutableListOf<Interval>()
        var start: FuelRecordEntity? = null
        var volume = 0L
        var previousMileage = 0L
        for (record in ordered) {
            if (record.fuelVolumeMl <= 0 || record.mileageKm < 0) { start = null; volume = 0L; continue }
            val baseline = start
            if (baseline == null) { if (record.isFullTank) { start = record; previousMileage = record.mileageKm }; continue }
            val delta = record.mileageKm - previousMileage
            if (delta < 0) { start = null; volume = 0L; continue }
            volume = Math.addExact(volume, record.fuelVolumeMl)
            previousMileage = record.mileageKm
            if (record.isFullTank) {
                if (record.mileageKm > baseline.mileageKm && volume > 0) results += Interval(volume, record.mileageKm - baseline.mileageKm, record.date)
                start = record; previousMileage = record.mileageKm; volume = 0L
            }
        }
        return results
    }
    /** Average l/100 km for completed full-tank intervals. Partial fills belong to the interval they end. */
    fun averageLitresPer100Km(records: List<FuelRecordEntity>): Double? {
        val intervals = completedIntervals(records)
        val volume = intervals.sumOf { it.litresMl }
        val distance = intervals.sumOf { it.distanceKm }
        if (distance <= 0) return null
        return volume.toDouble() / distance / 1_000.0 * 100.0
    }
}
