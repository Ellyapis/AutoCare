package com.example.autocare

import com.example.autocare.data.viewmodel.StatisticsPeriod
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatisticsPeriodTest {
    @Test fun monthBoundariesHandleYearRollover() {
        val previous = StatisticsPeriod.named(1, LocalDate.of(2025, 1, 12))
        assertEquals(LocalDate.of(2024, 12, 1), previous.start)
        assertEquals(LocalDate.of(2024, 12, 31), previous.end)
    }

    @Test fun monthAndYearPeriodsUseLocalCalendarDates() {
        val month = StatisticsPeriod.named(0, LocalDate.of(2024, 2, 29))
        assertEquals(LocalDate.of(2024, 2, 1), month.start)
        assertEquals(LocalDate.of(2024, 2, 29), month.end)
        val year = StatisticsPeriod.named(5, LocalDate.of(2025, 6, 1))
        assertEquals(LocalDate.of(2024, 1, 1), year.start)
        assertEquals(LocalDate.of(2024, 12, 31), year.end)
    }

    @Test fun allTimeIsExplicitlyUnboundedByHistoryStart() {
        val all = StatisticsPeriod.named(6, LocalDate.of(2025, 4, 2))
        assertTrue(all.allTime)
        assertEquals(LocalDate.of(1970, 1, 1), all.start)
        assertEquals(LocalDate.of(2025, 4, 2), all.end)
    }
}
