package br.com.cido.ui.state

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.entity.CatalogProductEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.data.local.entity.ProductAliasEntity
import br.com.cido.core.data.local.entity.ProductPriceObservationEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.local.entity.StoreProductCodeEntity
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.data.repository.IngestResult
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.data.repository.Purchase
import br.com.cido.core.data.repository.PaymentLedger
import br.com.cido.core.data.repository.PurchaseEdit
import br.com.cido.core.data.repository.PurchaseEditor
import br.com.cido.core.data.repository.RemovedItem
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.ExactMoneyMath
import br.com.cido.core.domain.model.OcrPriceCandidate
import br.com.cido.core.domain.model.PriceKind
import br.com.cido.core.domain.model.ShoppingSessionStatus
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.price.BarcodeClassification
import br.com.cido.core.domain.price.BarcodeClassifier
import br.com.cido.core.domain.price.DosageUnit
import br.com.cido.core.domain.price.EanSeedRecord
import br.com.cido.core.domain.price.EanSeedResolver
import br.com.cido.core.domain.price.ParsedProductIdentity
import br.com.cido.core.domain.price.ProductAliasRelation
import br.com.cido.core.domain.price.ProductIdentityParser
import br.com.cido.core.domain.price.ProductNameConfidence
import br.com.cido.core.domain.price.ShelfLabelDraft
import br.com.cido.core.domain.receipt.ParsedFullReceipt
import br.com.cido.core.domain.receipt.ParsedReceiptLineItem
import br.com.cido.di.AppContainer
import br.com.cido.di.withDatabaseAccess
import br.com.cido.di.flatMapDatabaseLatest
import br.com.cido.widget.CidoBalanceWidgetProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

