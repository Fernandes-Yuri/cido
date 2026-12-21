package br.com.jotta.core.domain.notification

import br.com.jotta.core.domain.model.ParsedNotificationResult
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionStatus
import br.com.jotta.core.domain.normalize.PtBrNormalizer

/**
 * Generic opt-in notification parser for NLS v1.
 * Extracts amount in cents, direction, counterparty and confidence (`0..1000`).
 * Results with `confidenceMilli >= 750` are marked [TransactionStatus.CONFIRMED]; lower go to
 * [TransactionStatus.PENDING_REVIEW].
 */
object GenericNotificationParser {
    const val AUTO_CONFIRM_THRESHOLD_MILLI: Int = 750

    private val MONEY_REGEX = Regex("R\\$\\s*(\\d{1,5}(?:\\.\\d{3})*,\\d{2}|\\d{1,5}\\.\\d{2})", RegexOption.IGNORE_CASE)

    private val EXPENSE_KEYWORDS = listOf(
        "pix enviado", "compra aprovada", "compra no", "compra realizada", "voce pagou",
        "pagamento efetuado", "pagamento realizado", "debito", "pago", "compra", "enviado", "transferiu",
    )
    private val INCOME_KEYWORDS = listOf(
        "pix recebido", "transferencia recebida", "voce recebeu", "recebido", "creditado",
        "credito", "estorno", "reembolso", "deposito",
    )
    private val COUNTERPARTY_PATTERNS = listOf(
        Regex("(?:compra\\s+(?:aprovada|realizada)?\\s*(?:no\\s+debito|no\\s+credito)?\\s*(?:em|no|na)|pago\\s+para|pix\\s+enviado\\s+para|enviado\\s+para|recebido\\s+de|transferencia\\s+recebida\\s+de|reembolso\\s+de|estorno\\s+de)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
        Regex("(?:voce\\s+recebeu|voce\\s+pagou|transferencia\\s+de|pix\\s+de)\\s+r\\$\\s*[\\d.,]+\\s+(?:de|para)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
        Regex("\\bem\\s+([^.,;\\n\\r]+?)(?:\\s+(?:no\\s+dia|as|em|\\d{2}/\\d{2})|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)),
    )
    private val TRAILING_NOISE_REGEX = Regex("\\s+(?:no\\s+cartao|final\\s+\\d+|no\\s+valor|pelo\\s+app|em\\s+\\d{2}/\\d{2}|as\\s+\\d{2}:\\d{2}).*$", RegexOption.IGNORE_CASE)

    fun parse(title: String?, text: String?, bigText: String? = null): ParsedNotificationResult? {
        val combined = listOfNotNull(bigText, text, title)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        if (combined.isBlank()) return null

        val moneyMatch = MONEY_REGEX.find(combined) ?: return null
        val amountCents = PtBrNormalizer.parsePositiveMoneyCents(moneyMatch.groupValues[1]) ?: return null
        val normalized = PtBrNormalizer.stripAccents(combined).lowercase()

        val matchedExpense = EXPENSE_KEYWORDS.filter { normalized.contains(it) }
        val matchedIncome = INCOME_KEYWORDS.filter { normalized.contains(it) }

        val direction = when {
            matchedIncome.isNotEmpty() && matchedExpense.isEmpty() -> TransactionDirection.INCOME
            matchedExpense.isNotEmpty() && matchedIncome.isEmpty() -> TransactionDirection.EXPENSE
            matchedIncome.any { it.contains("recebido") || it.contains("estorno") || it.contains("reembolso") } ->
                TransactionDirection.INCOME
            else -> TransactionDirection.EXPENSE
        }
        val matchedKeywords = (matchedIncome + matchedExpense).distinct()

        val counterpartyRaw = extractCounterparty(normalized, combined)
        val counterpartyNorm = PtBrNormalizer.normalizeCounterparty(counterpartyRaw)

        var confidence = 450 // valid BRL amount found
        if (matchedKeywords.isNotEmpty()) confidence += 250
        if (matchedIncome.isNotEmpty() && matchedExpense.isNotEmpty()) confidence -= 150
        if (counterpartyNorm.length >= 3) confidence += 200
        if (matchedKeywords.any { it.contains("pix") || it.contains("compra aprovada") || it.contains("estorno") }) {
            confidence += 100
        }
        val clampedConfidence = confidence.coerceIn(0, 1_000)

        return ParsedNotificationResult(
            amountCents = amountCents,
            direction = direction,
            counterpartyRaw = counterpartyRaw,
            counterpartyNorm = counterpartyNorm,
            confidenceMilli = clampedConfidence,
            status = if (clampedConfidence >= AUTO_CONFIRM_THRESHOLD_MILLI) {
                TransactionStatus.CONFIRMED
            } else {
                TransactionStatus.PENDING_REVIEW
            },
            matchedKeywords = matchedKeywords,
        )
    }

    private fun extractCounterparty(normalized: String, original: String): String {
        for (pattern in COUNTERPARTY_PATTERNS) {
            val match = pattern.find(normalized) ?: continue
            val groupRange = match.groups[1]?.range ?: continue
            val normCandidate = match.groupValues[1].trim()
            val noiseMatch = TRAILING_NOISE_REGEX.find(normCandidate)
            val candidate = if (normalized.length == original.length && groupRange.last < original.length) {
                original.substring(groupRange).trim()
            } else {
                normCandidate
            }
            val cleaned = when {
                noiseMatch == null -> candidate
                candidate.length == normCandidate.length -> candidate.substring(0, noiseMatch.range.first).trim()
                else -> normCandidate.substring(0, noiseMatch.range.first).trim()
            }
            if (cleaned.length >= 2) return cleaned
        }
        return ""
    }
}
