package br.com.jotta.vault

import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleTest {
    @Test
    fun activationCycleAndDisable() {
        val day = LocalDate.of(2028, 1, 31)
        assertFalse(Schedule().frequency.due(null, day))
        assertTrue(Schedule().wifi)
        assertTrue(Frequency.DAILY.due(null, day))
        assertFalse(Frequency.DAILY.due(day, day))
        assertTrue(Frequency.DAILY.due(day, day.plusDays(1)))
        assertFalse(Frequency.WEEKLY.due(day, day.plusDays(6)))
        assertTrue(Frequency.WEEKLY.due(day, day.plusDays(7)))
        assertFalse(Frequency.MONTHLY.due(day, day.plusDays(28)))
        assertTrue(Frequency.MONTHLY.due(day, day.plusDays(29)))
        assertFalse(Frequency.OFF.due(day, day.plusYears(1)))
    }
}
