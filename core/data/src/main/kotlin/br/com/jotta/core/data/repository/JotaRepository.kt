package br.com.jotta.core.data.repository

import androidx.room.withTransaction
import br.com.jotta.core.data.local.JotaDatabase
import br.com.jotta.core.data.local.entity.BackupHistoryEntity
import br.com.jotta.core.data.local.entity.DuplicateCandidateEntity
import br.com.jotta.core.data.local.entity.MerchantRuleEntity
import br.com.jotta.core.data.local.entity.ShoppingSessionEntity
import br.com.jotta.core.data.local.entity.TransactionEntity
import br.com.jotta.core.data.local.entity.TransactionSourceEntity
import br.com.jotta.core.domain.dedupe.DeduplicationDecision
import br.com.jotta.core.domain.dedupe.Deduplicator
import br.com.jotta.core.domain.dedupe.ExistingSourceRef
import br.com.jotta.core.domain.dedupe.ExistingTransactionRecord
import br.com.jotta.core.domain.dedupe.IncomingTransactionRecord
import br.com.jotta.core.domain.model.BackupDestination
import br.com.jotta.core.domain.model.BackupOperation
import br.com.jotta.core.domain.model.ClassificationInput
import br.com.jotta.core.domain.model.DuplicateStatus
import br.com.jotta.core.domain.model.EntityId
import br.com.jotta.core.domain.model.MerchantRule
import br.com.jotta.core.domain.model.RuleExplanation
import br.com.jotta.core.domain.model.RuleMatchType
import br.com.jotta.core.domain.model.RuleSource
import br.com.jotta.core.domain.model.ShoppingSessionStatus
import br.com.jotta.core.domain.model.SourceType
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionStatus
import br.com.jotta.core.domain.normalize.PtBrNormalizer
import br.com.jotta.core.domain.rules.DeclarativeKotlinRuleEngine
import br.com.jotta.core.domain.rules.RuleContext
import br.com.jotta.core.domain.rules.RuleEngine
import java.security.MessageDigest

data class IngestTransactionRequest(
    val accountId: String,
    val amountCents: Long,
    val direction: TransactionDirection,
    val occurredAtEpochMs: Long,
    val zoneOffsetMinutes: Int = -180,
    val counterpartyRaw: String,
    val notes: String? = null,
    val sourceType: SourceType,
    val externalId: String? = null,
    val payloadHash: String,
    val confidenceMilli: Int = 1_000,
    val rawMetadataJson: String? = null,
    val manualCategoryId: String? = null,
    val manualSubcategoryId: String? = null,
    val initialStatus: TransactionStatus = TransactionStatus.CONFIRMED,
)

sealed interface IngestResult {
    data class Inserted(
        val transactionId: String,
        val duplicateCandidatesCreated: Int,
    ) : IngestResult

    data class DiscardedExactDuplicate(
        val matchedTransactionId: String,
    ) : IngestResult
}

/**
 * Coordinates atomic writes, hybrid deduplication, RuleEngine classification and loss-free
 * duplicate merging over [JotaDatabase].
 */
