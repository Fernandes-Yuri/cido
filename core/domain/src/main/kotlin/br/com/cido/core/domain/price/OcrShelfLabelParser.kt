package br.com.cido.core.domain.price

import br.com.cido.core.domain.ocr.BrazilianStorePrograms
import br.com.cido.core.domain.model.NormalizedBounds
import br.com.cido.core.domain.model.OcrTextBlock
import br.com.cido.core.domain.model.PriceKind
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.ocr.shelfUrl
import java.util.Locale
import kotlin.math.abs

/**
 * Extracts a clean product title, brand and physical measure draft from raw supermarket shelf-label
 * OCR blocks, filtering out pure price/promo/barcode noise lines.
 */
object OcrShelfLabelParser {
    private val NOISE_LINE_REGEX = Regex(
        "^(?:r\\$|de\\b.*\\bpor\\b|por\\b|clube\\b|meu\\s+|app\\b|atacado\\b|a\\s+partir\\b|" +
            "leve\\b|oferta\\b|promocao\\b|valido\\b|validade\\b|economize\\b|desconto\\b|" +
            "preco\\b|valor\\b|cartao\\b|fidelidade\\b|cod\\b|codigo\\b|ean\\b|sku\\b|plu\\b|" +
            "r\\$/kg|por\\s+kg|por\\s+litro)",
        RegexOption.IGNORE_CASE,
    )
    private val PRICE_FRAGMENT_REGEX = Regex(
        "(?:r\\s*\\$|\\brs\\b|\\$)\\s*\\d{1,5}(?:[.\\s]\\d{3})*(?:\\s*[.,]\\s*\\d{2})?|" +
            "(?<![\\d.,])\\d{1,4}\\s*[.,]\\s*\\d{2}(?!\\s*(?:kg|g|gr|mg|mcg|ml|l|lt|cm|mm|m)\\b|\\d)|" +
            "(?:r\\s*\\$|\\$)",
        RegexOption.IGNORE_CASE,
    )
    private val LONG_DIGIT_SEQ_REGEX = Regex("\\b\\d{6,}\\b")

    fun parse(
        blocks: List<OcrTextBlock>,
        knownUserBrands: Set<String> = emptySet(),
        selectedPriceKind: PriceKind? = null,
        roi: NormalizedBounds? = null,
        anchorBounds: NormalizedBounds? = null,
    ): ShelfLabelDraft? {
        if (blocks.isEmpty()) return null

        if (roi != null) {
            val roiBlocks = blocks.filter { b ->
                b.bounds.centerX in roi.left..roi.right && b.bounds.centerY in roi.top..roi.bottom
            }
            if (roiBlocks.isNotEmpty()) {
                val roiDraft = parseInternal(roiBlocks, knownUserBrands, selectedPriceKind, anchorBounds)
                if (roiDraft != null) return roiDraft
            }
        }

        return parseInternal(blocks, knownUserBrands, selectedPriceKind, anchorBounds)
    }

    private fun parseInternal(
        blocks: List<OcrTextBlock>,
        knownUserBrands: Set<String>,
        selectedPriceKind: PriceKind?,
        anchorBounds: NormalizedBounds?,
    ): ShelfLabelDraft? {
        val candidateLines = mutableListOf<Pair<NormalizedBounds, String>>()
        val measureCompanionLines = mutableListOf<Pair<NormalizedBounds, String>>()
        for (block in blocks) {
            val bounds = block.bounds
            block.text.lineSequence()
                .map { it.trim() }
                .filter { it.length >= 2 && !shelfUrl.containsMatchIn(it) }
                .forEach { rawLine ->
                    val cleanedLine = cleanNoiseFromLine(rawLine)
                    if (isCandidateProductLine(cleanedLine)) {
                        candidateLines.add(bounds to cleanedLine)
                    } else if (isMeasureCompanionLine(cleanedLine)) {
                        measureCompanionLines.add(bounds to cleanedLine)
                    }
                }
        }

        if (candidateLines.isEmpty()) return null

        val sortedByPosition = candidateLines.sortedBy { it.first.top }
        val primaryEntry = sortedByPosition.maxByOrNull { (bounds, line) ->
            scoreProductLine(line, bounds, anchorBounds)
        } ?: return null
        val primary = primaryEntry.second

        // If a companion line carries a net measure/count (including short lines like "1L" or "5kg")
        // and the primary didn't include one, append it so the parser captures both title and measure.
        var combined = primary
        val primaryIdentity = ProductIdentityParser.parse(
            rawLabel = primary,
            knownUserBrands = knownUserBrands,
            isPerKgHint = selectedPriceKind == PriceKind.PER_KG,
        )
        if (!primaryIdentity.measureSignature.hasExplicitMeasure) {
            val allCompanions = (measureCompanionLines + sortedByPosition)
                .sortedBy { (bounds, _) ->
                    val dy = abs(bounds.centerY - primaryEntry.first.centerY)
                    val dx = abs(bounds.centerX - primaryEntry.first.centerX)
                    dy * 2.0 + dx
                }
                .map { it.second }
            val companion = allCompanions.firstOrNull { line ->
                line != primary && ProductIdentityParser.parse(
                    rawLabel = line,
                    knownUserBrands = knownUserBrands,
                    isPerKgHint = selectedPriceKind == PriceKind.PER_KG,
                ).measureSignature.hasExplicitMeasure
            }
            if (companion != null) {
                combined = "$primary $companion"
            }
        }

        val finalIdentity = ProductIdentityParser.parse(
            rawLabel = combined,
            knownUserBrands = knownUserBrands,
            isPerKgHint = selectedPriceKind == PriceKind.PER_KG,
        )

        val brand = finalIdentity.brandNorm
        val withoutBrand = if (brand == null) combined else {
            val match = Regex("""\b${Regex.escape(brand)}\b""", RegexOption.IGNORE_CASE)
                .find(PtBrNormalizer.stripAccents(combined))
            if (match == null) combined else combined.removeRange(match.range)
        }
        val displayTitle = withoutBrand
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                if (word.any(Char::isDigit) || word.length <= 2) {
                    word.uppercase(Locale.ROOT)
                } else {
                    word.lowercase(Locale.ROOT).replaceFirstChar {
                        if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString()
                    }
                }
            }