@OptIn(ExperimentalCoroutinesApi::class)
class MarketScannerViewModel(
    private val container: AppContainer,
    private val savedStateHandle: SavedStateHandle,
    private val messageBus: UiMessageBus,
) : ViewModel() {
    private val dbGen = container.databaseGeneration
    val paymentReview by lazy { PaymentReviewController(container, viewModelScope) }
    val marketForm by lazy { MarketDraftController(container, viewModelScope) }

    val marketPageName: StateFlow<String> = savedStateHandle.getStateFlow(
        KEY_MARKET_PAGE,
        DEFAULT_MARKET_PAGE,
    )
    val checkoutOpen: StateFlow<Boolean> = savedStateHandle.getStateFlow(KEY_CHECKOUT_OPEN, false)

    val categories: Flow<List<CategoryEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.categoryDao().observeActive()
    }
    val openShoppingSession: Flow<ShoppingSessionEntity?> = dbGen.flatMapDatabaseLatest(container) {
        container.database.shoppingSessionDao().observeCurrentOpen()
    }
    val cancelledShoppingSession: Flow<ShoppingSessionEntity?> = dbGen.flatMapDatabaseLatest(container) {
        container.database.shoppingSessionDao().lastCancelled()
    }
    val openShoppingItems: Flow<List<ShoppingSessionItemEntity>> = openShoppingSession.flatMapDatabaseLatest(container) { session ->
        if (session == null) flowOf(emptyList()) else observeShoppingItems(session.id)
    }

    fun observeShoppingItems(sessionId: String): Flow<List<ShoppingSessionItemEntity>> =
        dbGen.flatMapDatabaseLatest(container) {
            container.database.shoppingSessionDao().observeItems(sessionId)
        }

    fun setMarketPageName(pageName: String) {
        savedStateHandle[KEY_MARKET_PAGE] = pageName
    }

    fun setCheckoutOpen(open: Boolean) {
        savedStateHandle[KEY_CHECKOUT_OPEN] = open
    }

    suspend fun updateProfile(transform: (LocalProfileEntity) -> LocalProfileEntity) =
        ProfilePreferencesUpdater.updateProfile(container, transform)

    private fun purchaseEditor(): PurchaseEditor = PurchaseEditor(
        db = container.database,
        eanSeedCatalog = container.eanSeedCatalog,
        pdvLexicon = container.pdvLexicon,
    )

    val pdvLexicon get() = container.pdvLexicon

    suspend fun enrichReceiptForStore(
        storeName: String?,
        receipt: ParsedFullReceipt,
    ): Pair<ParsedFullReceipt, Map<String, String>> = withDatabaseAccess(container) {
        purchaseEditor().enrichReceiptForStore(storeName, receipt)
    }

    suspend fun planPurchase(sessionId: String, json: String) = withDatabaseAccess(container) {
        purchaseEditor().plan(sessionId, json)
    }

    suspend fun setPurchaseBudget(sessionId: String, cents: Long?) = withDatabaseAccess(container) {
        purchaseEditor().budget(sessionId, cents)
    }

    suspend fun restoreCancelledSession(sessionId: String) = withDatabaseAccess(container) {
        purchaseEditor().restore(sessionId)
    }

    suspend fun removeDraftItem(item: ShoppingSessionItemEntity): RemovedItem = withDatabaseAccess(container) {
        purchaseEditor().remove(item)
    }

    suspend fun undoRemoveDraftItem(removed: RemovedItem) = withDatabaseAccess(container) {
        purchaseEditor().undo(removed)
    }

    suspend fun addDraftItem(sessionId: String, edit: PurchaseEdit, itemId: String? = null): String = withDatabaseAccess(container) {
        purchaseEditor().addDraft(sessionId, edit, itemId)
    }

    suspend fun editDraftItem(item: ShoppingSessionItemEntity, edit: PurchaseEdit) = withDatabaseAccess(container) {
        purchaseEditor().editDraft(item, edit)
    }

    suspend fun recentPurchases(): List<ShoppingSessionEntity> = withDatabaseAccess(container) {
        purchaseEditor().recent()
    }

    suspend fun loadPurchase(txId: String): Purchase? = withDatabaseAccess(container) {
        purchaseEditor().load(txId)
    }

    suspend fun applyReceiptToPurchase(
        before: Purchase,
        receipt: ParsedFullReceipt,
        accessKey: String?,
    ) = withDatabaseAccess(container) {
        purchaseEditor().applyReceipt(before, receipt, accessKey)
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
    }

    suspend fun getOrCreateOpenShoppingSession(storeName: String? = null): String =
        withDatabaseAccess(container) {
            container.database.withTransaction {
                val dao = container.database.shoppingSessionDao()
                val now = container.clockProvider.nowEpochMs()
                val existing = dao.current()
                if (existing != null) {
                    if (!storeName.isNullOrBlank() && existing.storeName != storeName.trim()) {
                        dao.updateStoreName(existing.id, storeName.trim())
                    }
                    return@withTransaction existing.id
                }
                val id = EntityId.newUuidV4()
                dao.upsertSession(
                    ShoppingSessionEntity(
                        id = id,
                        storeName = storeName?.trim()?.takeIf { it.isNotEmpty() },
                        status = ShoppingSessionStatus.OPEN.name,
                        totalCents = 0L,
                        startedAt = now,
                    ),
                )
                id
            }
        }

    suspend fun updateShoppingSessionStoreName(sessionId: String, storeName: String) =
        withDatabaseAccess(container) {
            container.database.shoppingSessionDao()
                .updateStoreName(sessionId, storeName.trim().takeIf { it.isNotEmpty() })
        }

    suspend fun learnedProduct(key: String) = withDatabaseAccess(container) {
        container.repository.learnedProduct(key)
    }

    /**
     * Read-only lookup for shelf barcode scans: queries Room first, then the compact offline
     * `br_ean_seed.bin` index (copy-on-use — never writes to SQLCipher until the user confirms).
     * Applies [EanSeedResolver.mergeWithObservation] so an observed shelf measure always beats a
     * stale seed measure (anti-shrinkflation).
     */
    suspend fun resolveShelfGtinDraft(
        classified: BarcodeClassification.GlobalGtin,
        rawDraft: ShelfLabelDraft?,
        knownUserBrands: Set<String> = emptySet(),
    ): ShelfLabelDraft? = withDatabaseAccess(container) {
        val existing = container.database.catalogDao().findByEanGtin(classified.storageCode)
        val seedRecord = if (existing != null) {
            EanSeedRecord(
                gtin = classified.storageCode,
                gtinLong = classified.gtinLong,
                displayTitle = existing.displayTitle,
                brandDisplay = existing.brandDisplay,
                massMg = existing.massMg,
                volumeMicroL = existing.volumeMicroL,
                dosageMcg = existing.dosageMcg,
                dosageUnit = existing.dosageUnit?.let { raw -> runCatching { DosageUnit.valueOf(raw) }.getOrNull() },
                packCount = existing.packCount,
            )
        } else {
            container.eanSeedCatalog.lookupByGtin(classified.gtinLong)
        } ?: return@withDatabaseAccess null

        val merged = EanSeedResolver.mergeWithObservation(
            seed = seedRecord,
            observedLabel = rawDraft?.productName,
            observedBrand = rawDraft?.brand,
            knownUserBrands = knownUserBrands,
            isPerKgHint = rawDraft?.identity?.measureSignature?.isPerKg == true,
        )
        ShelfLabelDraft(
            productName = merged.displayTitle,
            brand = merged.brandDisplay,
            identity = merged.identity,
        )
    }

    /**
     * Looks up a previously learned store-scoped internal PLU / scale product code for [storeName].
     */
    suspend fun resolveShelfScaleProduct(
        storeName: String?,
        internalCode: String,
    ): CatalogProductEntity? = withDatabaseAccess(container) {
        val storeNorm = PurchaseEditor.normalizeStoreName(storeName) ?: return@withDatabaseAccess null
        container.database.catalogDao().findProductByStoreCode(storeNorm, internalCode)
    }

    suspend fun addShoppingSessionItem(
        sessionId: String,
        label: String,
        unitPriceCents: Long,
        quantityMilli: Long,
        priceKind: PriceKind,
        minQtyMilli: Long = ExactMoneyMath.MILLI_SCALE,
        candidates: List<OcrPriceCandidate> = emptyList(),
        identity: ParsedProductIdentity? = null,
        originalKey: String? = null,
        nameEdited: Boolean = false,
        eanGtin: String? = null,
        storeInternalCode: String? = null,
        itemId: String = EntityId.newUuidV4(),
    ): String = withDatabaseAccess(container) {
        require(unitPriceCents > 0L) { "unitPriceCents must be positive" }
        require(quantityMilli > 0L) { "quantityMilli must be positive" }
        val dao = container.database.shoppingSessionDao()

        val validatedEanGtin = eanGtin?.takeIf { BarcodeClassifier.classify(it) is BarcodeClassification.GlobalGtin }
        val validatedInternalCode = if (validatedEanGtin == null) {
            storeInternalCode?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }

        val lineTotalCents = ExactMoneyMath.lineTotalCents(unitPriceCents, quantityMilli)
        val cleanLabel = label.trim().ifEmpty { "Item" }
        val resolvedIdentity = identity ?: ProductIdentityParser.parse(
            rawLabel = cleanLabel,
            isPerKgHint = priceKind == PriceKind.PER_KG,
        )
        val measure = resolvedIdentity.measureSignature
        val now = container.clockProvider.nowEpochMs()
        val item = ShoppingSessionItemEntity(
            id = itemId,
            sessionId = sessionId,
            label = cleanLabel,
            unitPriceCents = unitPriceCents,
            quantityMilli = quantityMilli,
            lineTotalCents = lineTotalCents,
            priceKind = priceKind.name,
            minQtyMilli = minQtyMilli,
            ocrCandidatesJson = CidoUiFormatters.encodeOcrCandidatesJson(candidates),
            brandRaw = resolvedIdentity.brandRaw,
            brandNorm = resolvedIdentity.brandNorm,
            canonicalProductKey = resolvedIdentity.canonicalProductKey,
            dosageMcg = measure.dosageMcg,
            dosageUnit = measure.dosageUnit?.name,
            massMg = measure.massMg,
            volumeMicroL = measure.volumeMicroL,
            packCount = measure.packCount,
            isPerKg = measure.isPerKg,
            createdAt = now,
            eanGtin = validatedEanGtin,
            storeInternalCode = validatedInternalCode,
        )
        container.database.withTransaction {
            val session = requireNotNull(dao.current())
            check(session.id == sessionId)
            val existingItem = dao.getItemById(itemId)
            if (existingItem != null) {
                require(existingItem.sessionId == sessionId) { "O item já pertence a outra compra." }
                return@withTransaction
            }
            val key = item.canonicalProductKey.ifBlank { "manual:" + item.id }
            val catalogDao = container.database.catalogDao()
            val existingByEan = validatedEanGtin?.let { catalogDao.findByEanGtin(it) }
            val existingByKey = container.repository.catalogProduct(key)

            val product = if (existingByEan != null && existingByKey != null && existingByEan.id != existingByKey.id) {
                // Same EAN observed under a new physical measure (shrinkflation): detach old row's EAN first.
                catalogDao.save(existingByEan.copy(eanGtin = null, updatedAt = item.createdAt))
                existingByKey.copy(eanGtin = validatedEanGtin)
            } else {
                val base = existingByKey ?: existingByEan
                if (base != null) {
                    if (base.eanGtin == null && validatedEanGtin != null) {
                        base.copy(eanGtin = validatedEanGtin)
                    } else {
                        base
                    }
                } else {
                    CatalogProductEntity(
                        id = EntityId.newUuidV4(),
                        canonicalKey = key,
                        displayTitle = item.label,
                        brandDisplay = item.brandRaw,
                        brandNorm = item.brandNorm,
                        massMg = item.massMg,
                        volumeMicroL = item.volumeMicroL,
                        packCount = item.packCount,
                        dosageMcg = item.dosageMcg,
                        dosageUnit = item.dosageUnit,
                        isPerKg = item.isPerKg,
                        needsNameReview = false,
                        confirmedByUser = false,
                        createdAt = item.createdAt,
                        updatedAt = item.createdAt,
                        eanGtin = validatedEanGtin,
                    )
                }
            }
            val confidence = ProductNameConfidence.evaluate(item.label, item.brandRaw, nameEdited || product.confirmedByUser)
            val updated = if (nameEdited) product.copy(
                displayTitle = item.label,
                brandDisplay = item.brandRaw,
                brandNorm = item.brandNorm,
                confirmedByUser = true,
                needsNameReview = false,
                updatedAt = item.createdAt,
            ) else product.copy(needsNameReview = confidence == ProductNameConfidence.LOW_CONFIDENCE)
            if (nameEdited) container.repository.confirmProduct(originalKey.orEmpty(), updated)
            val offers = candidates.filter { it.priceKind != PriceKind.STRIKETHROUGH_OLD }
            val selected = offers.firstOrNull {
                it.priceKind == priceKind && it.priceCents == unitPriceCents && it.minQuantityMilli == minQtyMilli
            } ?: OcrPriceCandidate(unitPriceCents, priceKind, "", minQtyMilli)
            dao.upsertItem(
                item.copy(
                    productId = product.id,
                    programName = selected.programName,
                    nameConfidence = confidence.name,
                    origin = if (candidates.isEmpty()) "MANUAL_DURING" else "SHELF_OCR",
                ),
            )
            val prices = (listOf(selected) + offers).distinctBy {
                Triple(it.pricingTier, it.priceCents, it.minQuantityMilli)
            }.mapIndexed { index, offer ->
                ProductPriceObservationEntity(
                    id = item.id + if (index == 0) ":selected" else ":offer:$index",
                    productId = product.id,
                    sessionId = sessionId,
                    sessionItemId = item.id,
                    storeRaw = session.storeName,
                    storeNorm = session.storeName?.trim()?.lowercase()?.replace(Regex("\\s+"), " "),
                    pricingTier = offer.pricingTier.name,
                    programName = offer.programName,
                    minQtyMilli = offer.minQuantityMilli,
                    unitPriceCents = offer.priceCents,
                    isPerKg = item.isPerKg || offer.priceKind == PriceKind.PER_KG,
                    wasPurchased = false,
                    source = if (offer in offers) "SHELF_OCR" else "MANUAL",
                    observedAt = item.createdAt,
                )
            }
            container.repository.saveCatalogPrices(updated, prices)
            val storeNorm = PurchaseEditor.normalizeStoreName(session.storeName)
            if (nameEdited && validatedInternalCode != null && storeNorm != null) {
                catalogDao.upsertStoreProductCode(
                    StoreProductCodeEntity(
                        id = EntityId.newUuidV4(),
                        storeNorm = storeNorm,
                        internalCode = validatedInternalCode,
                        productId = updated.id,
                        updatedAt = item.createdAt,
                    ),
                )
            }
            dao.updateTotal(sessionId, dao.listItems(sessionId).fold(0L) { n, row -> Math.addExact(n, row.lineTotalCents) })
        }
        item.id
    }

    suspend fun loadPriceHistoryContext(sinceEpochMs: Long = 0L): PriceHistoryContext =
        withDatabaseAccess(container) { PriceHistoryLoader.load(container.database, sinceEpochMs) }

    suspend fun saveProductAlias(
        sourceKey: String,
        targetKey: String,
        relation: ProductAliasRelation,
        knownBrandNorm: String? = null,
    ) = withDatabaseAccess(container) {
        if (sourceKey.isBlank() || targetKey.isBlank() || sourceKey == targetKey) return@withDatabaseAccess
        val (orderedSource, orderedTarget) = if (sourceKey <= targetKey) {
            sourceKey to targetKey
        } else {
            targetKey to sourceKey
        }
        container.database.productAliasDao().upsert(
            ProductAliasEntity(
                id = EntityId.newUuidV4(),
                sourceKey = orderedSource,
                targetKey = orderedTarget,
                relation = relation.name,
                knownBrandNorm = knownBrandNorm?.takeIf { it.isNotBlank() },
                createdAt = container.clockProvider.nowEpochMs(),
            ),
        )
        messageBus.showMessage(
            when (relation) {
                ProductAliasRelation.SAME_PRODUCT -> "Produtos vinculados para comparação futura."
                ProductAliasRelation.NOT_SAME -> "Comparação bloqueada para este par."
            },
        )
    }

    suspend fun cancelShoppingSession(sessionId: String) = withDatabaseAccess(container) {
        container.database.withTransaction {
            val dao = container.database.shoppingSessionDao()
            val session = requireNotNull(dao.current())
            check(session.id == sessionId)
            dao.finalizeSession(
                session.id,
                session.totalCents,
                ShoppingSessionStatus.CANCELLED.name,
                null,
                container.clockProvider.nowEpochMs(),
            )
        }
    }

    fun reviewShoppingPayment(sessionId: String, storeName: String, categoryId: String, subcategoryId: String?) {
        paymentReview.prepare {
            val total = withDatabaseAccess(container) {
                container.database.shoppingSessionDao().listItems(sessionId).sumOf { it.lineTotalCents }
            }
            require(total > 0L) { "Adicione ao menos um item antes de finalizar." }
            PaymentReviewRequest("Conferir pagamento da compra", total, TransactionDirection.EXPENSE,
                container.clockProvider.nowEpochMs()) { account, linked ->
                withDatabaseAccess(container) {
                    container.database.withTransaction {
                        container.database.shoppingSessionDao().updateStoreName(sessionId, storeName.trim())
                        requireNotNull(container.repository.finalizeShoppingSession(sessionId, account, categoryId, subcategoryId,
                            linkedTransactionId = linked)) { "A compra não está mais disponível para finalizar." }
                    }
                }
                setCheckoutOpen(false)
                runCatching { CidoBalanceWidgetProvider.requestUpdate(container.applicationContext) }
                "Compra registrada no extrato." + if (linked == null) "" else " Pagamento vinculado sem somar outra despesa."
            }
        }
    }

    fun reviewFullReceiptPayment(
        storeName: String, items: List<ParsedReceiptLineItem>, totalCents: Long, categoryId: String,
        subcategoryId: String?, receipt: ParsedFullReceipt?, nfceAccessKey: String?, occurredAtEpochMs: Long?,
    ) {
        paymentReview.prepare {
            PaymentReviewRequest("Conferir pagamento do cupom", totalCents, TransactionDirection.EXPENSE,
                occurredAtEpochMs ?: container.clockProvider.nowEpochMs()) { account, linked ->
                check(importFullReceiptItems(storeName, items, totalCents, categoryId, subcategoryId,
                    receipt, nfceAccessKey, occurredAtEpochMs, account, linked)) {
                    "O cupom não foi gravado novamente. Confira se ele já está no extrato."
                }
                "Cupom importado: ${items.size} itens adicionados ao histórico." +
                    if (linked == null) "" else " Pagamento vinculado sem somar outra despesa."
            }
        }
    }

    suspend fun importFullReceiptItems(
        storeName: String,
        items: List<ParsedReceiptLineItem>,
        totalCents: Long,
        categoryId: String,
        subcategoryId: String?,
        receipt: ParsedFullReceipt? = null,
        nfceAccessKey: String? = null,
        occurredAtEpochMs: Long? = null,
        accountId: String,
        linkedTransactionId: String? = null,
    ): Boolean = withDatabaseAccess(container) {
        if (items.isEmpty() || totalCents <= 0L) {
            messageBus.showMessage("Nenhum item válido para importar.")
            return@withDatabaseAccess false
        }
        val cleanKey = nfceAccessKey?.trim()?.takeIf { it.length == 44 }
        val cleanStore = storeName.trim().ifEmpty { "Cupom Fiscal" }
        val now = container.clockProvider.nowEpochMs()
        val effectiveTime = occurredAtEpochMs ?: now
        val payloadHash = CidoRepository.sha256Hex(
            "NFCE|${cleanKey ?: ""}|$cleanStore|$totalCents|${items.joinToString(",") { "${it.rawDescription}:${it.lineTotalCents}" }}",
        )

        val imported = container.database.withTransaction {
            if (cleanKey != null) {
                val existingByKey = container.database.transactionSourceDao()
                    .findByExternalId(SourceType.RECEIPT_OCR.name, cleanKey)
                if (existingByKey != null || container.database.shoppingSessionDao().sessionForReceipt(cleanKey) != null) {
                    messageBus.showMessage("Este cupom NFC-e já foi importado.")
                    return@withTransaction false
                }
            }

            val ingestResult = PaymentLedger(container.database, container.repository).record(
                IngestTransactionRequest(
                    accountId = accountId,
                    amountCents = totalCents,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = effectiveTime,
                    zoneOffsetMinutes = container.clockProvider.currentOffsetMinutes(effectiveTime),
                    counterpartyRaw = cleanStore,
                    notes = "${items.size} ${if (items.size == 1) "item" else "itens"} (NFC-e / Cupom)",
                    sourceType = SourceType.RECEIPT_OCR,
                    externalId = cleanKey,
                    payloadHash = payloadHash,
                    manualCategoryId = categoryId,
                    manualSubcategoryId = subcategoryId,
                ),
                linkedTransactionId = linkedTransactionId,
                now = now,
            )

            if (ingestResult is IngestResult.DiscardedExactDuplicate) {
                messageBus.showMessage("Este cupom já foi importado anteriormente.")
                return@withTransaction false
            }

            val txId = (ingestResult as IngestResult.Inserted).transactionId
            val sessionId = EntityId.newUuidV4()
            val session = ShoppingSessionEntity(
                id = sessionId,
                transactionId = txId,
                storeName = cleanStore,
                status = ShoppingSessionStatus.COMPLETED.name,
                totalCents = totalCents,
                startedAt = effectiveTime,
                finishedAt = effectiveTime,
                subtotalCents = receipt?.subtotalCents ?: items.sumOf { it.lineTotalCents },
                paidTotalCents = totalCents,
                receiptAccessKey = cleanKey,
                totalDiscountCents = (receipt?.subtotalDiscountCents ?: 0L) + items.sumOf { it.discountCents },
                reconciliationStatus = if (receipt?.isTotalReconciled == false) "DISCREPANCY" else "MATCHED",
                reconciledAt = now,
            )
            container.database.shoppingSessionDao().upsertSession(session)
            val editor = purchaseEditor()
            items.forEach { editor.importLine(session, it) }
            true
        }
        if (!imported) return@withDatabaseAccess false
        messageBus.showMessage("Cupom importado: ${items.size} itens adicionados ao histórico.")
        runCatching { CidoBalanceWidgetProvider.requestUpdate(container.applicationContext) }
        true
    }

    companion object {
        const val DEFAULT_MARKET_PAGE = "CART"
        const val KEY_MARKET_PAGE = "market_page"
        const val KEY_CHECKOUT_OPEN = "market_checkout_open"
    }
}
