package br.com.jotta.nls

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import br.com.jotta.JotaApplication
import br.com.jotta.core.data.local.JotaInitialSeeder
import br.com.jotta.core.data.repository.IngestTransactionRequest
import br.com.jotta.core.data.repository.JotaRepository
import br.com.jotta.core.domain.model.SourceType
import br.com.jotta.core.domain.model.TransactionStatus
import br.com.jotta.core.domain.notification.BankNotificationRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Strictly opt-in generic bank notification listener (NLS v1).
 *
 * Only packages explicitly enabled inside `notification_allowlist` are read in memory.
 * High-confidence captures (`>= 0.75`) are inserted as `CONFIRMED`; ambiguous ones go to
 * `PENDING_REVIEW`. Zero data leaves the device.
 */
class JotaNotificationListenerService : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        val pkg = posted.packageName ?: return
        val extras = posted.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val postTime = posted.postTime

        scope.launch {
            runCatching {
                val container = (application as JotaApplication).container
                val db = container.database
                val allowEntry = db.notificationAllowlistDao().getByPackage(pkg) ?: return@launch
                if (!allowEntry.isEnabled) return@launch

                val parsed = BankNotificationRouter.parse(
                    packageName = pkg,
                    title = title,
                    text = text,
                    bigText = bigText,
                ) ?: return@launch

                JotaInitialSeeder.seedIfNeeded(db)
                val now = System.currentTimeMillis()
                val rawPayload = "$pkg|$postTime|${parsed.amountCents}|${parsed.direction.name}|${parsed.counterpartyNorm}"
                container.repository.ingestTransaction(
                    request = IngestTransactionRequest(
                        accountId = JotaInitialSeeder.DEFAULT_ACCOUNT_ID,
                        amountCents = parsed.amountCents,
                        direction = parsed.direction,
                        occurredAtEpochMs = postTime,
                        counterpartyRaw = parsed.counterpartyRaw.ifBlank { allowEntry.appLabel },
                        sourceType = SourceType.NOTIFICATION,
                        externalId = null,
                        payloadHash = JotaRepository.sha256Hex(rawPayload),
                        confidenceMilli = parsed.confidenceMilli,
                        initialStatus = parsed.status,
                    ),
                    nowEpochMs = now,
                )

                if (parsed.status == TransactionStatus.CONFIRMED) {
                    db.notificationAllowlistDao().incrementAccepted(pkg, now)
                } else {
                    db.notificationAllowlistDao().incrementReview(pkg, now)
                }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
