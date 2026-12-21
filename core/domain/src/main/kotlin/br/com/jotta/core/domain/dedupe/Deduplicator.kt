package br.com.jotta.core.domain.dedupe

import br.com.jotta.core.domain.model.DuplicateReasonCode
import br.com.jotta.core.domain.model.SourceType
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionStatus
import br.com.jotta.core.domain.normalize.PtBrNormalizer
import kotlin.math.abs

data class ExistingSourceRef(
    val sourceType: SourceType,
    val externalId: String?,
    val payloadHash: String,
)

data class IncomingTransactionRecord(
    val sourceType: SourceType,
    val externalId: String?,
    val payloadHash: String,
    val accountId: String,
    val amountCents: Long,
    val direction: TransactionDirection,
    val occurredAtEpochMs: Long,
    val counterpartyNorm: String,
)

data class ExistingTransactionRecord(
    val transactionId: String,
    val accountId: String,
    val amountCents: Long,
    val direction: TransactionDirection,
    val occurredAtEpochMs: Long,
    val counterpartyNorm: String,
    val status: TransactionStatus,
    val sources: List<ExistingSourceRef>,
)

data class DuplicateMatch(
    val existingTransactionId: String,
    val scoreMilli: Int,
    val reasonCode: DuplicateReasonCode,
    val timeDiffMinutes: Long,
)

sealed interface DeduplicationDecision {
    data class ExactDuplicate(
        val matchedTransactionId: String,
        val reasonCode: DuplicateReasonCode,
    ) : DeduplicationDecision

    data class ProbableDuplicate(
        val candidates: List<DuplicateMatch>,
    ) : DeduplicationDecision

    data object Unique : DeduplicationDecision
}

/**
 * Hybrid deduplicator per architecture spec:
 * - Exact match (`(sourceType, externalId)` or `accountId + payloadHash`) -> silent discard.
 * - Probable match (same `amountCents` + `direction`, `±48h` window, and either counterparty
 *   similarity `>= 0.70` or an `OCR_SESSION` paired with a banking source) -> review queue.
 */
object Deduplicator {
    const val PROBABLE_WINDOW_MS: Long = 48L * 60L * 60L * 1_000L
    const val MIN_SIMILARITY_MILLI: Int = 700

    private val BANKING_SOURCES = setOf(SourceType.NOTIFICATION, SourceType.OFX, SourceType.CSV)
    private val OCR_SOURCES = setOf(SourceType.OCR_SESSION, SourceType.RECEIPT_OCR)

    fun evaluate(
        incoming: IncomingTransactionRecord,
        existing: List<ExistingTransactionRecord>,
    ): DeduplicationDecision {
        // 1. Exact deduplication (checks all existing transactions, including MERGED/IGNORED,
        //    so re-importing an already-processed FITID/hash never resurrects a record).
        for (record in existing) {
            if (!incoming.externalId.isNullOrBlank()) {
                val matchedExternal = record.sources.any { src ->
                    src.sourceType == incoming.sourceType &&
                        !src.externalId.isNullOrBlank() &&
                        src.externalId == incoming.externalId
                }
                if (matchedExternal) {
                    return DeduplicationDecision.ExactDuplicate(
                        matchedTransactionId = record.transactionId,
                        reasonCode = DuplicateReasonCode.EXACT_EXTERNAL_ID,
                    )
                }
            }

            if (incoming.payloadHash.isNotBlank() && record.accountId == incoming.accountId) {
                val matchedHash = record.sources.any { src ->
                    src.payloadHash.isNotBlank() && src.payloadHash == incoming.payloadHash
                }
                if (matchedHash) {
                    return DeduplicationDecision.ExactDuplicate(
                        matchedTransactionId = record.transactionId,
                        reasonCode = DuplicateReasonCode.EXACT_PAYLOAD_HASH,
                    )
                }
            }
        }

        // 2. Probable deduplication (only active transactions)
        val probableMatches = mutableListOf<DuplicateMatch>()
        for (record in existing) {
            if (record.status == TransactionStatus.MERGED || record.status == TransactionStatus.IGNORED) {
                continue
            }
            if (record.amountCents != incoming.amountCents || record.direction != incoming.direction) {
                continue
            }
            val diffMs = abs(incoming.occurredAtEpochMs - record.occurredAtEpochMs)
            if (diffMs > PROBABLE_WINDOW_MS) continue

            val diffMinutes = diffMs / 60_000L
            val similarityMilli = PtBrNormalizer.counterpartySimilarityMilli(
                aNorm = incoming.counterpartyNorm,
                bNorm = record.counterpartyNorm,
            )
            val isOcrBankPair = isOcrWithBankingSource(incoming.sourceType, record.sources)

            when {
                isOcrBankPair -> {
                    val timeBonus = ((PROBABLE_WINDOW_MS - diffMs) * 150L / PROBABLE_WINDOW_MS).toInt()
                    val simBonus = (similarityMilli * 130) / 1_000
                    val score = (700 + timeBonus + simBonus).coerceIn(700, 980)
                    probableMatches.add(
                        DuplicateMatch(
                            existingTransactionId = record.transactionId,
                            scoreMilli = score,
                            reasonCode = DuplicateReasonCode.PROBABLE_OCR_BANK_PAIR,
                            timeDiffMinutes = diffMinutes,
                        ),
                    )
                }
                similarityMilli >= MIN_SIMILARITY_MILLI -> {
                    val timeBonus = ((PROBABLE_WINDOW_MS - diffMs) * 80L / PROBABLE_WINDOW_MS).toInt()
                    val score = (similarityMilli + timeBonus).coerceIn(MIN_SIMILARITY_MILLI, 990)
                    probableMatches.add(
                        DuplicateMatch(
                            existingTransactionId = record.transactionId,
                            scoreMilli = score,
                            reasonCode = DuplicateReasonCode.PROBABLE_COUNTERPARTY_WINDOW,
                            timeDiffMinutes = diffMinutes,
                        ),
                    )
                }
            }
        }

        if (probableMatches.isEmpty()) return DeduplicationDecision.Unique
        return DeduplicationDecision.ProbableDuplicate(
            candidates = probableMatches.sortedWith(
                compareByDescending<DuplicateMatch> { it.scoreMilli }.thenBy { it.timeDiffMinutes },
            ),
        )
    }

    private fun isOcrWithBankingSource(
        incomingSource: SourceType,
        existingSources: List<ExistingSourceRef>,
    ): Boolean {
        val incomingIsOcr = incomingSource in OCR_SOURCES
        val incomingIsBank = incomingSource in BANKING_SOURCES
        val existingHasOcr = existingSources.any { it.sourceType in OCR_SOURCES }
        val existingHasBank = existingSources.any { it.sourceType in BANKING_SOURCES }
        return (incomingIsOcr && existingHasBank) || (incomingIsBank && existingHasOcr)
    }
}
