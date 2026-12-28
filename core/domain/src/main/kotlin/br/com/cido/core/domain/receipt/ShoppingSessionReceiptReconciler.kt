package br.com.cido.core.domain.receipt

import br.com.cido.core.domain.model.ExactMoneyMath
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.price.BarcodeClassification
import br.com.cido.core.domain.price.PdvLexicon
import br.com.cido.core.domain.price.ProductIdentityParser
import br.com.cido.core.domain.price.PtBrMorphologicalAligner
import kotlin.math.abs

data class ShelfItem(
    val id: String,
    val key: String,
    val title: String,
    val quantityMilli: Long,
    val perKg: Boolean,
    val totalCents: Long,
    val unitPriceCents: Long = 0L,
    val eanGtin: String? = null,
    val storeInternalCode: String? = null,
    val productId: String? = null,
    val brandRaw: String? = null,
)

data class ReceiptMatch(
    val itemId: String?,
    val line: ParsedReceiptLineItem,
    val state: String,
)

/**
 * Global maximum-weight bipartite (`Cart × Receipt`) reconciler using pure integer Kuhn-Munkres
 * (Hungarian) assignment.
 *
 * Combines:
 * 1. Global EAN-13/EAN-8/GTIN-14 equality (100% identity confidence)
 * 2. Store-scoped internal code / scale PLU learning `(store_norm, internal_code) -> product_id`
 * 3. Canonical product key / normalized title equality
 * 4. Deterministic PT-BR morphological alignment (prefix + consonantal skeleton, strict variant guards)
 * 5. Price proximity tie-breaking
 * 6. Bulk `/kg` weighing tolerance (`±20%` or `±250 g`)
 */
object ShoppingSessionReceiptReconciler {
    const val BULK_TOLERANCE_MILLI = 250L
    const val BULK_TOLERANCE_PERCENT = 20L
    const val BULK_ROUNDING_TOLERANCE_CENTS = 2L

    private const val WEIGHT_EAN_MATCH = 10_000L
    private const val WEIGHT_STORE_CODE_MATCH = 8_000L
    private const val WEIGHT_KEY_MATCH = 5_000L
    private const val WEIGHT_TITLE_MATCH = 4_500L
    private const val MAX_PRICE_PROXIMITY_BONUS = 300L

    fun reconcile(
        shelf: List<ShelfItem>,
        receipt: ParsedFullReceipt,
        lexicon: PdvLexicon = PdvLexicon.EMPTY,
        learnedStoreCodeToProductId: Map<String, String> = emptyMap(),
    ): List<ReceiptMatch> {
        val lines = receipt.items
        if (lines.isEmpty()) return emptyList()
        if (shelf.isEmpty()) {
            return lines.map { ReceiptMatch(null, it, "ADDED_FROM_RECEIPT") }
        }

        val shelfIdentities = shelf.map {
            ProductIdentityParser.parse(
                rawLabel = it.title,
                explicitBrand = it.brandRaw,
                isPerKgHint = it.perKg,
            )
        }
        val shelfNormTitles = shelf.map { PtBrNormalizer.normalizeCounterparty(it.title) }

        val weights = Array(lines.size) { row ->
            val line = lines[row]
            val lineTitleNorm = PtBrNormalizer.normalizeCounterparty(line.rawDescription)
            val lineGlobalEan = extractGlobalEan(line.barcode)
            val lineStoreCode = extractStoreInternalCode(line.barcode)
            val netReceiptCents = line.lineTotalCents - line.discountCents
            LongArray(shelf.size) { col ->
                val item = shelf[col]
                computeEdgeWeight(
                    item = item,
                    itemIdentity = shelfIdentities[col],
                    itemNormTitle = shelfNormTitles[col],
                    line = line,
                    lineNormTitle = lineTitleNorm,
                    lineGlobalEan = lineGlobalEan,
                    lineStoreCode = lineStoreCode,
                    netReceiptCents = netReceiptCents,
                    lexicon = lexicon,
                    learnedStoreCodeToProductId = learnedStoreCodeToProductId,
                )
            }
        }

        val assignment = solveMaxWeightMatching(weights)
        var remaining = receipt.subtotalDiscountCents

        return lines.indices.map { row ->
            val line = lines[row]
            val col = assignment[row]
            if (col < 0) return@map ReceiptMatch(null, line, "ADDED_FROM_RECEIPT")
            val match = shelf[col]
            val expectedCents = expectedCheckoutTotalCents(match, line)
            val roundingTolerance = if (match.perKg && match.quantityMilli != line.quantityMilli) {
                BULK_ROUNDING_TOLERANCE_CENTS
            } else {
                0L
            }
            val delta = (line.lineTotalCents - line.discountCents) - expectedCents
            val state = when {
                delta <= roundingTolerance -> "MATCHED"
                delta <= remaining -> {
                    remaining -= delta
                    "DISCOUNTED_AT_SUBTOTAL"
                }
                else -> "PRICE_DISCREPANCY"
            }
            ReceiptMatch(match.id, line, state)
        }
    }

    internal fun isWithinBulkTolerance(expectedMilli: Long, actualMilli: Long): Boolean {
        val diff = abs(expectedMilli - actualMilli)
        val pctLimit = (maxOf(expectedMilli, actualMilli) * BULK_TOLERANCE_PERCENT) / 100L
        return diff <= maxOf(BULK_TOLERANCE_MILLI, pctLimit)
    }

