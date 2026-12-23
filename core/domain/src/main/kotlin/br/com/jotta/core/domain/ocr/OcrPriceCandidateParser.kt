package br.com.jotta.core.domain.ocr

import br.com.jotta.core.domain.model.ExactMoneyMath
import br.com.jotta.core.domain.model.NormalizedBounds
import br.com.jotta.core.domain.model.OcrPriceCandidate
import br.com.jotta.core.domain.model.OcrPriceParseResult
import br.com.jotta.core.domain.model.OcrPricePreference
import br.com.jotta.core.domain.model.OcrTextBlock
import br.com.jotta.core.domain.model.PriceKind
import br.com.jotta.core.domain.normalize.PtBrNormalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Platform-agnostic multi-price shelf-label parser for Brazilian supermarkets.
 *
 * Extracts every candidate price alongside spatial context modifiers (`CLUB`, `WHOLESALE`,
 * `PER_KG`, `STRIKETHROUGH_OLD`, `REGULAR`) so the confirmation sheet never silently picks the
 * wrong price.
 */
internal val shelfUrl = Regex("""(?i)https?://|www\.|\.(?:com|br)\b""")

object OcrPriceCandidateParser {
    private val packSize = Regex("""(?i)\b(?:fd|cx|fardo|caixa)\s*(?:c/\s*|com\s+)?(\d{1,3})(?:[.,]00)?(?![.,]\d|\d)""")
    private val quantityPrefix = Regex("""(?i)\bc/\s*$""")

    private val CURRENCY_PRICE_REGEX = Regex(
        "R\\$\\s*(?:un\\.?\\s*)?(\\d{1,5}(?:\\.\\d{3})*,\\d{2}|\\d{1,5}\\.\\d{2}|\\d{1,5})(?![\\d.,])",
        RegexOption.IGNORE_CASE,
    )
    private val DECIMAL_PRICE_REGEX = Regex(
        "(?<![\\d.,])(\\d{1,4}[.,]\\d{2})(?!\\s*(?:kg|g|gr|mg|mcg|ml|l|lt|cm|mm|m|un|und|unid|unidades|cx|fd|pct)\\b|[\\d.,])",
        RegexOption.IGNORE_CASE,
    )
    private val OCR_RS_PREFIX_REGEX = Regex("\\b(?:r\\s*\\$|rs)\\s+(?=\\d)", RegexOption.IGNORE_CASE)
    private val OCR_DECIMAL_SPACE_REGEX = Regex("(\\d)\\s*([.,])\\s*(\\d{2})(?!\\d)")

    private val CLUB_KEYWORDS = listOf(
        "clube", "app", "fidelidade", "meu ", "economize", "desconto",
    )
    private val WHOLESALE_KEYWORDS = listOf(
        "atacado", "a partir", "cx c/", "caixa c/",
    )
    private val WHOLESALE_LEVE_REGEX = Regex(
        "\\bleve\\s+\\d{1,2}(?!\\d|\\s*(?:kg|g|gr|mg|mcg|ml|l|lt|cm|mm|m)\\b)",
        RegexOption.IGNORE_CASE,
    )
    private val PER_KG_REGEX = Regex(
        "(?:(?:/|\\bpor\\s+|\\bp/\\s*|\\bo\\s+)kg\\b|\\b100\\s*g\\b|\\bquilo\\b|\\bpor\\s+litro\\b|/l\\b)",
        RegexOption.IGNORE_CASE,
    )
    private val WHOLESALE_QTY_REGEX = Regex(
        "(?:a\\s+partir\\s+(?:de\\s+)?|leve\\s+|min(?:imo)?\\s*:?\\s*|cx\\s*(?:c/|com)?\\s*)(\\d{1,3})\\s*(?:un|und|unid|unidades|pecas|pcs|pct|garrafas|latas)?",
        RegexOption.IGNORE_CASE,
    )
    private val UN_QTY_REGEX = Regex("(\\d{1,3})\\s*(?:un|und|unid|unidades)\\b", RegexOption.IGNORE_CASE)
    private val DE_POR_REGEX = Regex(
        "\\bde:?\\s*(?:r\\$\\s*)?(\\d{1,5}(?:\\.\\d{3})*,\\d{2}|\\d{1,5}\\.\\d{2}).{0,24}?\\bpor:?\\s*(?:r\\$\\s*)?(\\d{1,5}(?:\\.\\d{3})*,\\d{2}|\\d{1,5}\\.\\d{2})",
        RegexOption.IGNORE_CASE,
    )
    private val PRICE_CONTEXT_HINT_REGEX = Regex("(?:r\\$|/kg|kg|100g|\\bun\\b|por\\b|de:?\\b|clube|app|atacado|leve)", RegexOption.IGNORE_CASE)

