package br.com.cido.core.data.repository

import kotlinx.coroutines.ensureActive

import br.com.cido.core.data.local.entity.ProductAliasEntity
import br.com.cido.core.data.local.entity.CatalogProductEntity
import br.com.cido.core.data.local.entity.ProductPriceObservationEntity
import androidx.room.withTransaction
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.entity.BackupHistoryEntity
import br.com.cido.core.data.local.entity.DuplicateCandidateEntity
import br.com.cido.core.data.local.entity.InstallmentEntryEntity
import br.com.cido.core.data.local.entity.InstallmentPlanEntity
import br.com.cido.core.data.local.entity.MerchantRuleEntity
import br.com.cido.core.data.local.entity.RecurringBillEntity
import br.com.cido.core.data.local.entity.RecurringOccurrenceEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.data.local.entity.TransactionSourceEntity
import br.com.cido.core.domain.card.CardBillingConfig
import br.com.cido.core.domain.card.InstallmentEngine
import br.com.cido.core.domain.card.InstallmentEntryStatus
import br.com.cido.core.domain.card.InstallmentPlanStatus
import br.com.cido.core.domain.recurring.OccurrenceStatus
import br.com.cido.core.domain.recurring.RecurrenceFrequency
import br.com.cido.core.domain.recurring.RecurrenceSeriesStatus
import br.com.cido.core.domain.recurring.RecurringBillSpec
import br.com.cido.core.domain.recurring.RecurringEngine
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import br.com.cido.core.domain.dedupe.DeduplicationDecision
import br.com.cido.core.domain.dedupe.Deduplicator
import br.com.cido.core.domain.dedupe.ExistingSourceRef
import br.com.cido.core.domain.dedupe.ExistingTransactionRecord
import br.com.cido.core.domain.dedupe.IncomingTransactionRecord
import br.com.cido.core.domain.model.BackupDestination
import br.com.cido.core.domain.model.BackupOperation
import br.com.cido.core.domain.model.ClassificationInput
import br.com.cido.core.domain.model.DuplicateStatus
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.MerchantRule
import br.com.cido.core.domain.model.RuleExplanation
import br.com.cido.core.domain.model.RuleMatchType
import br.com.cido.core.domain.model.RuleSource
import br.com.cido.core.domain.model.ShoppingSessionStatus
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.tax.BrazilianTaxIdValidator
import br.com.cido.core.domain.tax.TaxDeductibleKind
import br.com.cido.core.domain.json.RuleExplanationJson
import br.com.cido.core.domain.price.BarcodeClassification
import br.com.cido.core.domain.price.BarcodeClassifier
import br.com.cido.core.domain.price.EanSeedCatalog
import br.com.cido.core.domain.price.EanSeedResolver
import br.com.cido.core.domain.price.ProductIdentityParser
import br.com.cido.core.domain.price.ProductMeasureSignature
import br.com.cido.core.domain.price.ProductNameConfidence
import br.com.cido.core.domain.price.DosageUnit
import br.com.cido.core.domain.rules.HornClauseRuleEngine
import br.com.cido.core.domain.rules.RuleContext
import br.com.cido.core.domain.rules.RuleEngine
import br.com.cido.core.domain.time.ClockProvider
import br.com.cido.core.domain.time.SystemClockProvider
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
    val taxDeductibleKind: String? = null,
    val providerTaxId: String? = null,
    val taxBeneficiaryName: String? = null,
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
 * duplicate merging over [CidoDatabase].
 */
