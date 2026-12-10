package com.example.autocare

import com.example.autocare.data.local.entity.ReminderEntity
import com.example.autocare.data.local.entity.ServicePartEntity
import com.example.autocare.data.repository.ReminderDisplayStatus
import com.example.autocare.data.repository.ServicePartCostCalculator
import com.example.autocare.data.repository.displayStatus
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ServicePartCostCalculatorTest {
    private fun part(name: String, quantity: Long, price: Long) = ServicePartEntity(serviceRecordId = 10, name = name, quantity = quantity, unitPriceKopecks = price)

    @Test fun sumsMultiplePartsAndLaborExactly() {
        val parts = listOf(part("Фильтр", 2, 1_250), part("Масло", 4, 3_000))
        val partsTotal = ServicePartCostCalculator.totalPartsCostKopecks(parts)
        assertEquals(14_500L, partsTotal)
        assertEquals(24_500L, ServicePartCostCalculator.totalCostKopecks(10_000, partsTotal, null))
    }

    @Test fun manualGrandTotalReplacesLaborAndPartsInsteadOfDoubleAdding() {
        assertEquals(20_000L, ServicePartCostCalculator.totalCostKopecks(10_000, 14_500, 20_000))
    }

    @Test fun detailedModeTotalsLaborAndSeveralParts() {
        val parts = listOf(part("Масло", 4, 90_000), part("Фильтр", 1, 60_000))
        assertEquals(570_000L, ServicePartCostCalculator.totalCostKopecks(150_000, ServicePartCostCalculator.totalPartsCostKopecks(parts), null))
    }

    @Test fun changingQuantityPriceAndRemovingPartChangesCalculatedTotal() {
        val twoUnits = listOf(part("Материал", 2, 100))
        val threeUnits = listOf(part("Материал", 3, 100))
        assertEquals(200L, ServicePartCostCalculator.totalPartsCostKopecks(twoUnits))
        assertEquals(300L, ServicePartCostCalculator.totalPartsCostKopecks(threeUnits))
        assertEquals(450L, ServicePartCostCalculator.totalPartsCostKopecks(listOf(part("Материал", 3, 150))))
        assertEquals(0L, ServicePartCostCalculator.totalPartsCostKopecks(emptyList()))
    }

    @Test fun simpleTotalDoesNotAddDetailedValuesAgainAndZeroIsValid() {
        assertEquals(2_000L, ServicePartCostCalculator.totalCostKopecks(1_500, 600, 2_000))
        assertEquals(0L, ServicePartCostCalculator.totalCostKopecks(null, 0, 0))
        assertThrows(IllegalArgumentException::class.java) { ServicePartCostCalculator.totalCostKopecks(-1, 0, null) }
    }

    @Test fun overflowIsRejectedRatherThanWrappingMoney() {
        assertThrows(ArithmeticException::class.java) { ServicePartCostCalculator.lineCostKopecks(Long.MAX_VALUE, 2) }
        assertThrows(ArithmeticException::class.java) { ServicePartCostCalculator.totalCostKopecks(Long.MAX_VALUE, 1, null) }
    }

    @Test fun invalidPartQuantityAndNegativePriceAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { ServicePartCostCalculator.lineCostKopecks(0, 100) }
        assertThrows(IllegalArgumentException::class.java) { ServicePartCostCalculator.lineCostKopecks(1, -1) }
    }

    @Test fun reminderStatusIsDerivedFromDateMileageAndCompletion() {
        val today = LocalDate.of(2026, 5, 1)
        val byDate = ReminderEntity(vehicleId = 1, title = "ТО", dueDate = today.plusDays(10))
        val byMileage = ReminderEntity(vehicleId = 1, title = "ТО", dueMileageKm = 10_500)
        assertEquals(ReminderDisplayStatus.SOON, byDate.displayStatus(today, 2_000))
        assertEquals(ReminderDisplayStatus.SOON, byMileage.displayStatus(today, 10_000))
        assertEquals(ReminderDisplayStatus.OVERDUE, byMileage.displayStatus(today, 10_500))
        assertEquals(ReminderDisplayStatus.OVERDUE, byDate.copy(dueDate = today.minusDays(1)).displayStatus(today, null))
        assertEquals(ReminderDisplayStatus.COMPLETED, byDate.copy(status = ReminderEntity.COMPLETED).displayStatus(today, null))
        assertEquals(ReminderDisplayStatus.UPCOMING, byDate.copy(dueDate = today.plusDays(60)).displayStatus(today, null))
    }
}
