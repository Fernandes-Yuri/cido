package br.com.cido.core.domain.receipt

import br.com.cido.core.domain.model.ExactMoneyMath
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.price.BarcodeClassification
import br.com.cido.core.domain.price.BarcodeClassifier
import br.com.cido.core.domain.price.ParsedProductIdentity
import br.com.cido.core.domain.price.ProductIdentityParser

/**
 * Pure Kotlin parser for full Brazilian DANFE / NFC-e thermal receipts extracted via offline OCR.
 *
 * Uses exact integer cents (`Long`) and milli-units (`1_000L == 1 un/kg`) — never `Float`/`Double`.
 * Automatically enriches every extracted item via [ProductIdentityParser] so items flow straight
 * into the price-history engine (#28).
 */
data class ParsedReceiptLineItem(
    val index: Int,
    val rawDescription: String,
    val quantityMilli: Long,
    val unitCode: String,
    val unitPriceCents: Long,
    val lineTotalCents: Long,
    val isPerKg: Boolean,
    val identity: ParsedProductIdentity,
    val discountCents: Long = 0L,
    val originalKey: String? = null,
    val rawProductCode: String? = null,
    val barcode: BarcodeClassification? = null,
    val hasExplicitIndex: Boolean = false,
)

data class ParsedFullReceipt(
    val storeName: String?,
    val cnpj: String?,
    val items: List<ParsedReceiptLineItem>,
    val declaredTotalCents: Long?,
    val computedTotalCents: Long,
    val totalDeltaCents: Long?,
    val occurredAtEpochMs: Long?,
    val subtotalCents: Long = computedTotalCents,
    val itemDiscountsTotalCents: Long = 0L,
    val subtotalDiscountCents: Long = 0L,
    val payableTotalCents: Long? = declaredTotalCents,
) {
    val isTotalReconciled: Boolean
        get() = totalDeltaCents != null && kotlin.math.abs(totalDeltaCents) <= 2L
}

object FullReceiptItemParser {
    private val CNPJ_REGEX = Regex("\\b(\\d{2}\\.\\d{3}\\.\\d{3}/\\d{4}-\\d{2})\\b")
    private val DATE_REGEX = Regex("(\\d{2}/\\d{2}/\\d{4}(?:\\s+\\d{2}:\\d{2}(?::\\d{2})?)?)")
    private val DECLARED_TOTAL_REGEX = Regex(
        "\\b(?:valor\\s+a\\s+pagar|valor\\s+total|total\\s+r\\$|total\\s+a\\s+pagar|total)\\b\\s*[:\\-]?\\s*(?:r\\$\\s*)?(\\d{1,5}(?:\\.\\d{3})*,\\d{2}|\\d{1,5}\\.\\d{2})",
        RegexOption.IGNORE_CASE,
    )

    // Single-line DANFE: "001 ARROZ CAMIL 5KG 1 UN X 27,90 27,90"
    private val SINGLE_LINE_ITEM_REGEX = Regex(
        "^\\s*(?:(\\d{1,4})\\s+)?(.+?)\\s+(\\d+(?:[.,]\\d{1,3})?)\\s*(UN|UND|UNID|KG|G|LT|L|ML|CX|PCT|FR|DZ|FD|SC|CP)\\s*[xX*]\\s*(\\d{1,5}(?:[.,]\\d{2,3}))\\s+(\\d{1,5}(?:\\.\\d{3})*,\\d{2}|\\d{1,5}\\.\\d{2})\\s*$",
        RegexOption.IGNORE_CASE,
    )

    // Detail line following a description line: "0,850 KG X 39,90 33,92" or "Qtde: 2 UN Vl Unit: 5,49 Vl Total 10,98"
    private val MULTI_LINE_DETAIL_REGEX = Regex(
        "^\\s*(?:qtd(?:e)?\\.?\\s*:?\\s*)?(\\d+(?:[.,]\\d{1,3})?)\\s*(UN|UND|UNID|KG|G|LT|L|ML|CX|PCT|FR|DZ|FD|SC|CP)\\s*(?:[xX*]|vl\\.?\\s*unit\\.?\\s*:?)\\s*(\\d{1,5}(?:[.,]\\d{2,3}))\\s*(?:vl\\.?\\s*total\\.?\\s*:?\\s*)?(\\d{1,5}(?:\\.\\d{3})*,\\d{2}|\\d{1,5}\\.\\d{2})\\s*$",
        RegexOption.IGNORE_CASE,
    )