class CidoRepository(
    private val db: CidoDatabase,
    private val ruleEngine: RuleEngine = HornClauseRuleEngine(),
    private val clockProvider: ClockProvider = SystemClockProvider,
) {
    suspend fun catalogProduct(key: String) = db.catalogDao().product(key)

    suspend fun learnedProduct(key: String) =
        db.catalogDao().confirmedAlias(key) ?: catalogProduct(key)?.takeIf { it.confirmedByUser }

    /**
     * Copy-on-use resolution for global GS1 EAN/GTIN barcodes.
     *
     * Queries Room first, then falls back to the read-only offline [eanSeedCatalog] (`br_ean_seed.bin`)
     * without ever bulk-loading seed rows into SQLCipher. When an observed shelf label or receipt
     * carries a diverging physical measure for the same EAN (manufacturer shrinkflation, e.g. `90g`
     * -> `80g`), the observed measure always wins: any previous row holding that EAN has `eanGtin`
     * detached to `null` (preserving historical prices for the old size) while the new SKU receives
     * the EAN cleanly under the partial unique index.
     */
    suspend fun resolveOrMaterializeByEan(
        rawEanOrGtin: String,
        eanSeedCatalog: EanSeedCatalog? = null,
        observedLabel: String? = null,
        observedBrand: String? = null,
        knownUserBrands: Set<String> = emptySet(),
        isPerKgHint: Boolean = false,
        confirmedByUser: Boolean = false,
        nowEpochMs: Long = clockProvider.nowEpochMs(),
    ): CatalogProductEntity? = db.withTransaction {
        val classified = BarcodeClassifier.classify(rawEanOrGtin)
        if (classified !is BarcodeClassification.GlobalGtin) return@withTransaction null
        val ean = classified.storageCode

        val obsParsed = observedLabel?.trim()?.takeIf { it.isNotEmpty() }?.let {
            ProductIdentityParser.parse(
                rawLabel = it,
                explicitBrand = observedBrand,
                knownUserBrands = knownUserBrands,
                isPerKgHint = isPerKgHint,
            )
        }

        val existingByEan = db.catalogDao().findByEanGtin(ean)
        if (existingByEan != null) {
            val existingMeasure = ProductMeasureSignature(
                dosageMcg = existingByEan.dosageMcg,
                dosageUnit = existingByEan.dosageUnit?.let { runCatching { DosageUnit.valueOf(it) }.getOrNull() },
                massMg = existingByEan.massMg,
                volumeMicroL = existingByEan.volumeMicroL,
                packCount = existingByEan.packCount,
                isPerKg = existingByEan.isPerKg,
            )
            val obsHasExplicit = obsParsed?.measureSignature?.hasExplicitMeasure == true
            val shrinkflationDivergence = obsHasExplicit &&
                existingMeasure.hasExplicitMeasure &&
                !obsParsed!!.measureSignature.isStrictlyComparableWith(existingMeasure)
            if (!shrinkflationDivergence) {
                return@withTransaction existingByEan
            }
            // Detach EAN from the historical size so both price series stay separated & valid.
            db.catalogDao().save(existingByEan.copy(eanGtin = null, updatedAt = nowEpochMs))
        }

        val seed = eanSeedCatalog?.lookupByGtin(classified.gtinLong)
        val displayTitle: String
        val brandDisplay: String?
        val identity = if (seed != null) {
            val merged = EanSeedResolver.mergeWithObservation(
                seed = seed,
                observedLabel = observedLabel,
                observedBrand = observedBrand,
                knownUserBrands = knownUserBrands,
                isPerKgHint = isPerKgHint,
            )
            displayTitle = merged.displayTitle
            brandDisplay = merged.brandDisplay
            merged.identity
        } else {
            val parsed = obsParsed ?: return@withTransaction null
            displayTitle = parsed.displayName
            brandDisplay = observedBrand?.trim()?.takeIf { it.isNotEmpty() } ?: parsed.brandRaw
            parsed
        }

        val canonicalKey = identity.canonicalProductKey.ifBlank { "ean:$ean" }
        val measure = identity.measureSignature
        val existingByKey = db.catalogDao().product(canonicalKey)
        val product = if (existingByKey != null) {
            existingByKey.copy(
                eanGtin = existingByKey.eanGtin ?: ean,
                confirmedByUser = existingByKey.confirmedByUser || confirmedByUser,
                updatedAt = nowEpochMs,
            )
        } else {
            val confidence = ProductNameConfidence.evaluate(displayTitle, brandDisplay, confirmedByUser)
            CatalogProductEntity(
                id = EntityId.newUuidV4(),
                canonicalKey = canonicalKey,
                displayTitle = displayTitle,
                brandDisplay = brandDisplay,
                brandNorm = identity.brandNorm,
                massMg = measure.massMg,
                volumeMicroL = measure.volumeMicroL,
                packCount = measure.packCount,
                dosageMcg = measure.dosageMcg,
                dosageUnit = measure.dosageUnit?.name,
                isPerKg = measure.isPerKg,
                needsNameReview = confidence == ProductNameConfidence.LOW_CONFIDENCE,
                confirmedByUser = confirmedByUser,
                createdAt = nowEpochMs,
                updatedAt = nowEpochMs,
                eanGtin = ean,
            )
        }
        db.catalogDao().save(product)
        product
    }

    suspend fun confirmProduct(sourceKey: String, product: CatalogProductEntity) = db.withTransaction {
        val updated = product.copy(confirmedByUser = true, needsNameReview = false)
        db.catalogDao().save(updated)
        if (sourceKey.isNotBlank() && sourceKey != product.canonicalKey) {
            db.productAliasDao().upsert(ProductAliasEntity(
                id = EntityId.newUuidV4(), sourceKey = sourceKey, targetKey = product.canonicalKey,
                relation = "SAME_PRODUCT", knownBrandNorm = product.brandNorm, createdAt = product.updatedAt,
            ))
        }
    }

    suspend fun saveCatalogPrices(product: CatalogProductEntity, prices: List<ProductPriceObservationEntity>) {
        require(prices.all { it.productId == product.id })
        db.withTransaction {
            db.catalogDao().save(product)
            db.catalogDao().savePrices(prices)
        }
    }

    suspend fun priceHistory(productId: String, tier: String, since: Long, storeNorm: String? = null) =
        if (storeNorm == null) db.catalogDao().history(productId, tier, since)
        else db.catalogDao().storeHistory(storeNorm, productId, tier, since)

    suspend fun ingestTransaction(
        request: IngestTransactionRequest,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): IngestResult {
        require(request.amountCents > 0L) { "amountCents must be positive" }
        return db.withTransaction {
            val cachedRules = loadEnabledRulesMutable()
            ingestSingleInTransaction(request, cachedRules, nowEpochMs)
        }
    }

    /**
     * Atomically ingests a batch of transactions (e.g., OFX/CSV import) inside a single Room
     * transaction, loading `merchant_rules` once and using indexed `O(log N)` deduplication
     * queries per row. Intra-batch duplicates are automatically detected against earlier inserts.
     */
    suspend fun ingestBatch(
        requests: List<IngestTransactionRequest>,
        nowEpochMs: Long = clockProvider.nowEpochMs(),
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): List<IngestResult> {
        if (requests.isEmpty()) return emptyList()
        requests.forEach { require(it.amountCents > 0L) { "amountCents must be positive" } }
        return db.withTransaction {
            val cachedRules = loadEnabledRulesMutable()
            onProgress(0, requests.size)
            requests.mapIndexed { index, request ->
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val result = ingestSingleInTransaction(request, cachedRules, nowEpochMs)
                onProgress(index + 1, requests.size)
                result
            }
        }
    }

    private suspend fun loadEnabledRulesMutable(): MutableList<MerchantRule> =
        db.merchantRuleDao().listEnabled().map { entity ->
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
        }.toMutableList()

    private suspend fun ingestSingleInTransaction(
        request: IngestTransactionRequest,
        cachedRules: MutableList<MerchantRule>,
        nowEpochMs: Long,
    ): IngestResult {
        val counterpartyNorm = PtBrNormalizer.normalizeCounterparty(request.counterpartyRaw)
        val fingerprint = sha256Hex(
            "${request.accountId}|${request.direction.name}|${request.amountCents}|" +
                "${request.occurredAtEpochMs / 86_400_000L}|$counterpartyNorm",
        )

        // 1. Exact deduplication via indexed SQL lookups (covers MERGED/IGNORED history too).
        if (!request.externalId.isNullOrBlank()) {
            db.transactionSourceDao()
                .findByExternalId(request.sourceType.name, request.externalId)
                ?.let { return IngestResult.DiscardedExactDuplicate(it.transactionId) }
        }
        if (request.payloadHash.isNotBlank()) {
            db.transactionSourceDao()
                .findTransactionIdByAccountAndPayloadHash(request.accountId, request.payloadHash)
                ?.let { return IngestResult.DiscardedExactDuplicate(it) }
        }

        // 2. Probable deduplication strictly within the indexed (amount, direction, +-48h) window.
        val minEpochMs = request.occurredAtEpochMs - Deduplicator.PROBABLE_WINDOW_MS
        val maxEpochMs = request.occurredAtEpochMs + Deduplicator.PROBABLE_WINDOW_MS
        val candidateEntities = db.transactionDao().listProbableDuplicateCandidates(
            amountCents = request.amountCents,
            direction = request.direction.name,
            minEpochMs = minEpochMs,
            maxEpochMs = maxEpochMs,
        )
        val candidateSourcesByTx = if (candidateEntities.isEmpty()) {
            emptyMap()
        } else {
            candidateEntities.map { it.id }
                .chunked(500)
                .flatMap { chunk -> db.transactionSourceDao().listForTransactions(chunk) }
                .groupBy { it.transactionId }
        }
        val existingRecords = candidateEntities.map { tx ->
            ExistingTransactionRecord(
                transactionId = tx.id,
                accountId = tx.accountId,
                amountCents = tx.amountCents,
                direction = TransactionDirection.valueOf(tx.direction),
                occurredAtEpochMs = tx.occurredAtEpochMs,
                counterpartyNorm = tx.counterpartyNorm,
                status = TransactionStatus.valueOf(tx.status),
                sources = candidateSourcesByTx[tx.id].orEmpty().map { src ->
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
            return IngestResult.DiscardedExactDuplicate(decision.matchedTransactionId)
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
            context = RuleContext(rules = cachedRules),
        )
        classification.explanation.ruleId?.let { matchedRuleId ->
            val idx = cachedRules.indexOfFirst { it.id == matchedRuleId }
            if (idx >= 0) {
                db.merchantRuleDao().incrementHitCount(matchedRuleId, nowEpochMs)
                val matched = cachedRules[idx]
                cachedRules[idx] = matched.copy(hitCount = matched.hitCount + 1)
            }
        }

        val txId = EntityId.newUuidV4()
        val effectiveTaxKind = if (request.direction == TransactionDirection.EXPENSE) {
            TaxDeductibleKind.fromStored(request.taxDeductibleKind)?.name
        } else {
            null
        }
        val effectiveTaxId = BrazilianTaxIdValidator.sanitizeIfValid(request.providerTaxId)
        val effectiveBeneficiary = if (effectiveTaxKind != null) {
            request.taxBeneficiaryName?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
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
                taxDeductibleKind = effectiveTaxKind,
                providerTaxId = effectiveTaxId,
                taxBeneficiaryName = effectiveBeneficiary,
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

        return IngestResult.Inserted(transactionId = txId, duplicateCandidatesCreated = dupCount)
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
        zoneOffsetMinutes: Int = clockProvider.currentOffsetMinutes(),
        nowEpochMs: Long = clockProvider.nowEpochMs(),
        linkedTransactionId: String? = null,
    ): String? = db.withTransaction {
        val session = db.shoppingSessionDao().getById(sessionId) ?: return@withTransaction null
        if (session.status == ShoppingSessionStatus.COMPLETED.name) return@withTransaction session.transactionId
        if (session.status != ShoppingSessionStatus.OPEN.name) return@withTransaction null
        val items = db.shoppingSessionDao().listItems(sessionId)
        val totalCents = items.sumOf { it.lineTotalCents }
        if (totalCents <= 0L) return@withTransaction null

        val storeName = session.storeName?.takeIf { it.isNotBlank() } ?: "Compra Mercado"
        val ingest = PaymentLedger(db, this).record(
            request = IngestTransactionRequest(
                accountId = accountId,
                amountCents = totalCents,
                direction = TransactionDirection.EXPENSE,
                occurredAtEpochMs = nowEpochMs,
                zoneOffsetMinutes = zoneOffsetMinutes,
                counterpartyRaw = storeName,
                notes = "${items.size} itens de mercado",
                sourceType = SourceType.OCR_SESSION,
                externalId = session.id,
                payloadHash = sha256Hex("OCR_SESSION|${session.id}|$totalCents|${items.size}"),
                manualCategoryId = categoryId,
                manualSubcategoryId = subcategoryId,
            ),
            linkedTransactionId = linkedTransactionId,
            now = nowEpochMs,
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
        db.catalogDao().setStore(session.id, session.storeName,
            session.storeName?.trim()?.lowercase()?.replace(Regex("\\s+"), " "))
        db.catalogDao().markPurchased(session.id)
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

    /**
     * Records a credit-card installment plan and its future (`OPEN`) entries without creating a
     * duplicate full-amount expense transaction on the purchase date.
     */
    suspend fun createInstallmentPlan(
        accountId: String,
        categoryId: String,
        description: String,
        totalAmountCents: Long,
        purchaseDate: LocalDate,
        totalInstallments: Int,
        startingInstallment: Int = 1,
        amountIsRemainingOnly: Boolean = false,
        notes: String? = null,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): String = db.withTransaction {
        val account = db.accountDao().getById(accountId)
            ?: throw IllegalArgumentException("Cartão não encontrado.")
        val closingDay = account.closingDay ?: 25
        val dueDay = account.dueDay ?: 5
        val config = CardBillingConfig(
            closingDay = closingDay,
            dueDay = dueDay,
            closingDayGoesToNextInvoice = account.closingDayGoesToNextInvoice,
        )
        val schedule = InstallmentEngine.generateSchedule(
            totalAmountCents = totalAmountCents,
            purchaseDate = purchaseDate,
            totalInstallments = totalInstallments,
            startingInstallment = startingInstallment,
            config = config,
            amountIsRemainingOnly = amountIsRemainingOnly,
        )
        val planId = EntityId.newUuidV4()
        db.installmentDao().upsertPlan(
            InstallmentPlanEntity(
                id = planId,
                accountId = accountId,
                categoryId = categoryId,
                description = description.trim(),
                totalAmountCents = totalAmountCents,
                totalInstallments = totalInstallments,
                startingInstallment = startingInstallment,
                purchaseDateIso = purchaseDate.toString(),
                status = InstallmentPlanStatus.ACTIVE.name,
                notes = notes?.trim()?.takeIf { it.isNotEmpty() },
                createdAt = nowEpochMs,
                updatedAt = nowEpochMs,
            ),
        )
        val entries = schedule.map { item ->
            InstallmentEntryEntity(
                id = EntityId.newUuidV4(),
                planId = planId,
                accountId = accountId,
                installmentNumber = item.installmentNumber,
                totalInstallments = item.totalInstallments,
                amountCents = item.amountCents,
                invoiceYearMonth = item.invoiceYearMonth.toString(),
                closingDateIso = item.closingDate.toString(),
                dueDateIso = item.dueDate.toString(),
                status = InstallmentEntryStatus.OPEN.name,
                updatedAt = nowEpochMs,
            )
        }
        db.installmentDao().upsertEntries(entries)
        planId
    }

    /**
     * Reconciles a single installment entry with an existing transaction (never creating a duplicate).
     */
    suspend fun reconcileInstallmentWithTransaction(
        entryId: String,
        transactionId: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Boolean = db.withTransaction {
        val dao = db.installmentDao()
        val entry = dao.getEntryById(entryId) ?: return@withTransaction false
        dao.upsertEntry(
            entry.copy(
                status = InstallmentEntryStatus.PAID.name,
                reconciledTransactionId = transactionId,
                paidAtEpochMs = nowEpochMs,
                updatedAt = nowEpochMs,
            ),
        )
        refreshPlanCompletionStatus(entry.planId, nowEpochMs)
        true
    }

    /**
     * Marks all `OPEN` entries of an invoice as `PAID`. If [existingTransactionId] is supplied,
     * links them without creating any new transaction; otherwise creates a single consolidated
     * invoice-payment transaction on [paymentAccountId] (idempotent when reopened).
     */
    suspend fun markInvoicePaid(
        accountId: String,
        invoiceYearMonth: String,
        existingTransactionId: String? = null,
        paymentAccountId: String = accountId,
        categoryId: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): String? = db.withTransaction {
        val dao = db.installmentDao()
        val openEntries = dao.listEntriesForInvoice(accountId, invoiceYearMonth)
            .filter { it.status == InstallmentEntryStatus.OPEN.name }
        if (openEntries.isEmpty()) return@withTransaction null

        val card = db.accountDao().getById(accountId)
        val totalCents = openEntries.sumOf { it.amountCents }
        val txId = if (existingTransactionId != null) {
            existingTransactionId
        } else {
            val ym = YearMonth.parse(invoiceYearMonth)
            val anchoredMs = ym.atDay(1).atTime(12, 0).atZone(clockProvider.zoneId()).toInstant().toEpochMilli()
            val externalKey = "INV|$accountId|$invoiceYearMonth"
            val ingest = ingestTransaction(
                request = IngestTransactionRequest(
                    accountId = paymentAccountId,
                    amountCents = totalCents,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = nowEpochMs.coerceAtLeast(anchoredMs),
                    zoneOffsetMinutes = clockProvider.currentOffsetMinutes(nowEpochMs.coerceAtLeast(anchoredMs)),
                    counterpartyRaw = "Fatura ${card?.name ?: "Cartão"} ($invoiceYearMonth)",
                    notes = "${openEntries.size} parcela(s) liquidada(s)",
                    sourceType = SourceType.MANUAL,
                    externalId = externalKey,
                    payloadHash = sha256Hex("$externalKey|$totalCents"),
                    manualCategoryId = categoryId,
                ),
                nowEpochMs = nowEpochMs,
            )
            when (ingest) {
                is IngestResult.Inserted -> ingest.transactionId
                is IngestResult.DiscardedExactDuplicate -> ingest.matchedTransactionId
            }
        }

        openEntries.forEach { entry ->
            dao.upsertEntry(
                entry.copy(
                    status = InstallmentEntryStatus.PAID.name,
                    reconciledTransactionId = txId,
                    paidAtEpochMs = nowEpochMs,
                    updatedAt = nowEpochMs,
                ),
            )
        }
        openEntries.map { it.planId }.distinct().forEach { planId ->
            refreshPlanCompletionStatus(planId, nowEpochMs)
        }
        txId
    }

    suspend fun updateFutureInstallments(
        planId: String,
        newPerOpenEntryCents: Long,
        nowEpochMs: Long = System.currentTimeMillis(),
    ) = db.withTransaction {
        require(newPerOpenEntryCents > 0L) { "newPerOpenEntryCents must be positive" }
        db.installmentDao().updateOpenEntriesAmount(planId, newPerOpenEntryCents, nowEpochMs)
    }

    suspend fun cancelFutureInstallments(
        planId: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ) = db.withTransaction {
        val dao = db.installmentDao()
        dao.cancelOpenEntriesForPlan(planId, nowEpochMs)
        val entries = dao.listEntriesForPlan(planId)
        val nextStatus = if (entries.any { it.status == InstallmentEntryStatus.PAID.name }) {
            InstallmentPlanStatus.COMPLETED.name
        } else {
            InstallmentPlanStatus.CANCELED.name
        }
        dao.updatePlanStatus(planId, nextStatus, nowEpochMs)
    }

    private suspend fun refreshPlanCompletionStatus(planId: String, nowEpochMs: Long) {
        val dao = db.installmentDao()
        val entries = dao.listEntriesForPlan(planId)
        val hasOpen = entries.any { it.status == InstallmentEntryStatus.OPEN.name }
        if (!hasOpen && entries.isNotEmpty()) {
            dao.updatePlanStatus(planId, InstallmentPlanStatus.COMPLETED.name, nowEpochMs)
        }
    }

    /**
     * Generates missing occurrences for active recurring bills in [targetMonth] without duplicating
     * periods. Pending forecasts never create transactions or move account balances.
     */
    suspend fun ensureRecurringOccurrencesForMonth(
        targetMonth: YearMonth,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Int = db.withTransaction {
        val dao = db.recurringDao()
        val activeBills = dao.listActiveBills()
        var created = 0
        for (bill in activeBills) {
            val spec = RecurringBillSpec(
                id = bill.id,
                amountCents = bill.amountCents,
                frequency = runCatching { RecurrenceFrequency.valueOf(bill.frequency) }.getOrDefault(RecurrenceFrequency.MONTHLY),
                dueDay = bill.dueDay,
                startDate = LocalDate.parse(bill.startDateIso),
                endDate = bill.endDateIso?.let(LocalDate::parse),
                status = runCatching { RecurrenceSeriesStatus.valueOf(bill.status) }.getOrDefault(RecurrenceSeriesStatus.ACTIVE),
                reminderDaysBefore = bill.reminderDaysBefore,
            )
            for (occ in RecurringEngine.generateOccurrencesForMonth(spec, targetMonth)) {
                val inserted = dao.insertOccurrenceIgnore(
                    RecurringOccurrenceEntity(
                        id = EntityId.newUuidV4(),
                        billId = occ.billId,
                        periodKey = occ.periodKey,
                        dueDateIso = occ.dueDate.toString(),
                        yearMonth = occ.yearMonth.toString(),
                        expectedAmountCents = occ.expectedAmountCents,
                        status = OccurrenceStatus.PENDING.name,
                        updatedAt = nowEpochMs,
                    ),
                )
                if (inserted != -1L) created++
            }
        }
        created
    }

    /**
     * Marks a recurring occurrence as `PAID` by reconciling it with an existing transaction or
     * creating exactly one confirmed expense transaction on the bill's linked account.
     */
    suspend fun markRecurringOccurrencePaid(
        occurrenceId: String,
        existingTransactionId: String? = null,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): String? = db.withTransaction {
        val dao = db.recurringDao()
        val occ = dao.getOccurrenceById(occurrenceId) ?: return@withTransaction null
        if (occ.status == OccurrenceStatus.PAID.name) return@withTransaction occ.reconciledTransactionId
        val bill = dao.getBillById(occ.billId) ?: return@withTransaction null

        val txId = if (existingTransactionId != null) {
            existingTransactionId
        } else {
            val externalKey = "REC|${bill.id}|${occ.periodKey}"
            val ingest = ingestTransaction(
                request = IngestTransactionRequest(
                    accountId = bill.accountId,
                    amountCents = occ.expectedAmountCents,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = nowEpochMs,
                    zoneOffsetMinutes = clockProvider.currentOffsetMinutes(nowEpochMs),
                    counterpartyRaw = bill.name,
                    notes = "Conta fixa (${occ.periodKey})",
                    sourceType = SourceType.MANUAL,
                    externalId = externalKey,
                    payloadHash = sha256Hex("$externalKey|${occ.expectedAmountCents}"),
                    manualCategoryId = bill.categoryId,
                ),
                nowEpochMs = nowEpochMs,
            )
            when (ingest) {
                is IngestResult.Inserted -> ingest.transactionId
                is IngestResult.DiscardedExactDuplicate -> ingest.matchedTransactionId
            }
        }

        dao.upsertOccurrence(
            occ.copy(
                status = OccurrenceStatus.PAID.name,
                reconciledTransactionId = txId,
                paidAtEpochMs = nowEpochMs,
                updatedAt = nowEpochMs,
            ),
        )
        txId
    }

    /**
     * Pausing or ending a recurring series preserves all prior `PAID` occurrences and only
     * cancels pending ones when ending.
     */
    suspend fun setRecurringBillStatus(
        billId: String,
        newStatus: RecurrenceSeriesStatus,
        nowEpochMs: Long = System.currentTimeMillis(),
    ) = db.withTransaction {
        val dao = db.recurringDao()
        dao.updateBillStatus(billId, newStatus.name, nowEpochMs)
        if (newStatus == RecurrenceSeriesStatus.ENDED) {
            dao.cancelPendingOccurrencesForBill(billId, nowEpochMs)
        }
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

        fun encodeExplanationJson(explanation: RuleExplanation): String =
            RuleExplanationJson.encode(explanation)
    }
}
