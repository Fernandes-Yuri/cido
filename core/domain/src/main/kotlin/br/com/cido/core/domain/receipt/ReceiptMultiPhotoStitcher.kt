package br.com.cido.core.domain.receipt

import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.price.BarcodeClassification
import br.com.cido.core.domain.price.ProductNameConfidence
import kotlin.math.abs

data class StitchedReceiptSegment(
    val segmentIndex: Int,
    val receipt: ParsedFullReceipt,
)

enum class StitchWarningKind {
    SEQUENCE_GAPS,
    MISSING_FOOTER_TOTAL,
    TOTAL_MISMATCH,
}

data class StitchWarning(
    val kind: StitchWarningKind,
    val missingIndices: List<Int> = emptyList(),
    val deltaCents: Long? = null,
    val message: String,
)

data class StitchedReceiptResult(
    val receipt: ParsedFullReceipt,
    val segmentCount: Int,
    val missingIndices: List<Int>,
    val warnings: List<StitchWarning>,
)

/**
 * Deterministically stitches multiple photos of a long Brazilian DANFE / NFC-e thermal receipt
 * (`001..N`), deduplicating overlapping items across frames, detecting missing sequence numbers,
 * and reconciling the stitched sum against the footer payable total using exact integer cents.
 */
object ReceiptMultiPhotoStitcher {
    private const val TOTAL_TOLERANCE_CENTS = 2L
    private const val MAX_BOUNDARY_OVERLAP = 6

    fun stitchReceipts(receipts: List<ParsedFullReceipt>): StitchedReceiptResult =
        stitch(receipts.mapIndexed { idx, r -> StitchedReceiptSegment(idx + 1, r) })

    fun stitch(segments: List<StitchedReceiptSegment>): StitchedReceiptResult {
        if (segments.isEmpty()) {
            val empty = ParsedFullReceipt(
                storeName = null,
                cnpj = null,
                items = emptyList(),
                declaredTotalCents = null,
                computedTotalCents = 0L,
                totalDeltaCents = null,
                occurredAtEpochMs = null,
            )
            return StitchedReceiptResult(
                receipt = empty,
                segmentCount = 0,
                missingIndices = emptyList(),
                warnings = listOf(
                    StitchWarning(
                        kind = StitchWarningKind.MISSING_FOOTER_TOTAL,
                        message = "Total do rodapé não encontrado. Fotografe o final da nota.",
                    ),
                ),
            )
        }

        val ordered = segments.sortedBy { it.segmentIndex }
        val explicitItems = linkedMapOf<Int, ParsedReceiptLineItem>()
        val unnumberedItems = mutableListOf<ParsedReceiptLineItem>()

        for (segment in ordered) {
            val incomingUnnumbered = mutableListOf<ParsedReceiptLineItem>()
            for (item in segment.receipt.items) {
                if (item.hasExplicitIndex && item.index > 0) {
                    val existing = explicitItems[item.index]
                    explicitItems[item.index] = if (existing == null) item else mergeDuplicate(existing, item)
                } else {
                    incomingUnnumbered.add(item)
                }
            }
            if (incomingUnnumbered.isNotEmpty()) {
                val overlap = findBoundaryOverlap(unnumberedItems, incomingUnnumbered)
                for (i in 0 until overlap) {
                    val existingIdx = unnumberedItems.size - overlap + i
                    unnumberedItems[existingIdx] = mergeDuplicate(unnumberedItems[existingIdx], incomingUnnumbered[i])
                }
                for (i in overlap until incomingUnnumbered.size) {
                    unnumberedItems.add(incomingUnnumbered[i])
                }
            }
        }

        val sortedExplicit = explicitItems.entries.sortedBy { it.key }.map { it.value }
        val mergedItems = sortedExplicit + unnumberedItems

        val missingIndices = computeSequenceGaps(sortedExplicit)
        val storeName = ordered.firstNotNullOfOrNull { it.receipt.storeName?.takeIf(String::isNotBlank) }
        val cnpj = ordered.firstNotNullOfOrNull { it.receipt.cnpj?.takeIf(String::isNotBlank) }
        val occurredAt = ordered.firstNotNullOfOrNull { it.receipt.occurredAtEpochMs }

        val grossCents = mergedItems.sumOf { it.lineTotalCents }
        val itemDiscountsCents = mergedItems.sumOf { it.discountCents }

        val footerSegment = ordered.lastOrNull { it.receipt.declaredTotalCents != null || it.receipt.payableTotalCents != null }?.receipt
        val declaredTotal = footerSegment?.payableTotalCents ?: footerSegment?.declaredTotalCents
        val footerSubtotal = footerSegment?.let { seg ->
            val segGross = seg.items.sumOf { it.lineTotalCents }
            if (seg.subtotalCents != segGross && seg.subtotalCents > 0L) seg.subtotalCents else null
        }

        val inferredClosingDiscount = if (footerSubtotal != null && declaredTotal != null) {
            (minOf(footerSubtotal, grossCents - itemDiscountsCents) - declaredTotal).coerceAtLeast(0L)
        } else {
            0L
        }
        val explicitClosingDiscount = ordered.maxOfOrNull { it.receipt.subtotalDiscountCents } ?: 0L
        val subtotalDiscount = if (footerSegment != null && missingIndices.isEmpty()) {
            maxOf(inferredClosingDiscount, explicitClosingDiscount)
        } else {
            explicitClosingDiscount
        }

        val computedTotal = grossCents - itemDiscountsCents - subtotalDiscount
        val totalDelta = declaredTotal?.let { it - computedTotal }

        val stitchedReceipt = ParsedFullReceipt(
            storeName = storeName,
            cnpj = cnpj,
            items = mergedItems,
            declaredTotalCents = declaredTotal,
            computedTotalCents = computedTotal,
            totalDeltaCents = totalDelta,
            occurredAtEpochMs = occurredAt,
            subtotalCents = footerSubtotal ?: grossCents,
            itemDiscountsTotalCents = itemDiscountsCents,
            subtotalDiscountCents = subtotalDiscount,
            payableTotalCents = declaredTotal,
        )

        val warnings = mutableListOf<StitchWarning>()
        if (missingIndices.isNotEmpty()) {
            val formatted = missingIndices.joinToString(", ") { it.toString().padStart(3, '0') }
            warnings.add(
                StitchWarning(
                    kind = StitchWarningKind.SEQUENCE_GAPS,
                    missingIndices = missingIndices,
                    message = "Itens faltando na sequência: $formatted. Fotografe o trecho intermediário.",
                ),
            )
        }
        if (declaredTotal == null) {
            warnings.add(
                StitchWarning(
                    kind = StitchWarningKind.MISSING_FOOTER_TOTAL,
                    message = "Total do rodapé ausente. Fotografe o próximo trecho até o final da nota.",
                ),
            )
        } else if (totalDelta != null && abs(totalDelta) > TOTAL_TOLERANCE_CENTS) {
            warnings.add(
                StitchWarning(
                    kind = StitchWarningKind.TOTAL_MISMATCH,
                    deltaCents = totalDelta,
                    message = "A soma dos itens difere do total da nota. Confira se faltou algum trecho.",
                ),
            )
        }

        return StitchedReceiptResult(
            receipt = stitchedReceipt,
            segmentCount = ordered.size,
            missingIndices = missingIndices,
            warnings = warnings,
        )
    }

