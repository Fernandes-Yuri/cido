package br.com.cido.recurring

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import br.com.cido.CidoApplication
import br.com.cido.di.withDatabaseAccess
import br.com.cido.MainActivity
import br.com.cido.R
import br.com.cido.core.domain.recurring.OccurrenceStatus
import br.com.cido.core.domain.recurring.RecurrenceSeriesStatus
import java.time.LocalDate

class RecurringReminderWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? CidoApplication ?: return Result.success()
        return withDatabaseAccess(app.container) {
            val occurrenceId = inputData.getString(KEY_OCCURRENCE_ID) ?: return@withDatabaseAccess Result.success()
            val db = app.container.database

            val occ = db.recurringDao().getOccurrenceById(occurrenceId) ?: return@withDatabaseAccess Result.success()
            if (occ.status != OccurrenceStatus.PENDING.name) return@withDatabaseAccess Result.success()
            val bill = db.recurringDao().getBillById(occ.billId) ?: return@withDatabaseAccess Result.success()
            if (bill.status != RecurrenceSeriesStatus.ACTIVE.name) return@withDatabaseAccess Result.success()
            if (bill.reminderDaysBefore == null) return@withDatabaseAccess Result.success()

            // Gracefully skip notifications when permission is denied — financial features remain active.
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return@withDatabaseAccess Result.success()
            }

            val manager = app.getSystemService(NotificationManager::class.java) ?: return@withDatabaseAccess Result.success()
            manager.createNotificationChannel(
                NotificationChannel(
                    RecurringReminderPolicy.CHANNEL_ID,
                    "Lembretes de contas fixas",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )

            val dueDate = LocalDate.parse(occ.dueDateIso)
            val content = RecurringReminderPolicy.buildNotificationContent(bill.name, dueDate)
            val openIntent = PendingIntent.getActivity(
                app,
                RecurringReminderPolicy.notificationId(occurrenceId),
                Intent(app, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

            val publicNotification = NotificationCompat.Builder(app, RecurringReminderPolicy.CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(content.publicTitle)
                .setContentText(content.publicBody)
                .setAutoCancel(true)
                .build()

            val privateNotification = NotificationCompat.Builder(app, RecurringReminderPolicy.CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(content.privateTitle)
                .setContentText(content.privateBody)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicNotification)
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .build()

            NotificationManagerCompat.from(app).notify(
                RecurringReminderPolicy.notificationId(occurrenceId),
                privateNotification,
            )
            Result.success()
        }
    }

    companion object {
        const val KEY_OCCURRENCE_ID = "occurrence_id"
    }
}