    // Description line prefix in DANFE: "001 7891234567890 ARROZ BRANCO CAMIL 5KG"
    private val DESC_PREFIX_REGEX = Regex("^\\s*(\\d{1,4})\\s+(.+)$")

    private val LEADING_CODE_WITH_INDEX_REGEX = Regex("^(\\d{3,14})\\s+(.+)$")
    private val LEADING_CODE_NO_INDEX_REGEX = Regex("^(\\d{5,14})\\s+(.+)$")

    private val HEADER_NOISE_TERMS = listOf(
        "danfe",
        "nfc-e",
        "nfce",
        "nota fiscal",
        "documento auxiliar",
        "cnpj",
        "chave de acesso",
        "consumidor",
        "cupom fiscal",
        "via consumidor",
        "codigo",
        "descricao",
        "valor total",
        "valor a pagar",
        "forma pagamento",
        "troco",
        "desconto",
        "tributos",
        "consulte pela chave",
        "protocolo de autorizacao",
        "qtd. total",
    )

    fun parse(
        rawText: String,
        knownUserBrands: Set<String> = emptySet(),
        defaultZoneOffsetMinutes: Int = -180,
    ): ParsedFullReceipt {
        val lines = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val storeName = extractStoreName(lines)
        val cnpj = lines.firstNotNullOfOrNull { CNPJ_REGEX.find(it)?.groupValues?.get(1) }
        val occurredAt = extractDate(lines, defaultZoneOffsetMinutes)
        var subtotal: Long? = null
        var payable: Long? = null
        var closingDiscount = 0L
        var closingStarted = false
        val amount = Regex("""\d+(?:\.\d{3})*[,.]\d{2}\s*-?$""")

        val items = mutableListOf<ParsedReceiptLineItem>()
        var pendingDescription: String? = null
        var pendingIndex: Int? = null
        var pendingExplicitIndex = false
        var pendingCode: String? = null
        var autoIndex = 1

        for (line in lines) {
            val normLower = PtBrNormalizer.stripAccents(line).lowercase()
            if (listOf("troco", "tribut", "lei 12.741").any { normLower.contains(it) }) continue
            val value = amount.find(normLower)?.value?.trimEnd('-', ' ')?.let(::parseLineTotalCents)
            if (value != null) {
                if (normLower.startsWith("subtotal") || normLower.startsWith("sub total") ||
                    normLower.startsWith("valor total")) closingStarted = true
                when {
                    normLower.startsWith("subtotal") || normLower.startsWith("sub total") -> subtotal = value
                    normLower.startsWith("valor a pagar") || normLower.startsWith("total a pagar") -> payable = value
                    normLower.startsWith("desc") && !normLower.startsWith("descricao") -> {
                        if (!closingStarted && items.isNotEmpty() &&
                            (normLower.contains("item") || normLower.startsWith("desc(-)"))) {
                            val last = items.last()
                            items[items.lastIndex] = last.copy(discountCents = last.discountCents + value)
                        } else closingDiscount += value
                        continue
                    }
                }
            }
            if (isFooterLine(normLower)) {
                pendingDescription = null
                pendingIndex = null
                pendingExplicitIndex = false
                pendingCode = null
                continue
            }

            // 1. Try single-line item pattern first.
            val singleMatch = SINGLE_LINE_ITEM_REGEX.find(line)
            if (singleMatch != null) {
                val explicitIdx = singleMatch.groupValues[1].toIntOrNull()
                val idx = explicitIdx ?: autoIndex
                val (code, rawDesc) = extractLeadingProductCode(
                    cleanDescription(singleMatch.groupValues[2]),
                    hasExplicitIndex = explicitIdx != null,
                )
                val qtyMilli = parseQuantityMilli(singleMatch.groupValues[3])
                val unit = singleMatch.groupValues[4].uppercase()
                val unitPriceCents = parseUnitPriceCents(singleMatch.groupValues[5])
                val lineTotalCents = parseLineTotalCents(singleMatch.groupValues[6])
                if (rawDesc.length >= 2 && qtyMilli != null && qtyMilli > 0L && unitPriceCents != null && lineTotalCents != null) {
                    val isPerKg = unit == "KG"
                    items.add(
                        buildItem(
                            index = idx,
                            rawDescription = rawDesc,
                            quantityMilli = qtyMilli,
                            unitCode = unit,
                            unitPriceCents = unitPriceCents,
                            lineTotalCents = lineTotalCents,
                            isPerKg = isPerKg,
                            knownUserBrands = knownUserBrands,
                            rawProductCode = code,
                            hasExplicitIndex = explicitIdx != null,
                        ),
                    )
                    autoIndex = maxOf(autoIndex, idx) + 1
                    pendingDescription = null
                    pendingIndex = null
                    pendingExplicitIndex = false
                    pendingCode = null
                    continue
                }
            }

            // 2. Try multi-line detail line paired with a previous description line.
            val detailMatch = MULTI_LINE_DETAIL_REGEX.find(line)
            if (detailMatch != null && pendingDescription != null) {
                val qtyMilli = parseQuantityMilli(detailMatch.groupValues[1])
                val unit = detailMatch.groupValues[2].uppercase()
                val unitPriceCents = parseUnitPriceCents(detailMatch.groupValues[3])
                val lineTotalCents = parseLineTotalCents(detailMatch.groupValues[4])
                if (qtyMilli != null && qtyMilli > 0L && unitPriceCents != null && lineTotalCents != null) {
                    val isPerKg = unit == "KG"
                    val idx = pendingIndex ?: autoIndex
                    items.add(
                        buildItem(
                            index = idx,
                            rawDescription = pendingDescription,
                            quantityMilli = qtyMilli,
                            unitCode = unit,
                            unitPriceCents = unitPriceCents,
                            lineTotalCents = lineTotalCents,
                            isPerKg = isPerKg,
                            knownUserBrands = knownUserBrands,
                            rawProductCode = pendingCode,
                            hasExplicitIndex = pendingExplicitIndex,
                        ),
                    )
                    autoIndex = maxOf(autoIndex, idx) + 1
                    pendingDescription = null
                    pendingIndex = null
                    pendingExplicitIndex = false
                    pendingCode = null
                    continue
                }
            }

            // 3. Otherwise check if this line looks like an item description for a multi-line entry.
            if (!isHeaderNoise(normLower) && line.any(Char::isLetter)) {
                val prefixMatch = DESC_PREFIX_REGEX.find(line)
                if (prefixMatch != null) {
                    val candidateIdx = prefixMatch.groupValues[1].toIntOrNull()
                    val (code, candidateDesc) = extractLeadingProductCode(
                        cleanDescription(prefixMatch.groupValues[2]),
                        hasExplicitIndex = candidateIdx != null,
                    )
                    if (candidateDesc.length >= 2 && candidateDesc.any(Char::isLetter)) {
                        pendingIndex = candidateIdx
                        pendingExplicitIndex = candidateIdx != null
                        pendingCode = code
                        pendingDescription = candidateDesc
                    }
                } else if (pendingDescription == null && line.length in 3..64 && !line.startsWith("R$", ignoreCase = true)) {
                    // Only treat plain text as a pending description if it doesn't look like a metadata line.
                    if (!line.contains(':') && !CNPJ_REGEX.containsMatchIn(line)) {
                        val (code, candidateDesc) = extractLeadingProductCode(
                            cleanDescription(line),
                            hasExplicitIndex = false,
                        )
                        pendingIndex = autoIndex
                        pendingExplicitIndex = false
                        pendingCode = code
                        pendingDescription = candidateDesc
                    }
                }
            }
        }

        val gross = items.sumOf { it.lineTotalCents }
        val discounts = items.sumOf { it.discountCents }
        val declaredTotal = payable ?: extractDeclaredTotal(lines.filterNot {
            it.contains("troco", true) || it.contains("tribut", true) || it.contains("12.741")
        })
        val inferred = if (subtotal != null && payable != null) {
            (minOf(subtotal, gross - discounts) - payable).coerceAtLeast(0L)
        } else 0L
        val closing = maxOf(inferred, closingDiscount)
        val computedTotal = gross - discounts - closing
        val delta = declaredTotal?.let { it - computedTotal }

        return ParsedFullReceipt(
            storeName = storeName,
            cnpj = cnpj,
            items = items,
            declaredTotalCents = declaredTotal,
            computedTotalCents = computedTotal,
            totalDeltaCents = delta,
            occurredAtEpochMs = occurredAt,
            subtotalCents = subtotal ?: gross,
            itemDiscountsTotalCents = discounts,
            subtotalDiscountCents = closing,
        )
    }

