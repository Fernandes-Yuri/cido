package br.com.cido.core.data.repository

import androidx.room.withTransaction
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.entity.CatalogProductEntity
import br.com.cido.core.data.local.entity.ProductPriceObservationEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.local.entity.StoreProductCodeEntity
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.ExactMoneyMath
import br.com.cido.core.domain.price.BarcodeClassification
import br.com.cido.core.domain.price.EanSeedCatalog
import br.com.cido.core.domain.price.EanSeedResolver
import br.com.cido.core.domain.price.PdvLexicon
import br.com.cido.core.domain.price.ProductIdentityParser
import br.com.cido.core.domain.price.ProductNameConfidence
import br.com.cido.core.domain.price.PtBrMorphologicalAligner
import br.com.cido.core.domain.receipt.ParsedFullReceipt
import br.com.cido.core.domain.receipt.ParsedReceiptLineItem
import br.com.cido.core.domain.receipt.ShelfItem
import br.com.cido.core.domain.receipt.ShoppingSessionReceiptReconciler

data class Purchase(val session: ShoppingSessionEntity, val items: List<ShoppingSessionItemEntity>) {
    fun preview(
        receipt: ParsedFullReceipt,
        lexicon: PdvLexicon = PdvLexicon.EMPTY,
        learnedStoreCodes: Map<String, String> = emptyMap(),
    ) = ShoppingSessionReceiptReconciler.reconcile(
        shelf = items.map {
            ShelfItem(
                id = it.id,
                key = it.canonicalProductKey,
                title = it.label,
                quantityMilli = it.quantityMilli,
                perKg = it.isPerKg,
                totalCents = it.lineTotalCents,
                unitPriceCents = it.unitPriceCents,
                eanGtin = it.eanGtin,
                storeInternalCode = it.storeInternalCode,
                productId = it.productId,
                brandRaw = it.brandRaw,
            )
        },
        receipt = receipt,
        lexicon = lexicon,
        learnedStoreCodeToProductId = learnedStoreCodes,
    )
}

data class PurchaseEdit(
    val title: String,
    val brand: String?,
    val quantity: Long,
    val price: Long,
    val kind: String,
    val program: String?,
    val perKg: Boolean,
    val minimum: Long = 1000L,
    val eanGtin: String? = null,
    val storeInternalCode: String? = null,
    val receiptItemNumber: Int? = null,
)

data class RemovedItem(val item: ShoppingSessionItemEntity, val prices: List<ProductPriceObservationEntity>)

