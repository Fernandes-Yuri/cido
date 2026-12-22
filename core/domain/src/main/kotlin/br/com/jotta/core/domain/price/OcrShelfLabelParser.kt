package br.com.jotta.core.domain.price

import br.com.jotta.core.domain.model.OcrTextBlock
import br.com.jotta.core.domain.model.PriceKind
import br.com.jotta.core.domain.normalize.PtBrNormalizer
import java.util.Locale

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
        "r\\$\\s*\\d{1,5}(?:\\.\\d{3})*,\\d{2}|\\b\\d{1,4},\\d{2}\\b",
        RegexOption.IGNORE_CASE,
    )
    private val LONG_DIGIT_SEQ_REGEX = Regex("\\b\\d{6,}\\b")

    fun parse(
        blocks: List<OcrTextBlock>,
        knownUserBrands: Set<String> = emptySet(),
        selectedPriceKind: PriceKind? = null,
    ): ShelfLabelDraft? {
        if (blocks.isEmpty()) return null

        val candidateLines = mutableListOf<Pair<Double, String>>()
        val measureCompanionLines = mutableListOf<Pair<Double, String>>()
        for (block in blocks) {
            val top = block.bounds.top
            block.text.lineSequence()
                .map { it.trim() }
                .filter { it.length >= 2 }
                .forEach { rawLine ->
                    val cleanedLine = cleanNoiseFromLine(rawLine)
                    if (isCandidateProductLine(cleanedLine)) {
                        candidateLines.add(top to cleanedLine)
                    } else if (isMeasureCompanionLine(cleanedLine)) {
                        measureCompanionLines.add(top to cleanedLine)
                    }
                }
        }

        if (candidateLines.isEmpty()) return null

        // Prefer lines near the top of the shelf label that have rich letter content.
        val sortedByPosition = candidateLines.sortedBy { it.first }
        val primary = sortedByPosition.maxByOrNull { (top, line) ->
            scoreProductLine(line, top)
        }?.second ?: return null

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
                .sortedBy { it.first }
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

        val displayTitle = combined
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
        var line = PRICE_FRAGMENT_REGEX.replace(raw, " ")
        line = LONG_DIGIT_SEQ_REGEX.replace(line, " ")
        return line.replace(Regex("\\s+"), " ").trim(' ', '-', ':', '|', '*')
    }

    private fun isCandidateProductLine(line: String): Boolean {
        if (line.length < 3) return false
        val norm = PtBrNormalizer.stripAccents(line).lowercase(Locale.ROOT)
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
        if (NOISE_LINE_REGEX.containsMatchIn(norm)) return false
        if (line.contains("r$", ignoreCase = true)) return false
        return ProductIdentityParser.parse(line).measureSignature.hasExplicitMeasure
    }

    private fun scoreProductLine(line: String, top: Double): Int {
        val letters = line.count(Char::isLetter)
        val hasMeasureBonus = if (ProductIdentityParser.parse(line).measureSignature.hasExplicitMeasure) 18 else 0
        val topBonus = ((1.0 - top.coerceIn(0.0, 1.0)) * 20.0).toInt()
        val lengthBonus = letters.coerceAtMost(35)
        return lengthBonus + hasMeasureBonus + topBonus
    }
}