    private fun expectedCheckoutTotalCents(item: ShelfItem, line: ParsedReceiptLineItem): Long {
        if (!item.perKg || item.quantityMilli == line.quantityMilli) return item.totalCents
        val unitCents = if (item.unitPriceCents > 0L) {
            item.unitPriceCents
        } else {
            ExactMoneyMath.unitPriceFromTotal(item.totalCents, item.quantityMilli)
        }
        return ExactMoneyMath.lineTotalCents(unitCents, line.quantityMilli)
    }

    private fun computeEdgeWeight(
        item: ShelfItem,
        itemIdentity: br.com.cido.core.domain.price.ParsedProductIdentity,
        itemNormTitle: String,
        line: ParsedReceiptLineItem,
        lineNormTitle: String,
        lineGlobalEan: String?,
        lineStoreCode: String?,
        netReceiptCents: Long,
        lexicon: PdvLexicon,
        learnedStoreCodeToProductId: Map<String, String>,
    ): Long {
        if (item.perKg != line.isPerKg) return 0L
        if (!item.perKg) {
            if (item.quantityMilli != line.quantityMilli) return 0L
        } else if (!isWithinBulkTolerance(item.quantityMilli, line.quantityMilli)) {
            return 0L
        }

        // Different valid global EANs are strictly distinct SKUs.
        if (item.eanGtin != null && lineGlobalEan != null && item.eanGtin != lineGlobalEan) {
            return 0L
        }

        val identityScore = when {
            item.eanGtin != null && lineGlobalEan != null && item.eanGtin == lineGlobalEan ->
                WEIGHT_EAN_MATCH
            lineStoreCode != null && (
                item.storeInternalCode == lineStoreCode ||
                    (item.productId != null && learnedStoreCodeToProductId[lineStoreCode] == item.productId)
                ) -> WEIGHT_STORE_CODE_MATCH
            item.key.isNotBlank() && (item.key == line.identity.canonicalProductKey || item.key == line.originalKey) ->
                WEIGHT_KEY_MATCH
            itemNormTitle.isNotEmpty() && itemNormTitle == lineNormTitle ->
                WEIGHT_TITLE_MATCH
            else -> {
                val alignment = PtBrMorphologicalAligner.align(itemIdentity, line.identity, lexicon)
                if (alignment.canMatchCartToReceipt) alignment.scoreMilli.toLong() else 0L
            }
        }
        if (identityScore <= 0L) return 0L

        val expectedCents = expectedCheckoutTotalCents(item, line)
        val priceDelta = abs(expectedCents - netReceiptCents)
        val proximityBonus = (MAX_PRICE_PROXIMITY_BONUS - minOf(MAX_PRICE_PROXIMITY_BONUS, priceDelta / 5L))
        return identityScore + proximityBonus
    }

    private fun extractGlobalEan(barcode: BarcodeClassification?): String? =
        (barcode as? BarcodeClassification.GlobalGtin)?.storageCode

    private fun extractStoreInternalCode(barcode: BarcodeClassification?): String? = when (barcode) {
        is BarcodeClassification.ScaleVariableBarcode -> barcode.itemCode4.trimStart('0').ifEmpty { "0" }
        is BarcodeClassification.StoreInternalCode -> barcode.normalizedCode
        is BarcodeClassification.GlobalGtin,
        is BarcodeClassification.Invalid,
        null,
        -> null
    }

    /**
     * Exact integer Kuhn-Munkres (Hungarian) algorithm solving maximum-weight bipartite matching
     * over rectangular matrix `weights[rows][cols]`. Returns array of length `rows` mapping each
     * receipt line index to its matched shelf index, or `-1` if unmatched.
     */
    private fun solveMaxWeightMatching(weights: Array<LongArray>): IntArray {
        val rows = weights.size
        val cols = weights[0].size
        val n = maxOf(rows, cols)
        var maxWeight = 0L
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (weights[r][c] > maxWeight) maxWeight = weights[r][c]
            }
        }
        val inf = (maxWeight + 1L) * (n + 1L)
        // Standard 1-indexed minimization Hungarian over cost[r][c] = maxWeight - weight
        val u = LongArray(n + 1)
        val v = LongArray(n + 1)
        val p = IntArray(n + 1)
        val way = IntArray(n + 1)

        for (i in 1..n) {
            p[0] = i
            var j0 = 0
            val minv = LongArray(n + 1) { inf }
            val used = BooleanArray(n + 1)
            do {
                used[j0] = true
                val i0 = p[j0]
                var delta = inf
                var j1 = 0
                for (j in 1..n) {
                    if (used[j]) continue
                    val w = if (i0 - 1 < rows && j - 1 < cols) weights[i0 - 1][j - 1] else 0L
                    val cost = if (w > 0L) maxWeight - w else maxWeight + 1L
                    val cur = cost - u[i0] - v[j]
                    if (cur < minv[j]) {
                        minv[j] = cur
                        way[j] = j0
                    }
                    if (minv[j] < delta) {
                        delta = minv[j]
                        j1 = j
                    }
                }
                for (j in 0..n) {
                    if (used[j]) {
                        u[p[j]] += delta
                        v[j] -= delta
                    } else {
                        minv[j] -= delta
                    }
                }
                j0 = j1
            } while (p[j0] != 0)
            do {
                val j1 = way[j0]
                p[j0] = p[j1]
                j0 = j1
            } while (j0 != 0)
        }

        val result = IntArray(rows) { -1 }
        for (j in 1..cols) {
            val matchedRow = p[j] - 1
            if (matchedRow in 0 until rows && weights[matchedRow][j - 1] > 0L) {
                result[matchedRow] = j - 1
            }
        }
        return result
    }
}
