package br.com.jotta.recurring

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import br.com.jotta.JotaApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Reschedules local offline recurring-bill reminders after device reboot.
 */
class RecurringBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as? JotaApplication ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = app.container.database
                val billsById = db.recurringDao().listAllBills().associateBy { it.id }
                db.recurringDao().listPendingOccurrences().forEach { occ ->
                    billsById[occ.billId]?.let { bill ->
                        RecurringReminderScheduler.syncOccurrence(app, bill, occ)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