    fun parse(
        blocks: List<OcrTextBlock>,
        preference: OcrPricePreference = OcrPricePreference.ASK,
        roi: NormalizedBounds? = null,
    ): OcrPriceParseResult {
        if (blocks.isEmpty()) {
            return OcrPriceParseResult(
                candidates = emptyList(),
                suggestedCandidate = null,
                requiresUserSelection = false,
            )
        }

        if (roi != null) {
            val roiBlocks = blocks.filter { b ->
                b.bounds.centerX in roi.left..roi.right && b.bounds.centerY in roi.top..roi.bottom
            }
            if (roiBlocks.isNotEmpty()) {
                val roiResult = parseInternal(roiBlocks, preference)
                if (roiResult.candidates.isNotEmpty()) return roiResult
            }
        }

        return parseInternal(blocks, preference)
    }

    private fun parseInternal(
        blocks: List<OcrTextBlock>,
        preference: OcrPricePreference,
    ): OcrPriceParseResult {
        val candidates = mutableListOf<OcrPriceCandidate>()

        val normalizedBlocks = blocks.map { block ->
            val clean = block.text.lineSequence().filterNot(shelfUrl::containsMatchIn).joinToString(" ")
            block.copy(text = normalizeOcrPriceText(clean))
        }
        for ((index, block) in normalizedBlocks.withIndex()) {
            val blockText = block.text.trim()
            if (blockText.isEmpty()) continue

            val sameLineContext = gatherSameLineContext(normalizedBlocks, index)
            val nearbyContext = gatherNearbyContext(normalizedBlocks, index)
            val blockNorm = PtBrNormalizer.stripAccents(blockText).lowercase()
            val lineNorm = PtBrNormalizer.stripAccents(sameLineContext).lowercase()
            val nearbyNorm = PtBrNormalizer.stripAccents(nearbyContext).lowercase()

            // First check inline "DE R$ X POR R$ Y" inside the same block or line.
            val dePorMatches = findDePorPrices(blockNorm)
            val matchedRanges = mutableListOf<IntRange>()

            CURRENCY_PRICE_REGEX.findAll(blockText).forEach { match ->
                matchedRanges.add(match.range)
                val rawAmount = match.groupValues[1]
                val cents = PtBrNormalizer.parsePositiveMoneyCents(rawAmount) ?: return@forEach
                val windowStart = (match.range.first - 24).coerceAtLeast(0)
                val windowEnd = (match.range.last + 1 + 32).coerceAtMost(blockNorm.length)
                val localWindow = blockNorm.substring(windowStart, windowEnd)
                val localPrefix = blockNorm.substring(windowStart, match.range.first.coerceAtMost(blockNorm.length))
                val candidate = buildCandidate(
                    priceCents = cents,
                    rawText = match.value.trim(),
                    localWindow = localWindow,
                    localPrefix = localPrefix,
                    lineNorm = lineNorm,
                    nearbyNorm = nearbyNorm,
                    dePorOldPrices = dePorMatches.first,
                    dePorNewPrices = dePorMatches.second,
                    confidenceMilli = 950,
                    contextSnippet = sameLineContext.take(80),
                    bounds = block.bounds,
                )
                candidates.add(candidate)
            }

            // Fallback for bare decimals (e.g., "12,99" or "4.99") when contextual hints exist
            // OR when no explicit currency price was found in this block.
            DECIMAL_PRICE_REGEX.findAll(blockText).forEach { match ->
                if (matchedRanges.any { match.range.first in it || match.range.last in it }) return@forEach
                if (quantityPrefix.containsMatchIn(blockText.take(match.range.first))) return@forEach
                val hasHint = PRICE_CONTEXT_HINT_REGEX.containsMatchIn(nearbyNorm)
                if (!hasHint && matchedRanges.isNotEmpty()) return@forEach
                val cents = PtBrNormalizer.parsePositiveMoneyCents(match.groupValues[1]) ?: return@forEach
                val windowStart = (match.range.first - 24).coerceAtLeast(0)
                val windowEnd = (match.range.last + 1 + 32).coerceAtMost(blockNorm.length)
                val localWindow = blockNorm.substring(windowStart, windowEnd)
                val localPrefix = blockNorm.substring(windowStart, match.range.first.coerceAtMost(blockNorm.length))
                val candidate = buildCandidate(
                    priceCents = cents,
                    rawText = match.groupValues[1],
                    localWindow = localWindow,
                    localPrefix = localPrefix,
                    lineNorm = lineNorm,
                    nearbyNorm = nearbyNorm,
                    dePorOldPrices = dePorMatches.first,
                    dePorNewPrices = dePorMatches.second,
                    confidenceMilli = 820,
                    contextSnippet = sameLineContext.take(80),
                    bounds = block.bounds,
                )
                candidates.add(candidate)
            }
        }

        // Cross-block DE ... / POR ... detection when "DE R$ 15,99" and "POR R$ 12,99" are separate blocks.
        val resolved = resolveCrossBlockDePor(candidates)
        val sizes = normalizedBlocks.flatMap { block ->
            packSize.findAll(block.text).map { it.groupValues[1].toLong() }.toList()
        }.filter { it > 1 }.distinct()
        val eligible = resolved.filter { it.priceKind == PriceKind.REGULAR || it.priceKind == PriceKind.WHOLESALE }
        val pairs = sizes.flatMap { size ->
            eligible.mapNotNull { unit ->
                val total = eligible.find { abs(it.priceCents - unit.priceCents * size) <= 1 && it != unit }
                total?.let { Triple(unit, it, size) }
            }
        }
        val deduplicated = resolved.map { candidate ->
            val pack = pairs.find { it.second == candidate }
            val unit = pairs.find { it.first == candidate }
            when {
                pack != null -> candidate.copy(priceKind = PriceKind.REGULAR, packUnits = pack.third, minQuantityMilli = 1_000L)
                unit != null -> candidate.copy(priceKind = PriceKind.WHOLESALE, minQuantityMilli = unit.third * 1_000L)
                else -> candidate
            }
        }
            .distinctBy { Triple(it.priceCents, it.priceKind, it.minQuantityMilli) }
            .sortedWith(
                compareBy<OcrPriceCandidate> { it.priceKind == PriceKind.STRIKETHROUGH_OLD }
                    .thenBy { it.priceCents },
            )

        val selectable = deduplicated.filter { it.priceKind != PriceKind.STRIKETHROUGH_OLD }
        val requiresSelection = selectable.size > 1
        val suggested = when {
            selectable.isEmpty() -> null
            selectable.size == 1 -> selectable.first()
            preference == OcrPricePreference.ASK -> null
            preference == OcrPricePreference.REGULAR ->
                selectable.filter { it.priceKind == PriceKind.REGULAR && it.packUnits == null }.minByOrNull { it.priceCents }
                    ?: selectable.minByOrNull { it.priceCents }
            preference == OcrPricePreference.LOWEST ->
                selectable.minByOrNull { it.priceCents }
            else -> null
        }

        return OcrPriceParseResult(
            candidates = deduplicated,
            suggestedCandidate = suggested,
            requiresUserSelection = requiresSelection,
        )
    }

