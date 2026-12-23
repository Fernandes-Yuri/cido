package br.com.jotta.recurring

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

data class ReminderNotificationContent(
    val publicTitle: String,
    val publicBody: String,
    val privateTitle: String,
    val privateBody: String,
)

/**
 * Pure JVM helper for offline recurring-bill reminder scheduling and lock-screen privacy redaction.
 */
object RecurringReminderPolicy {
    const val CHANNEL_ID = "jota-recurring-reminders"
    const val PUBLIC_TITLE = "Lembrete local"
    const val PUBLIC_BODY = "Você tem uma conta com vencimento próximo no Jota."

    fun uniqueWorkName(occurrenceId: String): String = "jota-recurring-reminder-$occurrenceId"

    fun notificationId(occurrenceId: String): Int = occurrenceId.hashCode() and 0x7FFFFFFF

    fun computeInitialDelayMillis(
        dueDate: LocalDate,
        reminderDaysBefore: Int,
        nowEpochMs: Long,
        zoneOffset: ZoneOffset = ZoneOffset.ofHours(-3),
        hourOfDay: Int = 9,
    ): Long? {
        if (reminderDaysBefore < 0) return null
        val triggerDate = dueDate.minusDays(reminderDaysBefore.toLong())
        val triggerEpochMs = LocalDateTime.of(triggerDate.year, triggerDate.monthValue, triggerDate.dayOfMonth, hourOfDay, 0)
            .toInstant(zoneOffset)
            .toEpochMilli()
        val dueEndEpochMs = dueDate.atTime(23, 59)
            .toInstant(zoneOffset)
            .toEpochMilli()
        if (nowEpochMs > dueEndEpochMs) return null
        val diff = triggerEpochMs - nowEpochMs
        return if (diff > 0L) diff else Duration.ofMinutes(1).toMillis()
    }

    /**
     * Ensures lock-screen (`public`) text NEVER exposes bill names, accounts, or monetary values.
     */
    fun buildNotificationContent(
        billName: String,
        dueDate: LocalDate,
    ): ReminderNotificationContent {
        val day = dueDate.dayOfMonth.toString().padStart(2, '0')
        val month = dueDate.monthValue.toString().padStart(2, '0')
        return ReminderNotificationContent(
            publicTitle = PUBLIC_TITLE,
            publicBody = PUBLIC_BODY,
            privateTitle = billName.ifBlank { "Conta fixa" },
            privateBody = "Vencimento em $day/$month. Toque para revisar no Jota.",
        )
    }
}
