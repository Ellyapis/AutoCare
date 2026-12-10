package com.example.autocare

import com.example.autocare.data.local.entity.FuelRecordEntity
import com.example.autocare.data.repository.FuelConsumptionCalculator
import com.example.autocare.data.repository.FuelCostCalculator
import com.example.autocare.data.repository.FuelInputParser
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FuelConsumptionCalculatorTest {
    @Test fun costUsesIntegerKopecksAndRoundsHalfUp() {
        assertEquals(125050L, FuelCostCalculator.totalCostKopecks(25_000, 5_002))
        assertEquals(1L, FuelCostCalculator.totalCostKopecks(1, 500))
        assertEquals(Long.MAX_VALUE / 1_000L + 1, FuelCostCalculator.totalCostKopecks(Long.MAX_VALUE, 1))
    }

    @Test fun inputPrecisionIsBoundedWithoutFloatingPointStorage() {
        assertEquals(1_250L, FuelInputParser.litresToMillilitres("1,25"))
        assertEquals(12_050L, FuelInputParser.rublesToKopecks("120,50"))
        assertNull(FuelInputParser.litresToMillilitres("1,2345"))
        assertNull(FuelInputParser.rublesToKopecks("-1"))
    }

    private fun record(day: Int, km: Long, litres: Long, full: Boolean, id: Long = 0, vehicleId: Long = 1) = FuelRecordEntity(
        id = id, vehicleId = vehicleId, date = LocalDate.of(2025, 1, day), mileageKm = km,
        fuelVolumeMl = litres, pricePerLiterKopecks = 100, totalCostKopecks = 100,
        isFullTank = full, fuelType = "АИ-95",
    )

    @Test fun fullToFullIncludesEndingFill() {
        assertEquals(10.0, FuelConsumptionCalculator.averageLitresPer100Km(listOf(record(1, 100, 40000, true), record(2, 500, 40000, true)))!!, .001)
    }

    @Test fun partialFillsAreAccumulated() {
        val data = listOf(record(1, 100, 40000, true), record(2, 250, 10000, false), record(3, 350, 5000, false), record(4, 500, 25000, true))
        assertEquals(10.0, FuelConsumptionCalculator.averageLitresPer100Km(data)!!, .001)
    }

    @Test fun insufficientAndZeroDistanceReturnNull() {
        assertNull(FuelConsumptionCalculator.averageLitresPer100Km(listOf(record(1, 100, 40000, true))))
        assertNull(FuelConsumptionCalculator.averageLitresPer100Km(listOf(record(1, 100, 40000, true), record(2, 100, 40000, true))))
    }

    @Test fun averageAcrossIntervalsIsWeightedByTotalDistance() {
        val data = listOf(
            record(1, 100, 40_000, true, 1),
            record(2, 500, 40_000, true, 2), // 10 l/100 km
            record(3, 1_300, 60_000, true, 3), // 7.5 l/100 km
        )
        assertEquals(100.0 / 1_200.0 * 100.0, FuelConsumptionCalculator.averageLitresPer100Km(data)!!, .001)
    }

    @Test fun lateRecordsAreReorderedBeforeCalculation() {
        val insertedOutOfOrder = listOf(
            record(3, 500, 30_000, true, 30),
            record(1, 100, 40_000, true, 10),
            record(2, 300, 10_000, false, 20),
        )
        assertEquals(10.0, FuelConsumptionCalculator.averageLitresPer100Km(insertedOutOfOrder)!!, .001)
    }

    @Test fun sameDateUsesMileageThenIdAndAllowsEqualMileage() {
        val sameDate = listOf(
            record(1, 500, 30_000, true, 30),
            record(1, 100, 40_000, true, 10),
            record(1, 300, 10_000, false, 20),
        )
        assertEquals(10.0, FuelConsumptionCalculator.averageLitresPer100Km(sameDate)!!, .001)
        val equalMileage = listOf(record(1, 100, 40_000, true, 1), record(1, 100, 10_000, false, 2), record(2, 200, 10_000, true, 3))
        assertEquals(20.0, FuelConsumptionCalculator.averageLitresPer100Km(equalMileage)!!, .001)
    }

    @Test fun recalculatingAfterEditOrDeleteUsesCurrentRecordsOnly() {
        val start = record(1, 100, 50_000, true, 1)
        val partial = record(2, 300, 20_000, false, 2)
        val end = record(3, 500, 20_000, true, 3)
        assertEquals(10.0, FuelConsumptionCalculator.averageLitresPer100Km(listOf(start, partial, end))!!, .001)
        assertEquals(7.5, FuelConsumptionCalculator.averageLitresPer100Km(listOf(start, partial.copy(fuelVolumeMl = 10_000), end))!!, .001)
        assertEquals(5.0, FuelConsumptionCalculator.averageLitresPer100Km(listOf(start, end))!!, .001)
        assertNull(FuelConsumptionCalculator.averageLitresPer100Km(listOf(start, partial)))
    }

    @Test fun recordsFromDifferentVehiclesCannotBeCombined() {
        assertNull(FuelConsumptionCalculator.averageLitresPer100Km(listOf(record(1, 100, 20_000, true, 1), record(2, 300, 20_000, true, 2, vehicleId = 2))))
    }
}