    private fun buildCandidate(
        priceCents: Long,
        rawText: String,
        localWindow: String,
        localPrefix: String,
        lineNorm: String,
        nearbyNorm: String,
        dePorOldPrices: Set<Long>,
        dePorNewPrices: Set<Long>,
        confidenceMilli: Int,
        contextSnippet: String,
        bounds: NormalizedBounds,
    ): OcrPriceCandidate {
        val isOldDePor = priceCents in dePorOldPrices ||
            (Regex("\\bde:?\\s*$").containsMatchIn(localPrefix) && lineNorm.contains("por"))
        val isNewDePor = priceCents in dePorNewPrices

        val contextForKind = when {
            isOldDePor -> ""
            isNewDePor -> localWindow
            else -> localWindow.ifBlank { lineNorm }.ifBlank { nearbyNorm }
        }

        val kind = when {
            isOldDePor -> PriceKind.STRIKETHROUGH_OLD
            CLUB_KEYWORDS.any { localWindow.contains(it) || lineNorm.contains(it) } -> PriceKind.CLUB
            isWholesaleContext(localWindow, lineNorm) -> PriceKind.WHOLESALE
            PER_KG_REGEX.containsMatchIn(localWindow) || PER_KG_REGEX.containsMatchIn(lineNorm) -> PriceKind.PER_KG
            CLUB_KEYWORDS.any { nearbyNorm.contains(it) } && isOnlyModifierNear(nearbyNorm, CLUB_KEYWORDS) -> PriceKind.CLUB
            PER_KG_REGEX.containsMatchIn(nearbyNorm) && localWindow.contains("kg") -> PriceKind.PER_KG
            else -> PriceKind.REGULAR
        }

        val minQtyMilli = if (kind == PriceKind.WHOLESALE) {
            extractMinQuantityMilli(localWindow, lineNorm, contextForKind, nearbyNorm)
        } else {
            ExactMoneyMath.MILLI_SCALE
        }

        return OcrPriceCandidate(
            priceCents = priceCents,
            priceKind = kind,
            rawText = rawText,
            minQuantityMilli = minQtyMilli,
            contextSnippet = contextSnippet,
            confidenceMilli = confidenceMilli,
            bounds = bounds,
        )
    }

