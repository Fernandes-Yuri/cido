package br.com.jotta.recurring

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecurringReminderPolicyTest {
    @Test
    fun `uniqueWorkName is stable for cancellation and replacement`() {
        assertEquals(
            "jota-recurring-reminder-occ-123",
            RecurringReminderPolicy.uniqueWorkName("occ-123"),
        )
    }

    @Test
    fun `lock screen content never exposes monetary amounts or bill name`() {
        val content = RecurringReminderPolicy.buildNotificationContent(
            billName = "Aluguel Apartamento",
            dueDate = LocalDate.of(2026, 12, 10),
        )
        assertEquals(RecurringReminderPolicy.PUBLIC_TITLE, content.publicTitle)
        assertFalse(content.publicBody.contains("R$"))
        assertFalse(content.publicBody.contains("Aluguel"))
        assertTrue(content.privateTitle.contains("Aluguel"))
        assertTrue(content.privateBody.contains("10/12"))
    }

    @Test
    fun `delay calculation handles future window and expired dates`() {
        val offset = ZoneOffset.ofHours(-3)
        val nowFuture = LocalDateTime.of(2026, 12, 8, 9, 0).toInstant(offset).toEpochMilli()
        val delay = RecurringReminderPolicy.computeInitialDelayMillis(
            dueDate = LocalDate.of(2026, 12, 10),
            reminderDaysBefore = 1,
            nowEpochMs = nowFuture,
            zoneOffset = offset,
        )
        assertNotNull(delay)
        assertEquals(86_400_000L, delay)

        val nowPast = LocalDateTime.of(2026, 12, 12, 9, 0).toInstant(offset).toEpochMilli()
        assertNull(
            RecurringReminderPolicy.computeInitialDelayMillis(
                dueDate = LocalDate.of(2026, 12, 10),
                reminderDaysBefore = 1,
                nowEpochMs = nowPast,
                zoneOffset = offset,
            ),
        )
    }
}
