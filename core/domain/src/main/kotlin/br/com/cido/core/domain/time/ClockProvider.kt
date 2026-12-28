package br.com.cido.core.domain.time

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Injectable clock and timezone provider so production uses the device's real timezone
 * (`ZoneId.systemDefault()`) across all Brazilian timezones (`UTC-2` to `UTC-5`) and travel,
 * while tests can supply deterministic fixed instants and zones.
 */
interface ClockProvider {
    fun zoneId(): ZoneId
    fun nowInstant(): Instant
    fun nowEpochMs(): Long = nowInstant().toEpochMilli()
    fun currentOffset(atEpochMs: Long = nowEpochMs()): ZoneOffset =
        zoneId().rules.getOffset(Instant.ofEpochMilli(atEpochMs))
    fun currentOffsetMinutes(atEpochMs: Long = nowEpochMs()): Int =
        currentOffset(atEpochMs).totalSeconds / 60
    fun today(): LocalDate = nowInstant().atZone(zoneId()).toLocalDate()
    fun currentYearMonth(): YearMonth = YearMonth.from(today())
    fun currentLocalTime(): LocalTime = nowInstant().atZone(zoneId()).toLocalTime()
}

object SystemClockProvider : ClockProvider {
    override fun zoneId(): ZoneId = ZoneId.systemDefault()
    override fun nowInstant(): Instant = Instant.now()
}

class FixedClockProvider(
    private val fixedInstant: Instant,
    private val fixedZone: ZoneId = ZoneOffset.ofHours(-3),
) : ClockProvider {
    override fun zoneId(): ZoneId = fixedZone
    override fun nowInstant(): Instant = fixedInstant
}