        return ShelfLabelDraft(
            productName = displayTitle,
            brand = finalIdentity.brandRaw,
            identity = finalIdentity,
        )
    }

    private fun cleanNoiseFromLine(raw: String): String {
        val product = raw.replace(Regex("""(?i)\b(?:fd|cx)\s*(?:c/\s*)?\d+(?:[.,]00)?\s*(?:un(?:d|id)?\.?)?\b"""), " ")
            .replace(Regex("""(?i)\btipo(?=\d)"""), "Tipo ")
            .replace(Regex("""(?i)R\$\s*UN\b"""), "R$")
        var line = PRICE_FRAGMENT_REGEX.replace(product, " ")
        line = LONG_DIGIT_SEQ_REGEX.replace(line, " ")
        return line.replace(Regex("\\s+"), " ").trim(' ', '-', ':', '|', '*', '/')
    }

    private fun isCandidateProductLine(line: String): Boolean {
        if (line.length < 3) return false
        val norm = PtBrNormalizer.stripAccents(line).lowercase(Locale.ROOT)
        if (BrazilianStorePrograms.detect(norm) != null) return false
        if (NOISE_LINE_REGEX.containsMatchIn(norm)) return false
        val letters = line.count(Char::isLetter)
        if (letters < 3) return false
        val digits = line.count(Char::isDigit)
        if (digits > letters * 2) return false
        return true
    }

    private fun isMeasureCompanionLine(line: String): Boolean {
        if (line.length < 2) return false
        val norm = PtBrNormalizer.stripAccents(line).lowercase(Locale.ROOT)
        if (BrazilianStorePrograms.detect(norm) != null) return false
        if (NOISE_LINE_REGEX.containsMatchIn(norm)) return false
        if (line.contains("r$", ignoreCase = true)) return false
        return ProductIdentityParser.parse(line).measureSignature.hasExplicitMeasure
    }

    private fun scoreProductLine(line: String, bounds: NormalizedBounds, anchorBounds: NormalizedBounds?): Int {
        val letters = line.count(Char::isLetter)
        val hasMeasureBonus = if (ProductIdentityParser.parse(line).measureSignature.hasExplicitMeasure) 18 else 0
        val lengthBonus = letters.coerceAtMost(35)
        val spatialScore = if (anchorBounds != null) {
            val dx = abs(bounds.centerX - anchorBounds.centerX)
            val dy = anchorBounds.centerY - bounds.centerY // positive when line is above price
            val horizontalBonus = if (dx <= 0.28) 25 else (-((dx - 0.28) * 100.0).toInt()).coerceAtLeast(-45)
            val verticalBonus = when {
                dy in 0.0..0.28 -> 28 - (dy * 45.0).toInt() // right above price
                dy in -0.08..0.0 -> 20 // same line as price
                dy > 0.28 -> (10 - ((dy - 0.28) * 90.0).toInt()).coerceAtLeast(-40)
                else -> (6 - (abs(dy) * 70.0).toInt()).coerceAtLeast(-30)
            }
            horizontalBonus + verticalBonus
        } else {
            ((1.0 - bounds.top.coerceIn(0.0, 1.0)) * 20.0).toInt()
        }
        return lengthBonus + hasMeasureBonus + spatialScore
    }
}
