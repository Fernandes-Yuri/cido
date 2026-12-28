package br.com.cido.core.domain.price

/**
 * Format of a valid GS1 Global Trade Item Number.
 */
enum class GtinFormat {
    EAN_8,
    UPC_A,
    EAN_13,
    GTIN_14,
}

/**
 * Hint for the embedded payload carried by a variable-measure scale barcode (`20..29` / `02`).
 */
enum class ScalePayloadKind {
    UNKNOWN,
    PRICE_CENTS,
    MASS_GRAMS,
}

/**
 * Reason why a raw candidate string was rejected by [BarcodeClassifier].
 */
enum class InvalidBarcodeReason {
    BLANK_OR_NON_NUMERIC,
    ALL_ZEROS,
    UNSUPPORTED_LENGTH,
    CHECK_DIGIT_MISMATCH,
}

/**
 * Strict classification result separating global GS1 GTINs from variable-measure scale labels
 * (`20..29` / `02`) and store-scoped short internal PLU codes (`1..7` digits).
 */
sealed interface BarcodeClassification {
    data class GlobalGtin(
        val rawDigits: String,
        val storageCode: String,
        val canonicalGtin14: String,
        val gtinLong: Long,
        val format: GtinFormat,
    ) : BarcodeClassification

    data class ScaleVariableBarcode(
        val rawDigits: String,
        val prefix2: String,
        val itemCode4: String,
        val rawPayload6: Long,
        val itemCode5: String,
        val rawPayload5: Long,
        val payloadKindHint: ScalePayloadKind = ScalePayloadKind.UNKNOWN,
    ) : BarcodeClassification

    data class StoreInternalCode(
        val rawDigits: String,
        val normalizedCode: String,
    ) : BarcodeClassification

    data class Invalid(
        val raw: String,
        val reason: InvalidBarcodeReason,
    ) : BarcodeClassification
}

/**
 * Deterministic GS1 barcode classifier with Mod-10 check-digit verification.
 *
 * Guarantees that restricted in-store / variable-measure prefixes (`20..29`, `02`, `04`,
 * UPC-A `2`/`4`, EAN-8 `0`/`2`) and short PLU codes (`1..7` digits) can never pollute the global
 * `ean_gtin` column.
 */
object BarcodeClassifier {
    private val VALID_GTIN_LENGTHS = setOf(8, 12, 13, 14)

    // Standalone 8/12/13/14-digit sequences not attached to letters, decimals, dates, or CNPJs.
    private val CANDIDATE_BARCODE_REGEX = Regex(
        "(?<![A-Za-z0-9,./:\\-])(\\d{8}|\\d{12}|\\d{13}|\\d{14})(?![A-Za-z0-9,./:\\-])",
    )

    /**
     * Verifies a GS1 Mod-10 check digit for lengths 8, 12, 13, or 14.
     * Rejects empty, non-digit, unsupported-length, and all-zero inputs.
     */
    fun validateGs1Mod10(digits: String): Boolean {
        if (digits.length !in VALID_GTIN_LENGTHS) return false
        var hasNonZero = false
        for (c in digits) {
            if (c !in '0'..'9') return false
            if (c != '0') hasNonZero = true
        }
        if (!hasNonZero) return false

        var sum = 0
        for (i in 0 until digits.lastIndex) {
            val digit = digits[i] - '0'
            val posFromRight = (digits.length - 1) - i
            val weight = if (posFromRight % 2 == 1) 3 else 1
            sum += digit * weight
        }
        val expectedCheck = (10 - (sum % 10)) % 10
        val actualCheck = digits.last() - '0'
        return expectedCheck == actualCheck
    }

    /**
     * Classifies [rawCode] strictly into [BarcodeClassification.GlobalGtin],
     * [BarcodeClassification.ScaleVariableBarcode], [BarcodeClassification.StoreInternalCode],
     * or [BarcodeClassification.Invalid].
     */
    fun classify(rawCode: String): BarcodeClassification {
        val digits = rawCode.trim()
        if (digits.isEmpty() || digits.any { it !in '0'..'9' }) {
            return BarcodeClassification.Invalid(rawCode, InvalidBarcodeReason.BLANK_OR_NON_NUMERIC)
        }
        if (digits.all { it == '0' }) {
            return BarcodeClassification.Invalid(rawCode, InvalidBarcodeReason.ALL_ZEROS)
        }

        if (digits.length in 1..7) {
            return BarcodeClassification.StoreInternalCode(
                rawDigits = digits,
                normalizedCode = digits.trimStart('0').ifEmpty { "0" },
            )
        }

        if (digits.length !in VALID_GTIN_LENGTHS) {
            return BarcodeClassification.Invalid(rawCode, InvalidBarcodeReason.UNSUPPORTED_LENGTH)
        }

        if (!validateGs1Mod10(digits)) {
            return BarcodeClassification.Invalid(rawCode, InvalidBarcodeReason.CHECK_DIGIT_MISMATCH)
        }

        return when (digits.length) {
            8 -> classifyEan8(digits)
            12 -> classifyUpcA(digits)
            13 -> classifyEan13(digits)
            14 -> classifyGtin14(digits)
            else -> BarcodeClassification.Invalid(rawCode, InvalidBarcodeReason.UNSUPPORTED_LENGTH)
        }
    }