class PurchaseEditor(
    private val db: CidoDatabase,
    private val eanSeedCatalog: EanSeedCatalog = EanSeedCatalog.EMPTY,
    private val pdvLexicon: PdvLexicon = PdvLexicon.EMPTY,
) {
    private val dao = db.shoppingSessionDao()
    private val repo = CidoRepository(db)

    companion object {
        fun normalizeStoreName(storeName: String?): String? =
            storeName?.trim()?.lowercase()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() }

        /**
         * Strictly guarantees that scale variable-measure barcodes (`20..29` / `02`) and short
         * internal codes (`1..7` digits) NEVER enter `ean_gtin`.
         */
        fun extractBarcodeMetadata(barcode: BarcodeClassification?): Pair<String?, String?> = when (barcode) {
            is BarcodeClassification.GlobalGtin -> barcode.storageCode to null
            is BarcodeClassification.ScaleVariableBarcode ->
                null to barcode.itemCode4.trimStart('0').ifEmpty { "0" }
            is BarcodeClassification.StoreInternalCode -> null to barcode.normalizedCode
            is BarcodeClassification.Invalid,
            null,
            -> null to null
        }
    }

    /**
     * Enriches parsed receipt lines using:
     * 1. Learned store-scoped internal codes (`store_product_codes`) for this store
     * 2. Local SQLCipher `catalog_products.ean_gtin` and read-only offline `br_ean_seed.bin`
     *    (copy-on-use with anti-shrinkflation measure precedence).
     */
    suspend fun enrichReceiptForStore(
        storeName: String?,
        receipt: ParsedFullReceipt,
    ): Pair<ParsedFullReceipt, Map<String, String>> {
        val storeNorm = normalizeStoreName(storeName)
        val learnedCodes = mutableMapOf<String, String>()
        val enrichedItems = receipt.items.map { line ->
            val (globalEan, internalCode) = extractBarcodeMetadata(line.barcode)
            when {
                internalCode != null && storeNorm != null -> {
                    val learned = db.catalogDao().findProductByStoreCode(storeNorm, internalCode)
                    if (learned != null) {
                        learnedCodes[internalCode] = learned.id
                        val enrichedIdentity = ProductIdentityParser.parse(
                            rawLabel = learned.displayTitle,
                            explicitBrand = learned.brandDisplay,
                            isPerKgHint = line.isPerKg || learned.isPerKg,
                        )
                        line.copy(
                            rawDescription = learned.displayTitle,
                            identity = enrichedIdentity,
                        )
                    } else {
                        line
                    }
                }
                globalEan != null -> {
                    val existing = db.catalogDao().findByEanGtin(globalEan)
                    val gtinLong = (line.barcode as? BarcodeClassification.GlobalGtin)?.gtinLong
                    val currentConfidence = ProductNameConfidence.evaluate(line.rawDescription, line.identity.brandRaw)
                    if (existing != null && currentConfidence == ProductNameConfidence.LOW_CONFIDENCE) {
                        val enrichedIdentity = ProductIdentityParser.parse(
                            rawLabel = existing.displayTitle,
                            explicitBrand = existing.brandDisplay,
                            isPerKgHint = line.isPerKg || existing.isPerKg,
                        )
                        line.copy(
                            rawDescription = existing.displayTitle,
                            identity = enrichedIdentity,
                        )
                    } else if (gtinLong != null && currentConfidence == ProductNameConfidence.LOW_CONFIDENCE) {
                        val seed = eanSeedCatalog.lookupByGtin(gtinLong)
                        if (seed != null) {
                            val merged = EanSeedResolver.mergeWithObservation(
                                seed = seed,
                                observedLabel = line.rawDescription,
                                isPerKgHint = line.isPerKg,
                            )
                            line.copy(
                                rawDescription = merged.displayTitle,
                                identity = merged.identity,
                            )
                        } else {
                            line
                        }
                    } else {
                        line
                    }
                }
                else -> line
            }
        }
        return receipt.copy(items = enrichedItems) to learnedCodes
    }

    private suspend fun draft(id: String) = requireNotNull(dao.current()).also { check(it.id == id) }

    private suspend fun sum(id: String) = dao.listItems(id).fold(0L) { n, item -> Math.addExact(n, item.lineTotalCents) }

    suspend fun plan(id: String, json: String) = db.withTransaction {
        dao.upsertSession(draft(id).copy(plannedItemsJson = json))
    }

    suspend fun budget(id: String, cents: Long?) = db.withTransaction {
        require(cents == null || cents > 0)
        dao.upsertSession(draft(id).copy(budgetCents = cents))
    }

    suspend fun restore(id: String) = db.withTransaction {
        val session = requireNotNull(dao.getById(id))
        check(dao.current() == null && session.status == "CANCELLED" && session.transactionId == null)
        dao.upsertSession(session.copy(status = "OPEN", finishedAt = null, totalCents = sum(id)))
    }

    suspend fun remove(item: ShoppingSessionItemEntity): RemovedItem = db.withTransaction {
        val session = draft(item.sessionId)
        check(item in dao.listItems(session.id))
        val removed = RemovedItem(item, dao.offersFor(item.id))
        dao.deleteItem(item.id)
        dao.updateTotal(session.id, sum(session.id))
        removed
    }

    suspend fun undo(removed: RemovedItem) = db.withTransaction {
        val session = draft(removed.item.sessionId)
        check(dao.listItems(session.id).none { it.id == removed.item.id })
        dao.upsertItem(removed.item)
        db.catalogDao().savePrices(removed.prices)
        dao.updateTotal(session.id, sum(session.id))
    }

    suspend fun addDraft(id: String, edit: PurchaseEdit, itemId: String? = null): String = db.withTransaction {
        val session = draft(id)
        val existing = itemId?.let { dao.getItemById(it) }
        if (existing != null) {
            require(existing.sessionId == id) { "O item já pertence a outra compra." }
            return@withTransaction existing.id
        }
        val row = save(session, null, edit, requestedItemId = itemId)
        dao.updateTotal(id, sum(id))
        row.id
    }

    suspend fun editDraft(item: ShoppingSessionItemEntity, edit: PurchaseEdit) = db.withTransaction {
        val session = draft(item.sessionId)
        check(item in dao.listItems(session.id))
        save(session, item, edit)
        dao.updateTotal(session.id, sum(session.id))
    }

    suspend fun recent() = dao.recentPurchases()

    suspend fun load(tx: String): Purchase? = db.withTransaction {
        dao.completedFor(tx)?.let { Purchase(it, dao.listItems(it.id)) }
    }

    suspend fun change(before: Purchase, id: String?, edit: PurchaseEdit?) = db.withTransaction {
        val session = before.session
        val tx = requireNotNull(session.transactionId)
        check(load(tx) == before)
        val old = id?.let { key -> before.items.single { it.id == key } }
        if (edit == null) {
            dao.deleteItem(requireNotNull(old).id)
        } else {
            save(session, old, edit)
        }
        if (session.reconciledAt != null) dao.resetReconciliation(session.id)
        val total = dao.listItems(session.id).fold(0L) { sum, item -> Math.addExact(sum, item.lineTotalCents) }
        require(total > 0)
        dao.upsertSession(session.copy(totalCents = total, subtotalCents = total, totalDiscountCents = 0L,
            paidTotalCents = null, reconciliationStatus = "NONE", reconciledAt = null, receiptAccessKey = null))
        check(dao.setAmount(tx, total, System.currentTimeMillis()) == 1)
    }

    suspend fun applyReceipt(before: Purchase, receipt: ParsedFullReceipt, accessKey: String?) = db.withTransaction {
        val session = before.session
        val tx = requireNotNull(session.transactionId)
        check(load(tx) == before)
        if (accessKey != null) {
            val linked = dao.sessionForReceipt(accessKey)
            require(linked == null || linked == session.id)
        }
        val payable = requireNotNull(receipt.payableTotalCents)
        require(payable > 0 && receipt.items.isNotEmpty())
        val (enrichedReceipt, learnedCodes) = enrichReceiptForStore(session.storeName, receipt)
        val matches = before.preview(enrichedReceipt, pdvLexicon, learnedCodes)
        val storeNorm = normalizeStoreName(session.storeName)
        val now = System.currentTimeMillis()
        for (match in matches) {
            val line = match.line
            val old = before.items.firstOrNull { it.id == match.itemId }
            val (lineEanGtin, lineStoreCode) = extractBarcodeMetadata(line.barcode)
            val effectiveEan = lineEanGtin ?: old?.eanGtin
            val effectiveStoreCode = lineStoreCode ?: old?.storeInternalCode
            val effectiveReceiptNum = line.index.takeIf { line.hasExplicitIndex } ?: old?.receiptItemNumber
            val effectiveLineTotal = (line.lineTotalCents - line.discountCents).coerceAtLeast(0L)

            val item = if (line.originalKey != null) {
                val corrected = save(
                    session = session,
                    old = old,
                    edit = PurchaseEdit(
                        title = line.rawDescription,
                        brand = line.identity.brandRaw,
                        quantity = line.quantityMilli,
                        price = if (line.isPerKg) line.unitPriceCents else (old?.unitPriceCents ?: line.unitPriceCents),
                        kind = old?.priceKind ?: if (line.isPerKg) "PER_KG" else "REGULAR",
                        program = old?.programName,
                        perKg = line.isPerKg,
                        minimum = old?.minQtyMilli ?: 1000L,
                        eanGtin = effectiveEan,
                        storeInternalCode = effectiveStoreCode,
                        receiptItemNumber = effectiveReceiptNum,
                    ),
                )
                repo.catalogProduct(corrected.canonicalProductKey)?.let { product ->
                    repo.confirmProduct(line.originalKey.orEmpty(), product)
                }
                corrected.copy(origin = old?.origin ?: "RECEIPT_SYNC", nameConfidence = "USER_VERIFIED")
            } else if (old != null) {
                // Only auto-merge catalog alias when morphological aligner guarantees no variant collision.
                val oldIdentity = ProductIdentityParser.parse(
                    rawLabel = old.label,
                    explicitBrand = old.brandRaw,
                    isPerKgHint = old.isPerKg,
                )
                val align = PtBrMorphologicalAligner.align(oldIdentity, line.identity, pdvLexicon)
                if (align.canAutoMergeCatalog && old.productId != null && line.identity.canonicalProductKey.isNotBlank() &&
                    line.identity.canonicalProductKey != old.canonicalProductKey
                ) {
                    db.catalogDao().product(old.canonicalProductKey)?.let { product ->
                        repo.confirmProduct(line.identity.canonicalProductKey, product)
                    }
                }
                if (line.isPerKg && (old.quantityMilli != line.quantityMilli || old.lineTotalCents != effectiveLineTotal)) {
                    // Update bulk item to exact checkout weight & total charged at the register.
                    old.copy(
                        quantityMilli = line.quantityMilli,
                        unitPriceCents = line.unitPriceCents,
                        lineTotalCents = effectiveLineTotal,
                        eanGtin = effectiveEan,
                        storeInternalCode = effectiveStoreCode,
                        receiptItemNumber = effectiveReceiptNum,
                    )
                } else {
                    old.copy(
                        eanGtin = effectiveEan,
                        storeInternalCode = effectiveStoreCode,
                        receiptItemNumber = effectiveReceiptNum,
                    )
                }
            } else {
                save(
                    session = session,
                    old = null,
                    edit = PurchaseEdit(
                        title = line.rawDescription,
                        brand = line.identity.brandRaw,
                        quantity = line.quantityMilli,
                        price = line.unitPriceCents,
                        kind = if (line.isPerKg) "PER_KG" else "REGULAR",
                        program = null,
                        perKg = line.isPerKg,
                        eanGtin = effectiveEan,
                        storeInternalCode = effectiveStoreCode,
                        receiptItemNumber = effectiveReceiptNum,
                    ),
                    fromReceipt = true,
                )
            }
            dao.upsertItem(
                item.copy(
                    receiptGrossUnitCents = line.unitPriceCents,
                    receiptDiscountCents = line.discountCents,
                    reconciliationState = match.state,
                    eanGtin = effectiveEan,
                    storeInternalCode = effectiveStoreCode,
                    receiptItemNumber = effectiveReceiptNum,
                ),
            )
            // Automatically learn (store_norm, internal_code) -> product_id after user confirmation.
            val productId = item.productId
            if (storeNorm != null && effectiveStoreCode != null && productId != null &&
                (line.originalKey != null || old != null || item.nameConfidence == "USER_VERIFIED")
            ) {
                db.catalogDao().upsertStoreProductCode(
                    StoreProductCodeEntity(
                        id = "$storeNorm:$effectiveStoreCode",
                        storeNorm = storeNorm,
                        internalCode = effectiveStoreCode,
                        productId = productId,
                        updatedAt = now,
                    ),
                )
            }
        }
        val unmatched = before.items.filter { item -> matches.none { it.itemId == item.id } }
        for (item in unmatched) dao.upsertItem(item.copy(reconciliationState = "UNCHECKED",
            receiptGrossUnitCents = null, receiptDiscountCents = null))
        val status = when {
            unmatched.isNotEmpty() || !receipt.isTotalReconciled ||
                matches.any { it.state == "PRICE_DISCREPANCY" } -> "DISCREPANCY"
            payable != session.totalCents || matches.any { it.itemId == null } -> "ADJUSTED"
            else -> "MATCHED"
        }
        dao.upsertSession(session.copy(
            subtotalCents = receipt.subtotalCents,
            totalDiscountCents = receipt.itemDiscountsTotalCents + receipt.subtotalDiscountCents,
            paidTotalCents = payable, totalCents = payable, reconciliationStatus = status,
            reconciledAt = now, receiptAccessKey = accessKey,
        ))
        check(dao.setAmount(tx, payable, now) == 1)
    }

    suspend fun importLine(session: ShoppingSessionEntity, line: ParsedReceiptLineItem) {
        val (eanGtin, storeCode) = extractBarcodeMetadata(line.barcode)
        val receiptNum = line.index.takeIf { line.hasExplicitIndex }
        val saved = save(
            session = session,
            old = null,
            edit = PurchaseEdit(
                title = line.rawDescription,
                brand = line.identity.brandRaw,
                quantity = line.quantityMilli,
                price = line.unitPriceCents,
                kind = if (line.isPerKg) "PER_KG" else "REGULAR",
                program = null,
                perKg = line.isPerKg,
                eanGtin = eanGtin,
                storeInternalCode = storeCode,
                receiptItemNumber = receiptNum,
            ),
            fromReceipt = true,
        )
        dao.upsertItem(saved.copy(
            receiptGrossUnitCents = line.unitPriceCents, receiptDiscountCents = line.discountCents,
            reconciliationState = "MATCHED", lineTotalCents = line.lineTotalCents,
            eanGtin = eanGtin, storeInternalCode = storeCode, receiptItemNumber = receiptNum,
        ))
        val storeNorm = normalizeStoreName(session.storeName)
        if (storeNorm != null && storeCode != null && saved.productId != null && line.originalKey != null) {
            db.catalogDao().upsertStoreProductCode(
                StoreProductCodeEntity(
                    id = "$storeNorm:$storeCode",
                    storeNorm = storeNorm,
                    internalCode = storeCode,
                    productId = saved.productId,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    private suspend fun save(
        session: ShoppingSessionEntity, old: ShoppingSessionItemEntity?, edit: PurchaseEdit, fromReceipt: Boolean = false,
        requestedItemId: String? = null,
    ): ShoppingSessionItemEntity {
        require(edit.title.isNotBlank() && edit.price > 0L && edit.quantity > 0L)
        val now = System.currentTimeMillis()
        val identity = ProductIdentityParser.parse(edit.title, edit.brand, isPerKgHint = edit.perKg)
        val m = identity.measureSignature
        val id = old?.id ?: requestedItemId ?: EntityId.newUuidV4()
        val key = identity.canonicalProductKey.ifBlank { "manual:$id" }
        val verified = !fromReceipt && (old == null || old.label != edit.title || old.brandRaw != edit.brand)
        val effectiveEan = edit.eanGtin ?: old?.eanGtin
        val effectiveStoreCode = edit.storeInternalCode ?: old?.storeInternalCode
        val effectiveReceiptNum = edit.receiptItemNumber ?: old?.receiptItemNumber
        val existing = (effectiveEan?.let { db.catalogDao().findByEanGtin(it) }) ?: repo.catalogProduct(key)
        val confidence = ProductNameConfidence.evaluate(edit.title, edit.brand, verified || existing?.confirmedByUser == true)
        val product = existing ?: CatalogProductEntity(
            id = EntityId.newUuidV4(), canonicalKey = key, displayTitle = edit.title,
            brandDisplay = edit.brand, brandNorm = identity.brandNorm, massMg = m.massMg, volumeMicroL = m.volumeMicroL,
            dosageMcg = m.dosageMcg, dosageUnit = m.dosageUnit?.name, packCount = m.packCount,
            isPerKg = edit.perKg, needsNameReview = confidence == ProductNameConfidence.LOW_CONFIDENCE,
            confirmedByUser = verified, createdAt = now, updatedAt = now, eanGtin = effectiveEan,
        )
        if (verified) repo.confirmProduct(old?.canonicalProductKey.orEmpty(), product.copy(
            displayTitle = edit.title, brandDisplay = edit.brand, brandNorm = identity.brandNorm,
            eanGtin = product.eanGtin ?: effectiveEan, updatedAt = now,
        )) else db.catalogDao().save(product.copy(eanGtin = product.eanGtin ?: effectiveEan))
        val item = ShoppingSessionItemEntity(
            id = id, sessionId = session.id, label = edit.title, unitPriceCents = edit.price,
            quantityMilli = edit.quantity, lineTotalCents = ExactMoneyMath.lineTotalCents(edit.price, edit.quantity),
            priceKind = edit.kind, minQtyMilli = edit.minimum, ocrCandidatesJson = old?.ocrCandidatesJson,
            brandRaw = edit.brand, brandNorm = identity.brandNorm, canonicalProductKey = key,
            massMg = m.massMg, volumeMicroL = m.volumeMicroL, dosageMcg = m.dosageMcg, dosageUnit = m.dosageUnit?.name,
            packCount = m.packCount, isPerKg = edit.perKg, createdAt = old?.createdAt ?: session.finishedAt ?: now,
            productId = product.id, origin = old?.origin ?: when {
                fromReceipt -> "RECEIPT_SYNC"
                session.status == "OPEN" -> "MANUAL_DURING"
                else -> "MANUAL_POST"
            },
            programName = edit.program, nameConfidence = confidence.name,
            eanGtin = effectiveEan, storeInternalCode = effectiveStoreCode, receiptItemNumber = effectiveReceiptNum,
        )
        dao.upsertItem(item)
        dao.reassignPrices(id, product.id)
        dao.removePurchased(id)
        val storeNorm = normalizeStoreName(session.storeName)
        if (verified && storeNorm != null && effectiveStoreCode != null) {
            db.catalogDao().upsertStoreProductCode(
                StoreProductCodeEntity(
                    id = "$storeNorm:$effectiveStoreCode",
                    storeNorm = storeNorm,
                    internalCode = effectiveStoreCode,
                    productId = product.id,
                    updatedAt = now,
                ),
            )
        }
        db.catalogDao().savePrices(listOf(ProductPriceObservationEntity(
            id = "$id:selected", productId = product.id, sessionId = session.id, sessionItemId = id,
            storeRaw = session.storeName, storeNorm = storeNorm,
            pricingTier = if (edit.kind in setOf("REGULAR", "PER_KG")) "RETAIL" else edit.kind,
            programName = edit.program, minQtyMilli = edit.minimum, unitPriceCents = edit.price,
            isPerKg = edit.perKg, wasPurchased = session.status == "COMPLETED", source = if (fromReceipt) "RECEIPT_OCR" else "MANUAL",
            observedAt = item.createdAt,
        )))
        return item
    }
}
