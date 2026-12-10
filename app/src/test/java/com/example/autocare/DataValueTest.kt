package com.example.autocare

import com.example.autocare.data.local.converter.DateConverters
import com.example.autocare.data.local.entity.ReminderEntity
import com.example.autocare.data.repository.FuelCostCalculator
import com.example.autocare.data.repository.isOverdue
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DataValueTest {
    @Test
    fun fuelCostRoundsOnceToKopecks() {
        assertEquals(12_345L, FuelCostCalculator.totalCostKopecks(1_000, 12_345))
        assertEquals(1L, FuelCostCalculator.totalCostKopecks(1, 500))
        assertEquals(0L, FuelCostCalculator.totalCostKopecks(1, 499))
    }

    @Test
    fun dateUsesCanonicalIsoFormat() {
        val converter = DateConverters()
        val date = LocalDate.parse("2024-02-29")
        assertEquals("2024-02-29", converter.fromLocalDate(date))
        assertEquals(date, converter.toLocalDate("2024-02-29"))
    }

    @Test
    fun reminderOverdueIsDerivedFromDateOrMileage() {
        val reminder = ReminderEntity(
            vehicleId = 7,
            title = "ТО",
            dueDate = LocalDate.parse("2026-04-01"),
            dueMileageKm = 10_000,
        )
        assertTrue(reminder.isOverdue(LocalDate.parse("2026-04-02"), 9_000))
        assertTrue(reminder.isOverdue(LocalDate.parse("2026-03-31"), 10_000))
        assertFalse(reminder.isOverdue(LocalDate.parse("2026-03-31"), 9_999))
        assertFalse(reminder.copy(status = ReminderEntity.COMPLETED).isOverdue(LocalDate.parse("2027-01-01"), 20_000))
    }
}
