package br.com.cido.nls

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import br.com.cido.CidoApplication
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.repository.IngestResult
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.domain.account.AccountIdentifierMasker
import br.com.cido.core.domain.account.AccountLinkProfile
import br.com.cido.core.domain.account.AccountMatchResult
import br.com.cido.core.domain.account.AccountMatcher
import br.com.cido.core.domain.model.AccountType
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.notification.BankNotificationRouter
import br.com.cido.core.domain.notification.NotificationRejectionReason
import br.com.cido.core.domain.notification.NotificationRouteDiagnosis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Strictly opt-in generic bank notification listener (NLS v2).
 *
 * Only packages explicitly enabled inside `notification_allowlist` are read in memory.
 * Group summary notifications are ignored, `EXTRA_TEXT_LINES` is supported for InboxStyle, and
 * diagnostic outcomes are stored locally inside an encrypted ring buffer (`NlsDiagnosticLogStore`).
 * Zero data leaves the device.
 */
class CidoNotificationListenerService : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val diagStore by lazy { NlsDiagnosticLogStore(applicationContext) }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        val pkg = posted.packageName ?: return
        val notification = posted.notification ?: return
        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val rawBigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
            ?.joinToString("\n")
            ?.takeIf(String::isNotEmpty)
        val effectiveBigText = rawBigText?.takeIf { it.isNotBlank() } ?: textLines
        val postTime = posted.postTime
        val preview = listOfNotNull(title, text, effectiveBigText)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" | ")

        scope.launch {
            runCatching {
                val container = (application as CidoApplication).container
                container.maintenanceLock.withSharedAccess {
                val db = container.database
                val allowEntry = db.notificationAllowlistDao().getByPackage(pkg) ?: return@withSharedAccess
                if (!allowEntry.isEnabled) return@withSharedAccess

                val now = System.currentTimeMillis()
                if (isGroupSummary) {
                    diagStore.append(
                        NlsDiagnosticEvent(
                            timestampMs = now,
                            packageName = pkg,
                            appLabel = allowEntry.appLabel,
                            outcome = NlsEventOutcome.IGNORED_GROUP_SUMMARY,
                            reason = "Resumo de grupo ignorado",
                            previewText = preview,
                        ),
                    )
                    return@withSharedAccess
                }

                val diagnosis = BankNotificationRouter.diagnose(
                    packageName = pkg,
                    title = title,
                    text = text,
                    bigText = effectiveBigText,
                )
                val parsed = when (diagnosis) {
                    is NotificationRouteDiagnosis.Accepted -> diagnosis.result
                    is NotificationRouteDiagnosis.Rejected -> {
                        val (outcome, reason) = when (diagnosis.reason) {
                            NotificationRejectionReason.MARKETING_OR_NON_TX ->
                                NlsEventOutcome.IGNORED_MARKETING to "Promoção, OTP ou fatura fechada"
                            NotificationRejectionReason.EMPTY ->
                                NlsEventOutcome.IGNORED_NO_MATCH to "Conteúdo vazio"
                            NotificationRejectionReason.NO_AMOUNT_OR_PATTERN ->
                                NlsEventOutcome.IGNORED_NO_MATCH to "Sem valor BRL ou padrão reconhecido"
                        }
                        diagStore.append(
                            NlsDiagnosticEvent(
                                timestampMs = now,
                                packageName = pkg,
                                appLabel = allowEntry.appLabel,
                                outcome = outcome,
                                reason = reason,
                                previewText = preview,
                            ),
                        )
                        return@withSharedAccess
                    }
                }

                CidoInitialSeeder.seedIfNeeded(db)
                val activeProfiles = db.accountDao().listActive().map { acc ->
                    AccountLinkProfile(
                        id = acc.id,
                        name = acc.name,
                        accountType = runCatching { AccountType.valueOf(acc.accountType) }.getOrDefault(AccountType.CHECKING),
                        bankId = acc.bankId,
                        bankCode = acc.bankCode,
                        externalAccountRef = acc.externalAccountRef,
                        lastFour = acc.lastFour,
                        parentAccountId = acc.parentAccountId,
                        isArchived = acc.isArchived,
                    )
                }
                val match = AccountMatcher.matchFromNotification(
                    accounts = activeProfiles,
                    bankId = parsed.bankId,
                    modality = parsed.paymentModality,
                    lastFour = parsed.cardLastFour,
                )

                val targetAccountId = when (match) {
                    is AccountMatchResult.Matched -> match.accountId
                    is AccountMatchResult.Ambiguous,
                    is AccountMatchResult.Unmatched -> CidoInitialSeeder.DEFAULT_ACCOUNT_ID
                }
                val maskedCard = AccountIdentifierMasker.maskLastFour(parsed.cardLastFour)
                val reviewNote = when (match) {
                    is AccountMatchResult.Ambiguous -> "Mais de uma conta/cartão possível — revise a conta."
                    is AccountMatchResult.Unmatched -> if (maskedCard != null) {
                        "Cartão final $maskedCard não vinculado."
                    } else {
                        null
                    }
                    is AccountMatchResult.Matched -> null
                }
                val effectiveStatus = when {
                    match is AccountMatchResult.Ambiguous -> TransactionStatus.PENDING_REVIEW
                    match is AccountMatchResult.Unmatched && maskedCard != null -> TransactionStatus.PENDING_REVIEW
                    else -> parsed.status
                }

                val rawPayload = "$pkg|$postTime|${parsed.amountCents}|${parsed.direction.name}|${parsed.counterpartyNorm}"
                val ingest = container.repository.ingestTransaction(
                    request = IngestTransactionRequest(
                        accountId = targetAccountId,
                        amountCents = parsed.amountCents,
                        direction = parsed.direction,
                        occurredAtEpochMs = postTime,
                        zoneOffsetMinutes = container.clockProvider.currentOffsetMinutes(postTime),
                        counterpartyRaw = parsed.counterpartyRaw.ifBlank { allowEntry.appLabel },
                        notes = reviewNote,
                        sourceType = SourceType.NOTIFICATION,
                        externalId = null,
                        payloadHash = CidoRepository.sha256Hex(rawPayload),
                        confidenceMilli = parsed.confidenceMilli,
                        initialStatus = effectiveStatus,
                    ),
                    nowEpochMs = now,
                )

                if (ingest is IngestResult.DiscardedExactDuplicate) {
                    diagStore.append(
                        NlsDiagnosticEvent(
                            timestampMs = now,
                            packageName = pkg,
                            appLabel = allowEntry.appLabel,
                            outcome = NlsEventOutcome.DUPLICATE,
                            reason = "Evento duplicado descartado",
                            amountCents = parsed.amountCents,
                            previewText = preview,
                        ),
                    )
                    return@withSharedAccess
                }

                val matchDetail = when (match) {
                    is AccountMatchResult.Matched -> match.reason
                    is AccountMatchResult.Ambiguous -> match.reason
                    is AccountMatchResult.Unmatched -> match.reason
                }
                if (effectiveStatus == TransactionStatus.CONFIRMED) {
                    db.notificationAllowlistDao().incrementAccepted(pkg, now)
                    br.com.cido.widget.CidoBalanceWidgetProvider.requestUpdate(applicationContext)
                    diagStore.append(
                        NlsDiagnosticEvent(
                            timestampMs = now,
                            packageName = pkg,
                            appLabel = allowEntry.appLabel,
                            outcome = NlsEventOutcome.CONFIRMED,
                            reason = listOfNotNull(
                                parsed.matchedKeywords.joinToString(", ").ifBlank { "Confirmada" },
                                matchDetail,
                            ).joinToString(" · "),
                            amountCents = parsed.amountCents,
                            previewText = preview,
                        ),
                    )
                } else {
                    db.notificationAllowlistDao().incrementReview(pkg, now)
                    diagStore.append(
                        NlsDiagnosticEvent(
                            timestampMs = now,
                            packageName = pkg,
                            appLabel = allowEntry.appLabel,
                            outcome = NlsEventOutcome.PENDING_REVIEW,
                            reason = listOfNotNull(
                                "Confiança ${parsed.confidenceMilli}/1000",
                                reviewNote ?: matchDetail,
                            ).joinToString(" · "),
                            amountCents = parsed.amountCents,
                            previewText = preview,
                        ),
                    )
                }
                }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
