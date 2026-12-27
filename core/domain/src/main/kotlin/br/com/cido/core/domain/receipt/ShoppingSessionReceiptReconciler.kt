package br.com.cido.core.domain.receipt

import br.com.cido.core.domain.normalize.PtBrNormalizer

data class ShelfItem(
    val id: String, val key: String, val title: String, val quantityMilli: Long,
    val perKg: Boolean, val totalCents: Long,
)

data class ReceiptMatch(val itemId: String?, val line: ParsedReceiptLineItem, val state: String)

object ShoppingSessionReceiptReconciler {
    fun reconcile(shelf: List<ShelfItem>, receipt: ParsedFullReceipt): List<ReceiptMatch> {
        val available = shelf.toMutableList()
        var remaining = receipt.subtotalDiscountCents
        return receipt.items.map { line ->
            val title = PtBrNormalizer.normalizeCounterparty(line.rawDescription)
            val match = available.filter {
                it.perKg == line.isPerKg && it.quantityMilli == line.quantityMilli &&
                    ((it.key.isNotBlank() && (it.key == line.identity.canonicalProductKey || it.key == line.originalKey)) ||
                        PtBrNormalizer.normalizeCounterparty(it.title) == title)
            }.minByOrNull { kotlin.math.abs(it.totalCents - (line.lineTotalCents - line.discountCents)) }
            if (match == null) return@map ReceiptMatch(null, line, "ADDED_FROM_RECEIPT")
            available.remove(match)
            val delta = line.lineTotalCents - line.discountCents - match.totalCents
            val state = when {
                delta <= 0 -> "MATCHED"
                delta <= remaining -> {
                    remaining -= delta
                    "DISCOUNTED_AT_SUBTOTAL"
                }
                else -> "PRICE_DISCREPANCY"
            }
            ReceiptMatch(match.id, line, state)
        }
    }
}
