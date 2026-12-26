package br.com.cido.core.domain.receipt

import br.com.cido.core.domain.model.ParsedDate
import br.com.cido.core.domain.model.ParsedReceiptResult
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.tax.BrazilianTaxIdValidator

/**
 * Pure Kotlin PT-BR parser for offline bank receipts extracted from PDFs or photos.
 *
 * Uses exact integer cents via [PtBrNormalizer] (never `Float`/`Double`) and flags low-confidence
 * receipts (`< 750` milli) as [TransactionStatus.PENDING_REVIEW].
 */
object ReceiptDocumentParser {
    const val CONFIRM_CONFIDENCE_THRESHOLD_MILLI: Int = 750

    private val LABELED_AMOUNT_REGEX = Regex(
        "\\b(?:valor\\s+(?:pago|transferido|do\\s+documento|total|final)|valor|total)\\b\\s*:?\\s*(r\\$\\s*)?(\\d{1,5}(?:\\.\\d{3})*,\\d{2}|\\d{1,5}\\.\\d{2})",
        RegexOption.IGNORE_CASE,
    )
    private val CURRENCY_AMOUNT_REGEX = Regex(
        "r\\$\\s*(\\d{1,5}(?:\\.\\d{3})*,\\d{2}|\\d{1,5}\\.\\d{2})",
        RegexOption.IGNORE_CASE,
    )

    private val INCOME_HINTS = listOf(
        "pix recebido",
        "recebido de",
        "transferencia recebida",
        "credito",
        "estorno",
        "reembolso",
        "deposito recebido",
    )
    private val EXPENSE_HINTS = listOf(
        "pix enviado",
        "pagamento de boleto",
        "comprovante de pagamento",
        "valor pago",
        "valor transferido",
        "debito",
        "compra aprovada",
        "transferencia enviada",
    )

    private val COUNTERPARTY_LABEL_REGEX = Regex(
        "^\\s*(?:para|favorecido|beneficiario|destinatario|recebedor|estabelecimento|pagador|origem|de)\\s*:\\s*(.+?)\\s*$",
        RegexOption.IGNORE_CASE,
    )
    private val DATE_TOKEN_REGEX = Regex(
        "(\\d{1,2}[/-]\\d{1,2}[/-]\\d{4}(?:\\s+(?:as\\s+)?\\d{1,2}:\\d{2}(?::\\d{2})?)?|\\d{4}-\\d{2}-\\d{2}(?:[T\\s]\\d{2}:\\d{2}(?::\\d{2})?)?|\\d{1,2}\\s+(?:de\\s+)?[a-z]{3,12}\\.?\\s+(?:de\\s+)?\\d{4}(?:\\s+(?:as\\s+)?\\d{1,2}:\\d{2})?)",
        RegexOption.IGNORE_CASE,
    )
    private val IGNORED_HEADER_HINTS = listOf(
        "comprovante",
        "recibo",
        "banco",
        "instituicao",
        "codigo de barras",
        "id transacao",
        "autenticacao",
        "obrigado",
        "cnpj",
        "cpf",
        "data",
        "valor",
        "total",
    )

