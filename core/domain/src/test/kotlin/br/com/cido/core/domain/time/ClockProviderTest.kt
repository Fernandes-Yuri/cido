package br.com.cido.core.domain.time

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class ClockProviderTest {
    @Test
    fun `respects day and month boundary across Brazilian timezones`() {
        // 2027-01-01T02:30:00Z ->
        // - America/Noronha (UTC-2):   2027-01-01 00:30
        // - America/Sao_Paulo (UTC-3): 2026-12-31 23:30
        // - America/Manaus (UTC-4):    2026-12-31 22:30
        // - America/Rio_Branco (UTC-5):2026-12-31 21:30
        val instant = Instant.parse("2027-01-01T02:30:00Z")

        val noronha = FixedClockProvider(instant, ZoneId.of("America/Noronha"))
        assertEquals(-120, noronha.currentOffsetMinutes())
        assertEquals(LocalDate.of(2027, 1, 1), noronha.today())
        assertEquals(YearMonth.of(2027, 1), noronha.currentYearMonth())
        assertEquals(0, noronha.currentLocalTime().hour)

        val sp = FixedClockProvider(instant, ZoneId.of("America/Sao_Paulo"))
        assertEquals(-180, sp.currentOffsetMinutes())
        assertEquals(LocalDate.of(2026, 12, 31), sp.today())
        assertEquals(YearMonth.of(2026, 12), sp.currentYearMonth())
        assertEquals(23, sp.currentLocalTime().hour)

        val manaus = FixedClockProvider(instant, ZoneId.of("America/Manaus"))
        assertEquals(-240, manaus.currentOffsetMinutes())
        assertEquals(LocalDate.of(2026, 12, 31), manaus.today())
        assertEquals(YearMonth.of(2026, 12), manaus.currentYearMonth())
        assertEquals(22, manaus.currentLocalTime().hour)

        val acre = FixedClockProvider(instant, ZoneId.of("America/Rio_Branco"))
        assertEquals(-300, acre.currentOffsetMinutes())
        assertEquals(LocalDate.of(2026, 12, 31), acre.today())
        assertEquals(YearMonth.of(2026, 12), acre.currentYearMonth())
        assertEquals(21, acre.currentLocalTime().hour)
    }

    @Test
    fun `system clock matches java system default zone`() {
        assertEquals(ZoneId.systemDefault(), SystemClockProvider.zoneId())
    }
}