    private fun extractLeadingProductCode(
        desc: String,
        hasExplicitIndex: Boolean,
    ): Pair<String?, String> {
        val regex = if (hasExplicitIndex) LEADING_CODE_WITH_INDEX_REGEX else LEADING_CODE_NO_INDEX_REGEX
        val match = regex.find(desc) ?: return null to desc
        val code = match.groupValues[1]
        val rest = cleanDescription(match.groupValues[2])
        return if (rest.count(Char::isLetter) >= 2) code to rest else null to desc
    }

    private fun buildItem(
        index: Int,
        rawDescription: String,
        quantityMilli: Long,
        unitCode: String,
        unitPriceCents: Long,
        lineTotalCents: Long,
        isPerKg: Boolean,
        knownUserBrands: Set<String>,
        rawProductCode: String? = null,
        hasExplicitIndex: Boolean = false,
    ): ParsedReceiptLineItem {
        val identity = ProductIdentityParser.parse(
            rawLabel = rawDescription,
            knownUserBrands = knownUserBrands,
            isPerKgHint = isPerKg,
        )
        val barcode = rawProductCode?.let(BarcodeClassifier::classify)
        return ParsedReceiptLineItem(
            index = index,
            rawDescription = rawDescription,
            quantityMilli = quantityMilli,
            unitCode = unitCode,
            unitPriceCents = unitPriceCents,
            lineTotalCents = lineTotalCents,
            isPerKg = isPerKg,
            identity = identity,
            rawProductCode = rawProductCode,
            barcode = barcode,
            hasExplicitIndex = hasExplicitIndex,
        )
    }