    /**
     * Scans free OCR text (e.g., shelf labels or receipt lines) and returns valid
     * [BarcodeClassification.GlobalGtin] and [BarcodeClassification.ScaleVariableBarcode] hits,
     * preserving order of appearance and deduplicating by raw digit sequence.
     */
    fun extractGs1BarcodesFromText(text: String): List<BarcodeClassification> {
        if (text.isBlank()) return emptyList()
        val seen = linkedSetOf<String>()
        val results = mutableListOf<BarcodeClassification>()
        for (match in CANDIDATE_BARCODE_REGEX.findAll(text)) {
            val token = match.groupValues[1]
            if (!seen.add(token)) continue
            when (val classified = classify(token)) {
                is BarcodeClassification.GlobalGtin,
                is BarcodeClassification.ScaleVariableBarcode,
                -> results.add(classified)
                is BarcodeClassification.StoreInternalCode,
                is BarcodeClassification.Invalid,
                -> Unit
            }
        }
        return results
    }

    private fun classifyEan8(digits: String): BarcodeClassification {
        val first = digits[0]
        if (first == '0' || first == '2') {
            return BarcodeClassification.StoreInternalCode(
                rawDigits = digits,
                normalizedCode = digits.trimStart('0').ifEmpty { "0" },
            )
        }
        return BarcodeClassification.GlobalGtin(
            rawDigits = digits,
            storageCode = digits,
            canonicalGtin14 = digits.padStart(14, '0'),
            gtinLong = digits.toLong(),
            format = GtinFormat.EAN_8,
        )
    }

    private fun classifyUpcA(digits: String): BarcodeClassification {
        val first = digits[0]
        if (first == '2') {
            val ean13 = "0$digits"
            return buildScaleBarcode(rawDigits = digits, ean13 = ean13)
        }
        if (first == '4') {
            return BarcodeClassification.StoreInternalCode(
                rawDigits = digits,
                normalizedCode = digits.trimStart('0').ifEmpty { "0" },
            )
        }
        val storage = "0$digits"
        return BarcodeClassification.GlobalGtin(
            rawDigits = digits,
            storageCode = storage,
            canonicalGtin14 = digits.padStart(14, '0'),
            gtinLong = storage.toLong(),
            format = GtinFormat.UPC_A,
        )
    }

    private fun classifyEan13(digits: String): BarcodeClassification {
        val p2 = digits.substring(0, 2)
        if (isScalePrefix(p2)) {
            return buildScaleBarcode(rawDigits = digits, ean13 = digits)
        }
        if (p2 == "04") {
            return BarcodeClassification.StoreInternalCode(
                rawDigits = digits,
                normalizedCode = digits.trimStart('0').ifEmpty { "0" },
            )
        }
        if (digits.startsWith("00000")) {
            val candidate8 = digits.substring(5)
            if (isGlobalEan8(candidate8)) {
                return BarcodeClassification.GlobalGtin(
                    rawDigits = digits,
                    storageCode = candidate8,
                    canonicalGtin14 = candidate8.padStart(14, '0'),
                    gtinLong = candidate8.toLong(),
                    format = GtinFormat.EAN_8,
                )
            }
            return BarcodeClassification.StoreInternalCode(
                rawDigits = digits,
                normalizedCode = digits.trimStart('0').ifEmpty { "0" },
            )
        }
        return BarcodeClassification.GlobalGtin(
            rawDigits = digits,
            storageCode = digits,
            canonicalGtin14 = "0$digits",
            gtinLong = digits.toLong(),
            format = GtinFormat.EAN_13,
        )
    }

    private fun classifyGtin14(digits: String): BarcodeClassification {
        val underlying13 = digits.substring(1)
        val p2 = underlying13.substring(0, 2)
        if (isScalePrefix(p2)) {
            return buildScaleBarcode(rawDigits = digits, ean13 = underlying13)
        }
        if (p2 == "04") {
            return BarcodeClassification.StoreInternalCode(
                rawDigits = digits,
                normalizedCode = digits.trimStart('0').ifEmpty { "0" },
            )
        }
        if (digits[0] == '0') {
            if (digits.startsWith("000000")) {
                val candidate8 = digits.substring(6)
                if (isGlobalEan8(candidate8)) {
                    return BarcodeClassification.GlobalGtin(
                        rawDigits = digits,
                        storageCode = candidate8,
                        canonicalGtin14 = candidate8.padStart(14, '0'),
                        gtinLong = candidate8.toLong(),
                        format = GtinFormat.EAN_8,
                    )
                }
            }
            return BarcodeClassification.GlobalGtin(
                rawDigits = digits,
                storageCode = underlying13,
                canonicalGtin14 = digits,
                gtinLong = underlying13.toLong(),
                format = GtinFormat.GTIN_14,
            )
        }
        return BarcodeClassification.GlobalGtin(
            rawDigits = digits,
            storageCode = digits,
            canonicalGtin14 = digits,
            gtinLong = digits.toLong(),
            format = GtinFormat.GTIN_14,
        )
    }

    private fun isScalePrefix(prefix2: String): Boolean =
        prefix2 == "02" || prefix2 in "20".."29"

    private fun isGlobalEan8(digits8: String): Boolean =
        digits8.length == 8 && digits8[0] != '0' && digits8[0] != '2' && validateGs1Mod10(digits8)

    private fun buildScaleBarcode(rawDigits: String, ean13: String): BarcodeClassification.ScaleVariableBarcode {
        val prefix2 = ean13.substring(0, 2)
        return BarcodeClassification.ScaleVariableBarcode(
            rawDigits = rawDigits,
            prefix2 = prefix2,
            itemCode4 = ean13.substring(2, 6),
            rawPayload6 = ean13.substring(6, 12).toLong(),
            itemCode5 = ean13.substring(2, 7),
            rawPayload5 = ean13.substring(7, 12).toLong(),
            payloadKindHint = ScalePayloadKind.UNKNOWN,
        )
    }
}
