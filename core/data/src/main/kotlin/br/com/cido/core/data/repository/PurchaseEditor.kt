package br.com.cido.core.data.repository

import androidx.room.withTransaction
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.entity.CatalogProductEntity
import br.com.cido.core.data.local.entity.ProductPriceObservationEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.ExactMoneyMath
import br.com.cido.core.domain.price.ProductIdentityParser
import br.com.cido.core.domain.price.ProductNameConfidence
import br.com.cido.core.domain.receipt.ParsedFullReceipt
import br.com.cido.core.domain.receipt.ShelfItem
import br.com.cido.core.domain.receipt.ShoppingSessionReceiptReconciler

data class Purchase(val session: ShoppingSessionEntity, val items: List<ShoppingSessionItemEntity>) {
    fun preview(receipt: ParsedFullReceipt) = ShoppingSessionReceiptReconciler.reconcile(items.map {
        ShelfItem(it.id, it.canonicalProductKey, it.label, it.quantityMilli, it.isPerKg, it.lineTotalCents)
    }, receipt)
}

data class PurchaseEdit(
    val title: String, val brand: String?, val quantity: Long, val price: Long,
    val kind: String, val program: String?, val perKg: Boolean, val minimum: Long = 1000L,
)

data class RemovedItem(val item: ShoppingSessionItemEntity, val prices: List<ProductPriceObservationEntity>)

class PurchaseEditor(private val db: CidoDatabase) {
    private val dao = db.shoppingSessionDao()
    private val repo = CidoRepository(db)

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

    suspend fun addDraft(id: String, edit: PurchaseEdit): String = db.withTransaction {
        val row = save(draft(id), null, edit)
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
        val matches = before.preview(receipt)
        for (match in matches) {
            val line = match.line
            val old = before.items.firstOrNull { it.id == match.itemId }
            val item = if (line.originalKey != null) {
                val corrected = save(session, old, PurchaseEdit(
                    line.rawDescription, line.identity.brandRaw, line.quantityMilli, old?.unitPriceCents ?: line.unitPriceCents,
                    old?.priceKind ?: "REGULAR", old?.programName, line.isPerKg, old?.minQtyMilli ?: 1000L,
                ))
                repo.catalogProduct(corrected.canonicalProductKey)?.let { product ->
                    repo.confirmProduct(line.originalKey.orEmpty(), product)
                }
                corrected.copy(origin = old?.origin ?: "RECEIPT_SYNC", nameConfidence = "USER_VERIFIED")
            } else old ?: save(session, null, PurchaseEdit(
                line.rawDescription, line.identity.brandRaw, line.quantityMilli, line.unitPriceCents,
                "REGULAR", null, line.isPerKg,
            ), fromReceipt = true)
            dao.upsertItem(item.copy(
                receiptGrossUnitCents = line.unitPriceCents, receiptDiscountCents = line.discountCents,
                reconciliationState = match.state,
            ))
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
        val now = System.currentTimeMillis()
        dao.upsertSession(session.copy(
            subtotalCents = receipt.subtotalCents,
            totalDiscountCents = receipt.itemDiscountsTotalCents + receipt.subtotalDiscountCents,
            paidTotalCents = payable, totalCents = payable, reconciliationStatus = status,
            reconciledAt = now, receiptAccessKey = accessKey,
        ))
        check(dao.setAmount(tx, payable, now) == 1)
    }

    suspend fun importLine(session: ShoppingSessionEntity, line: br.com.cido.core.domain.receipt.ParsedReceiptLineItem) {
        val saved = save(session, null, PurchaseEdit(
            line.rawDescription, line.identity.brandRaw, line.quantityMilli, line.unitPriceCents,
            "REGULAR", null, line.isPerKg,
        ), fromReceipt = true)
        dao.upsertItem(saved.copy(
            receiptGrossUnitCents = line.unitPriceCents, receiptDiscountCents = line.discountCents,
            reconciliationState = "MATCHED", lineTotalCents = line.lineTotalCents,
        ))
    }

    private suspend fun save(
        session: ShoppingSessionEntity, old: ShoppingSessionItemEntity?, edit: PurchaseEdit, fromReceipt: Boolean = false,
    ): ShoppingSessionItemEntity {
        require(edit.title.isNotBlank() && edit.price > 0L && edit.quantity > 0L)
        val now = System.currentTimeMillis()
        val identity = ProductIdentityParser.parse(edit.title, edit.brand, isPerKgHint = edit.perKg)
        val m = identity.measureSignature
        val id = old?.id ?: EntityId.newUuidV4()
        val key = identity.canonicalProductKey.ifBlank { "manual:$id" }
        val verified = !fromReceipt && (old == null || old.label != edit.title || old.brandRaw != edit.brand)
        val existing = repo.catalogProduct(key)
        val confidence = ProductNameConfidence.evaluate(edit.title, edit.brand, verified || existing?.confirmedByUser == true)
        val product = existing ?: CatalogProductEntity(
            id = EntityId.newUuidV4(), canonicalKey = key, displayTitle = edit.title,
            brandDisplay = edit.brand, brandNorm = identity.brandNorm, massMg = m.massMg, volumeMicroL = m.volumeMicroL,
            dosageMcg = m.dosageMcg, dosageUnit = m.dosageUnit?.name, packCount = m.packCount,
            isPerKg = edit.perKg, needsNameReview = confidence == ProductNameConfidence.LOW_CONFIDENCE,
            confirmedByUser = verified, createdAt = now, updatedAt = now,
        )
        if (verified) repo.confirmProduct(old?.canonicalProductKey.orEmpty(), product.copy(
            displayTitle = edit.title, brandDisplay = edit.brand, brandNorm = identity.brandNorm, updatedAt = now,
        )) else db.catalogDao().save(product)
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
        )
        dao.upsertItem(item)
        dao.reassignPrices(id, product.id)
        dao.removePurchased(id)
        db.catalogDao().savePrices(listOf(ProductPriceObservationEntity(
            id = "$id:selected", productId = product.id, sessionId = session.id, sessionItemId = id,
            storeRaw = session.storeName, storeNorm = session.storeName?.trim()?.lowercase()?.replace(Regex("\\s+"), " "),
            pricingTier = if (edit.kind in setOf("REGULAR", "PER_KG")) "RETAIL" else edit.kind,
            programName = edit.program, minQtyMilli = edit.minimum, unitPriceCents = edit.price,
            isPerKg = edit.perKg, wasPurchased = session.status == "COMPLETED", source = if (fromReceipt) "RECEIPT_OCR" else "MANUAL",
            observedAt = item.createdAt,
        )))
        return item
    }
}