class JotaRepository(
    private val db: JotaDatabase,
    private val ruleEngine: RuleEngine = DeclarativeKotlinRuleEngine(),
) {
    suspend fun ingestTransaction(
        request: IngestTransactionRequest,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): IngestResult {
        require(request.amountCents > 0L) { "amountCents must be positive" }
        val counterpartyNorm = PtBrNormalizer.normalizeCounterparty(request.counterpartyRaw)
        val fingerprint = sha256Hex(
            "${request.accountId}|${request.direction.name}|${request.amountCents}|" +
                "${request.occurredAtEpochMs / 86_400_000L}|$counterpartyNorm",
        )

        return db.withTransaction {
            val allTransactions = db.transactionDao().listAll()
            val allSourcesByTx = db.transactionSourceDao().listAll().groupBy { it.transactionId }
            val existingRecords = allTransactions.map { tx ->
                ExistingTransactionRecord(
                    transactionId = tx.id,
                    accountId = tx.accountId,
                    amountCents = tx.amountCents,
                    direction = TransactionDirection.valueOf(tx.direction),
                    occurredAtEpochMs = tx.occurredAtEpochMs,
                    counterpartyNorm = tx.counterpartyNorm,
                    status = TransactionStatus.valueOf(tx.status),
                    sources = allSourcesByTx[tx.id].orEmpty().map { src ->
                        ExistingSourceRef(
                            sourceType = SourceType.valueOf(src.sourceType),
                            externalId = src.externalId,
                            payloadHash = src.payloadHash,
                        )
                    },
                )
            }

            val decision = Deduplicator.evaluate(
                incoming = IncomingTransactionRecord(
                    sourceType = request.sourceType,
                    externalId = request.externalId,
                    payloadHash = request.payloadHash,
                    accountId = request.accountId,
                    amountCents = request.amountCents,
                    direction = request.direction,
                    occurredAtEpochMs = request.occurredAtEpochMs,
                    counterpartyNorm = counterpartyNorm,
                ),
                existing = existingRecords,
            )

            if (decision is DeduplicationDecision.ExactDuplicate) {
                return@withTransaction IngestResult.DiscardedExactDuplicate(decision.matchedTransactionId)
            }

            val enabledRules = db.merchantRuleDao().listEnabled().map { entity ->
                MerchantRule(
                    id = entity.id,
                    pattern = entity.pattern,
                    matchType = RuleMatchType.valueOf(entity.matchType),
                    categoryId = entity.categoryId,
                    subcategoryId = entity.subcategoryId,
                    source = RuleSource.valueOf(entity.source),
                    priority = entity.priority,
                    hitCount = entity.hitCount,
                    isEnabled = entity.isEnabled,
                )
            }
            val classification = ruleEngine.classify(
                input = ClassificationInput(
                    counterpartyRaw = request.counterpartyRaw,
                    counterpartyNorm = counterpartyNorm,
                    direction = request.direction,
                    amountCents = request.amountCents,
                    manualCategoryId = request.manualCategoryId,
                    manualSubcategoryId = request.manualSubcategoryId,
                    notes = request.notes,
                ),
                context = RuleContext(rules = enabledRules),
            )
            classification.explanation.ruleId?.let { matchedRuleId ->
                if (enabledRules.any { it.id == matchedRuleId }) {
                    db.merchantRuleDao().incrementHitCount(matchedRuleId, nowEpochMs)
                }
            }

            val txId = EntityId.newUuidV4()
            db.transactionDao().upsert(
                TransactionEntity(
                    id = txId,
                    accountId = request.accountId,
                    categoryId = classification.categoryId,
                    subcategoryId = classification.subcategoryId,
                    amountCents = request.amountCents,
                    direction = request.direction.name,
                    status = request.initialStatus.name,
                    occurredAtEpochMs = request.occurredAtEpochMs,
                    zoneOffsetMinutes = request.zoneOffsetMinutes,
                    counterpartyRaw = request.counterpartyRaw,
                    counterpartyNorm = counterpartyNorm,
                    notes = request.notes,
                    dedupeFingerprint = fingerprint,
                    explanationJson = encodeExplanationJson(classification.explanation),
                    mergedIntoId = null,
                    createdAt = nowEpochMs,
                    updatedAt = nowEpochMs,
                ),
            )

            db.transactionSourceDao().insert(
                TransactionSourceEntity(
                    id = EntityId.newUuidV4(),
                    transactionId = txId,
                    sourceType = request.sourceType.name,
                    externalId = request.externalId,
                    payloadHash = request.payloadHash,
                    confidenceMilli = request.confidenceMilli,
                    rawMetadataJson = request.rawMetadataJson,
                    ingestedAt = nowEpochMs,
                ),
            )

            var dupCount = 0
            if (decision is DeduplicationDecision.ProbableDuplicate) {
                for (match in decision.candidates) {
                    val inserted = db.duplicateCandidateDao().insertIgnore(
                        DuplicateCandidateEntity(
                            id = EntityId.newUuidV4(),
                            primaryTxId = match.existingTransactionId,
                            candidateTxId = txId,
                            scoreMilli = match.scoreMilli,
                            reasonCode = match.reasonCode.name,
                            status = DuplicateStatus.OPEN.name,
                            createdAt = nowEpochMs,
                            resolvedAt = null,
                        ),
                    )
                    if (inserted != -1L) dupCount++
                }
            }

            IngestResult.Inserted(transactionId = txId, duplicateCandidatesCreated = dupCount)
        }
    }

    /**
     * Atomically merges two duplicate transactions without losing any provenance sources or OCR
     * shopping session items.
     */
    suspend fun mergeDuplicatePair(
        duplicateCandidateId: String,
        keepPrimary: Boolean = true,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Boolean = db.withTransaction {
        val candidate = db.duplicateCandidateDao().getById(duplicateCandidateId) ?: return@withTransaction false
        val canonicalId = if (keepPrimary) candidate.primaryTxId else candidate.candidateTxId
        val absorbedId = if (keepPrimary) candidate.candidateTxId else candidate.primaryTxId

        db.transactionSourceDao().reassignTransaction(
            fromTransactionId = absorbedId,
            targetTransactionId = canonicalId,
        )
        db.shoppingSessionDao().reassignTransaction(
            oldTransactionId = absorbedId,
            newTransactionId = canonicalId,
        )
        db.transactionDao().updateStatusAndMerge(
            id = absorbedId,
            status = TransactionStatus.MERGED.name,
            mergedIntoId = canonicalId,
            updatedAt = nowEpochMs,
        )
        db.duplicateCandidateDao().updateStatus(
            id = duplicateCandidateId,
            status = DuplicateStatus.MERGED.name,
            resolvedAt = nowEpochMs,
        )
        true
    }

    suspend fun resolveDuplicateStatus(
        duplicateCandidateId: String,
        resolution: DuplicateStatus,
        nowEpochMs: Long = System.currentTimeMillis(),
    ) {
        require(resolution == DuplicateStatus.KEPT_BOTH || resolution == DuplicateStatus.IGNORED) {
            "Use mergeDuplicatePair() for MERGED resolution"
        }
        db.duplicateCandidateDao().updateStatus(
            id = duplicateCandidateId,
            status = resolution.name,
            resolvedAt = nowEpochMs,
        )
    }

    /**
     * Consolidates an open [ShoppingSessionEntity] into a single transaction linked via
     * `OCR_SESSION` source.
     */
    suspend fun finalizeShoppingSession(
        sessionId: String,
        accountId: String,
        categoryId: String,
        subcategoryId: String?,
        zoneOffsetMinutes: Int = -180,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): String? = db.withTransaction {
        val session = db.shoppingSessionDao().getById(sessionId) ?: return@withTransaction null
        val items = db.shoppingSessionDao().listItems(sessionId)
        val totalCents = items.sumOf { it.lineTotalCents }
        if (totalCents <= 0L) return@withTransaction null

        val storeName = session.storeName?.takeIf { it.isNotBlank() } ?: "Compra Mercado"
        val ingest = ingestTransaction(
            request = IngestTransactionRequest(
                accountId = accountId,
                amountCents = totalCents,
                direction = TransactionDirection.EXPENSE,
                occurredAtEpochMs = nowEpochMs,
                zoneOffsetMinutes = zoneOffsetMinutes,
                counterpartyRaw = storeName,
                notes = "${items.size} itens escaneados",
                sourceType = SourceType.OCR_SESSION,
                externalId = session.id,
                payloadHash = sha256Hex("OCR_SESSION|${session.id}|$totalCents|${items.size}"),
                manualCategoryId = categoryId,
                manualSubcategoryId = subcategoryId,
            ),
            nowEpochMs = nowEpochMs,
        )
        val txId = when (ingest) {
            is IngestResult.Inserted -> ingest.transactionId
            is IngestResult.DiscardedExactDuplicate -> ingest.matchedTransactionId
        }
        db.shoppingSessionDao().finalizeSession(
            id = session.id,
            totalCents = totalCents,
            status = ShoppingSessionStatus.COMPLETED.name,
            transactionId = txId,
            finishedAt = nowEpochMs,
        )
        txId
    }

    suspend fun recordLearnedRule(
        pattern: String,
        categoryId: String,
        subcategoryId: String?,
        source: RuleSource = RuleSource.LEARNED,
        priority: Int = 50,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): String {
        val id = EntityId.newUuidV4()
        val normalized = PtBrNormalizer.normalizeCounterparty(pattern)
        db.merchantRuleDao().upsert(
            MerchantRuleEntity(
                id = id,
                pattern = normalized,
                matchType = RuleMatchType.EXACT_NORM.name,
                categoryId = categoryId,
                subcategoryId = subcategoryId,
                source = source.name,
                priority = priority,
                hitCount = 1,
                isEnabled = true,
                updatedAt = nowEpochMs,
            ),
        )
        return id
    }

    suspend fun recordBackupHistory(
        operation: BackupOperation,
        destination: BackupDestination,
        fileName: String,
        sha256Hex: String,
        schemaVersion: Int,
        appVersion: String,
        byteSize: Long,
        createdAt: Long = System.currentTimeMillis(),
    ) {
        db.backupHistoryDao().insert(
            BackupHistoryEntity(
                id = EntityId.newUuidV4(),
                operation = operation.name,
                destination = destination.name,
                fileName = fileName,
                sha256Hex = sha256Hex,
                schemaVersion = schemaVersion,
                appVersion = appVersion,
                byteSize = byteSize,
                createdAt = createdAt,
            ),
        )
    }

    companion object {
        fun sha256Hex(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            return buildString(digest.size * 2) {
                for (byte in digest) {
                    val v = byte.toInt() and 0xFF
                    append("0123456789abcdef"[v ushr 4])
                    append("0123456789abcdef"[v and 0x0F])
                }
            }
        }

        internal fun encodeExplanationJson(explanation: RuleExplanation): String {
            val ruleIdJson = explanation.ruleId?.let { "\"${escapeJson(it)}\"" } ?: "null"
            val tokenJson = explanation.matchedToken?.let { "\"${escapeJson(it)}\"" } ?: "null"
            return "{" +
                "\"ruleId\":$ruleIdJson," +
                "\"source\":\"${escapeJson(explanation.source.name)}\"," +
                "\"matchedToken\":$tokenJson," +
                "\"reasonText\":\"${escapeJson(explanation.reasonText)}\"" +
                "}"
        }

        private fun escapeJson(value: String): String = buildString(value.length + 8) {
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(ch)
                }
            }
        }
    }
}