    private fun extractStoreName(lines: List<String>): String? {
        return lines.take(6).firstOrNull { line ->
            val norm = PtBrNormalizer.stripAccents(line).lowercase()
            line.length in 3..64 &&
                line.any(Char::isLetter) &&
                !CNPJ_REGEX.containsMatchIn(line) &&
                HEADER_NOISE_TERMS.none { norm.contains(it) }
        }
    }

    private fun extractDeclaredTotal(lines: List<String>): Long? {
        var best: Long? = null
        for (line in lines.asReversed()) {
            val norm = PtBrNormalizer.stripAccents(line).lowercase()
            if (norm.contains("subtotal")) continue
            val match = DECLARED_TOTAL_REGEX.find(norm) ?: continue
            val cents = parseLineTotalCents(match.groupValues[1]) ?: continue
            if (norm.contains("valor a pagar") || norm.contains("valor total")) {
                return cents
            }
            if (best == null) best = cents
        }
        return best
    }

    private fun extractDate(lines: List<String>, defaultZoneOffsetMinutes: Int): Long? {
        for (line in lines) {
            DATE_REGEX.findAll(line).forEach { match ->
                PtBrNormalizer.parseDatePtBr(match.groupValues[1], defaultZoneOffsetMinutes)?.let { return it.epochMs }
            }
        }
        return null
    }

    private fun cleanDescription(raw: String): String =
        raw.replace(Regex("\\s+"), " ").trim().trimEnd('-', ':')

    private fun isHeaderNoise(normLower: String): Boolean =
        HEADER_NOISE_TERMS.any { normLower.contains(it) }

    private fun isFooterLine(normLower: String): Boolean =
        normLower.startsWith("qtd. total") ||
            normLower.startsWith("valor total") ||
            normLower.startsWith("valor a pagar") ||
            normLower.startsWith("forma pagamento") ||
            normLower.startsWith("consulte pela chave") ||
            normLower.startsWith("chave de acesso")

    private fun parseQuantityMilli(raw: String): Long? {
        val clean = raw.trim().replace(',', '.')
        val parts = clean.split('.')
        return when (parts.size) {
            1 -> parts[0].toLongOrNull()?.times(ExactMoneyMath.MILLI_SCALE)
            2 -> {
                val whole = parts[0].toLongOrNull() ?: return null
                val fracStr = parts[1].take(3).padEnd(3, '0')
                val frac = fracStr.toLongOrNull() ?: return null
                whole * ExactMoneyMath.MILLI_SCALE + frac
            }
            else -> null
        }
    }

    private fun parseUnitPriceCents(raw: String): Long? {
        val clean = raw.trim().replace(',', '.')
        val dot = clean.lastIndexOf('.')
        if (dot <= 0) return PtBrNormalizer.parsePositiveMoneyCents(raw)
        val whole = clean.substring(0, dot).filter(Char::isDigit).toLongOrNull() ?: return null
        val fracDigits = clean.substring(dot + 1)
        val centsPart = when {
            fracDigits.length == 2 -> fracDigits.toLongOrNull()
            fracDigits.length == 3 -> fracDigits.take(2).toLongOrNull()
            else -> null
        } ?: return null
        val total = whole * 100L + centsPart
        return total.takeIf { it > 0L }
    }

    private fun parseLineTotalCents(raw: String): Long? {
        val normalized = if (raw.contains('.') && !raw.contains(',')) {
            raw.replace('.', ',')
        } else {
            raw
        }
        return PtBrNormalizer.parsePositiveMoneyCents(normalized)
    }
}