    fun parse(
        rawText: String,
        defaultZoneOffsetMinutes: Int = -180,
    ): ParsedReceiptResult? {
        if (rawText.isBlank()) return null

        val lines = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val normalizedFull = PtBrNormalizer.stripAccents(rawText).lowercase()
        val hints = mutableListOf<String>()

        val amountInfo = extractAmount(lines) ?: return null
        val (amountCents, amountScore) = amountInfo
        if (amountScore >= 200) {
            hints.add("amount_labeled_brl")
        } else if (amountScore >= 150) {
            hints.add("amount_labeled_bare")
        } else {
            hints.add("amount_fallback_brl")
        }

        val (direction, hasExplicitDirection) = detectDirection(normalizedFull, hints)
        val parsedDate = extractDate(lines, defaultZoneOffsetMinutes)
        if (parsedDate != null) {
            hints.add("date_found")
        }
        val (counterpartyRaw, hasLabeledCounterparty) = extractCounterparty(lines)
        if (hasLabeledCounterparty) {
            hints.add("counterparty_labeled")
        }

        val confidence = (
            350 +
                amountScore +
                (if (hasLabeledCounterparty) 200 else 0) +
                (if (parsedDate != null) 150 else 0) +
                (if (hasExplicitDirection) 100 else 0)
            ).coerceIn(0, 1_000)

        val status = if (confidence >= CONFIRM_CONFIDENCE_THRESHOLD_MILLI) {
            TransactionStatus.CONFIRMED
        } else {
            TransactionStatus.PENDING_REVIEW
        }

        val extractedTaxId = BrazilianTaxIdValidator.extractFirstValidCnpjOrCpf(rawText)
        if (extractedTaxId != null) {
            hints.add("provider_tax_id")
        }

        return ParsedReceiptResult(
            amountCents = amountCents,
            direction = direction,
            occurredAtEpochMs = parsedDate?.epochMs,
            zoneOffsetMinutes = parsedDate?.zoneOffsetMinutes ?: defaultZoneOffsetMinutes,
            counterpartyRaw = counterpartyRaw,
            counterpartyNorm = PtBrNormalizer.normalizeCounterparty(counterpartyRaw),
            confidenceMilli = confidence,
            status = status,
            matchedHints = hints,
            rawTextSnippet = lines.joinToString(" | ").take(240),
            providerTaxId = extractedTaxId,
        )
    }

    private fun extractAmount(lines: List<String>): Pair<Long, Int>? {
        for (line in lines) {
            val normLine = PtBrNormalizer.stripAccents(line).lowercase()
            val match = LABELED_AMOUNT_REGEX.find(normLine) ?: continue
            val cents = PtBrNormalizer.parsePositiveMoneyCents(match.groupValues[2]) ?: continue
            val hasCurrency = match.groupValues[1].isNotEmpty()
            return cents to if (hasCurrency) 200 else 150
        }
        val candidates = mutableListOf<Long>()
        for (line in lines) {
            val normLine = PtBrNormalizer.stripAccents(line).lowercase()
            CURRENCY_AMOUNT_REGEX.findAll(normLine).forEach { match ->
                PtBrNormalizer.parsePositiveMoneyCents(match.groupValues[1])?.let(candidates::add)
            }
        }
        val best = candidates.maxOrNull() ?: return null
        return best to 100
    }

    private fun detectDirection(normalizedFull: String, hints: MutableList<String>): Pair<TransactionDirection, Boolean> {
        val incomeMatch = INCOME_HINTS.firstOrNull { normalizedFull.contains(it) }
        if (incomeMatch != null) {
            hints.add("dir:$incomeMatch")
            return TransactionDirection.INCOME to true
        }
        val expenseMatch = EXPENSE_HINTS.firstOrNull { normalizedFull.contains(it) }
        if (expenseMatch != null) {
            hints.add("dir:$expenseMatch")
            return TransactionDirection.EXPENSE to true
        }
        return TransactionDirection.EXPENSE to false
    }

    private fun extractDate(lines: List<String>, defaultZoneOffsetMinutes: Int): ParsedDate? {
        for (line in lines) {
            val normLine = PtBrNormalizer.stripAccents(line)
            DATE_TOKEN_REGEX.findAll(normLine).forEach { match ->
                PtBrNormalizer.parseDatePtBr(match.groupValues[1], defaultZoneOffsetMinutes)?.let { return it }
            }
        }
        return null
    }

    private fun extractCounterparty(lines: List<String>): Pair<String, Boolean> {
        for (line in lines) {
            val normLine = PtBrNormalizer.stripAccents(line)
            val match = COUNTERPARTY_LABEL_REGEX.matchEntire(normLine) ?: continue
            val colonIdx = line.indexOf(':')
            if (colonIdx in 0 until line.lastIndex) {
                val rawValue = line.substring(colonIdx + 1).trim()
                if (rawValue.length >= 2) {
                    return rawValue.take(80) to true
                }
            }
            val fallback = match.groupValues[1].trim()
            if (fallback.length >= 2) {
                return fallback.take(80) to true
            }
        }

        val inferred = lines.firstOrNull { line ->
            val norm = PtBrNormalizer.stripAccents(line).lowercase()
            norm.length in 3..64 &&
                IGNORED_HEADER_HINTS.none { norm.contains(it) } &&
                norm.any(Char::isLetter)
        }
        return (inferred?.take(80) ?: "Comprovante") to false
    }
}