    private fun normalizeOcrPriceText(raw: String): String {
        var text = OCR_RS_PREFIX_REGEX.replace(raw, "R\\$ ")
        text = OCR_DECIMAL_SPACE_REGEX.replace(text, "$1$2$3")
        return text
    }

    private fun isWholesaleContext(localWindow: String, lineNorm: String): Boolean {
        if (WHOLESALE_KEYWORDS.any { localWindow.contains(it) || lineNorm.contains(it) }) return true
        if (WHOLESALE_LEVE_REGEX.containsMatchIn(localWindow) || WHOLESALE_LEVE_REGEX.containsMatchIn(lineNorm)) return true
        val qtyMatch = UN_QTY_REGEX.find(lineNorm)
        val qty = qtyMatch?.groupValues?.get(1)?.toIntOrNull()
        return qty != null && qty >= 2
    }

    private fun isOnlyModifierNear(nearbyNorm: String, keywords: List<String>): Boolean {
        val hasClub = keywords.any { nearbyNorm.contains(it) }
        val hasWholesale = WHOLESALE_KEYWORDS.any { nearbyNorm.contains(it) }
        return hasClub && !hasWholesale && !nearbyNorm.contains("regular") && !nearbyNorm.contains("de:")
    }

    private fun extractMinQuantityMilli(vararg texts: String): Long {
        for (text in texts) {
            WHOLESALE_QTY_REGEX.find(text)?.groupValues?.get(1)?.toLongOrNull()?.let { qty ->
                if (qty >= 2L) return qty * ExactMoneyMath.MILLI_SCALE
            }
            UN_QTY_REGEX.find(text)?.groupValues?.get(1)?.toLongOrNull()?.let { qty ->
                if (qty >= 2L) return qty * ExactMoneyMath.MILLI_SCALE
            }
        }
        return 2L * ExactMoneyMath.MILLI_SCALE
    }

    private fun findDePorPrices(blockNorm: String): Pair<Set<Long>, Set<Long>> {
        val oldPrices = mutableSetOf<Long>()
        val newPrices = mutableSetOf<Long>()
        DE_POR_REGEX.findAll(blockNorm).forEach { match ->
            PtBrNormalizer.parsePositiveMoneyCents(match.groupValues[1])?.let(oldPrices::add)
            PtBrNormalizer.parsePositiveMoneyCents(match.groupValues[2])?.let(newPrices::add)
        }
        return oldPrices to newPrices
    }

    private fun resolveCrossBlockDePor(candidates: List<OcrPriceCandidate>): List<OcrPriceCandidate> {
        val hasDeToken = candidates.any {
            val s = PtBrNormalizer.stripAccents(it.contextSnippet).lowercase()
            Regex("\\bde:?\\b").containsMatchIn(s) && !s.contains("por")
        }
        val hasPorToken = candidates.any {
            val s = PtBrNormalizer.stripAccents(it.contextSnippet).lowercase()
            Regex("\\bpor:?\\b").containsMatchIn(s)
        }
        if (!hasDeToken || !hasPorToken) return candidates

        return candidates.map { candidate ->
            val s = PtBrNormalizer.stripAccents(candidate.contextSnippet).lowercase()
            if (candidate.priceKind == PriceKind.REGULAR &&
                Regex("\\bde:?\\b").containsMatchIn(s) &&
                !s.contains("por")
            ) {
                candidate.copy(priceKind = PriceKind.STRIKETHROUGH_OLD)
            } else {
                candidate
            }
        }
    }

    private fun gatherSameLineContext(blocks: List<OcrTextBlock>, targetIndex: Int): String {
        val target = blocks[targetIndex].bounds
        val toleranceY = max(target.height * 0.8, 0.025)
        val maxHorizontalGap = 0.12
        return blocks
            .filter { block ->
                val b = block.bounds
                val overlapY = min(target.bottom, b.bottom) - max(target.top, b.top)
                val sameRow = overlapY > 0.0 || abs(target.centerY - b.centerY) <= toleranceY
                val gapX = max(0.0, max(target.left, b.left) - min(target.right, b.right))
                sameRow && gapX <= maxHorizontalGap
            }
            .sortedBy { it.bounds.left }
            .joinToString(" ") { it.text.trim() }
    }

    private fun gatherNearbyContext(blocks: List<OcrTextBlock>, targetIndex: Int): String {
        val target = blocks[targetIndex].bounds
        val radiusY = max(target.height * 1.8, 0.07)
        val radiusX = max(target.width * 1.1, 0.18)
        return blocks
            .filter { block ->
                val b = block.bounds
                abs(target.centerY - b.centerY) <= radiusY &&
                    abs(target.centerX - b.centerX) <= radiusX
            }
            .sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
            .joinToString(" ") { it.text.trim() }
    }
}
