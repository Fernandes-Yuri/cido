package br.com.cido.recurring

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import br.com.cido.core.data.local.entity.RecurringBillEntity
import br.com.cido.core.data.local.entity.RecurringOccurrenceEntity
import br.com.cido.core.domain.recurring.OccurrenceStatus
import br.com.cido.core.domain.recurring.RecurrenceSeriesStatus
import java.time.LocalDate
import java.util.concurrent.TimeUnit

object RecurringReminderScheduler {
    fun syncOccurrence(
        context: Context,
        bill: RecurringBillEntity,
        occurrence: RecurringOccurrenceEntity,
        nowEpochMs: Long = System.currentTimeMillis(),
    ) {
        val daysBefore = bill.reminderDaysBefore
        if (bill.status != RecurrenceSeriesStatus.ACTIVE.name ||
            occurrence.status != OccurrenceStatus.PENDING.name ||
            daysBefore == null
        ) {
            cancelOccurrence(context, occurrence.id)
            return
        }
        val dueDate = runCatching { LocalDate.parse(occurrence.dueDateIso) }.getOrNull() ?: return
        val delayMs = RecurringReminderPolicy.computeInitialDelayMillis(
            dueDate = dueDate,
            reminderDaysBefore = daysBefore,
            nowEpochMs = nowEpochMs,
            zoneOffset = br.com.cido.core.domain.time.SystemClockProvider.currentOffset(nowEpochMs),
        )
        if (delayMs == null) {
            cancelOccurrence(context, occurrence.id)
            return
        }
        val request = OneTimeWorkRequestBuilder<RecurringReminderWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(
                Data.Builder()
                    .putString(RecurringReminderWorker.KEY_OCCURRENCE_ID, occurrence.id)
                    .build(),
            )
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            RecurringReminderPolicy.uniqueWorkName(occurrence.id),
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun cancelOccurrence(context: Context, occurrenceId: String) {
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(RecurringReminderPolicy.uniqueWorkName(occurrenceId))
            NotificationManagerCompat.from(context).cancel(RecurringReminderPolicy.notificationId(occurrenceId))
        }
    }
}