    private fun computeSequenceGaps(sortedExplicit: List<ParsedReceiptLineItem>): List<Int> {
        if (sortedExplicit.isEmpty()) return emptyList()
        val present = sortedExplicit.map { it.index }.toSortedSet()
        val maxIndex = present.last()
        return (1..maxIndex).filter { it !in present }
    }

    private fun findBoundaryOverlap(
        existing: List<ParsedReceiptLineItem>,
        incoming: List<ParsedReceiptLineItem>,
    ): Int {
        val maxLen = minOf(existing.size, incoming.size, MAX_BOUNDARY_OVERLAP)
        for (len in maxLen downTo 1) {
            var matched = true
            for (i in 0 until len) {
                val left = existing[existing.size - len + i]
                val right = incoming[i]
                if (!looksSameUnnumberedItem(left, right)) {
                    matched = false
                    break
                }
            }
            if (matched) return len
        }
        return 0
    }

    private fun looksSameUnnumberedItem(a: ParsedReceiptLineItem, b: ParsedReceiptLineItem): Boolean {
        if (a.lineTotalCents != b.lineTotalCents || a.quantityMilli != b.quantityMilli) return false
        if (!a.rawProductCode.isNullOrBlank() && a.rawProductCode == b.rawProductCode) return true
        val normA = PtBrNormalizer.stripAccents(a.rawDescription).lowercase().replace(Regex("\\s+"), " ").trim()
        val normB = PtBrNormalizer.stripAccents(b.rawDescription).lowercase().replace(Regex("\\s+"), " ").trim()
        return normA == normB
    }

    private fun mergeDuplicate(
        existing: ParsedReceiptLineItem,
        incoming: ParsedReceiptLineItem,
    ): ParsedReceiptLineItem {
        val preferIncoming = descriptionScore(incoming) > descriptionScore(existing)
        val winner = if (preferIncoming) incoming else existing
        val fallback = if (preferIncoming) existing else incoming

        val chosenBarcode = pickBetterBarcode(winner.barcode, fallback.barcode)
        val chosenRawCode = when {
            winner.barcode == chosenBarcode && winner.rawProductCode != null -> winner.rawProductCode
            fallback.barcode == chosenBarcode && fallback.rawProductCode != null -> fallback.rawProductCode
            else -> winner.rawProductCode ?: fallback.rawProductCode
        }

        return winner.copy(
            discountCents = maxOf(existing.discountCents, incoming.discountCents),
            originalKey = winner.originalKey ?: fallback.originalKey,
            rawProductCode = chosenRawCode,
            barcode = chosenBarcode,
        )
    }

    private fun pickBetterBarcode(
        a: BarcodeClassification?,
        b: BarcodeClassification?,
    ): BarcodeClassification? = when {
        a is BarcodeClassification.GlobalGtin -> a
        b is BarcodeClassification.GlobalGtin -> b
        a is BarcodeClassification.ScaleVariableBarcode -> a
        b is BarcodeClassification.ScaleVariableBarcode -> b
        a is BarcodeClassification.StoreInternalCode -> a
        b is BarcodeClassification.StoreInternalCode -> b
        else -> a ?: b
    }

    private fun descriptionScore(item: ParsedReceiptLineItem): Int {
        val confidenceBonus = when (ProductNameConfidence.evaluate(item.rawDescription, item.identity.brandRaw)) {
            ProductNameConfidence.USER_VERIFIED -> 120
            ProductNameConfidence.HIGH -> 100
            ProductNameConfidence.LOW_CONFIDENCE -> 0
        }
        val gtinBonus = if (item.barcode is BarcodeClassification.GlobalGtin) 20 else 0
        val letterCount = item.rawDescription.count(Char::isLetter).coerceAtMost(60)
        return confidenceBonus + gtinBonus + letterCount
    }
}
