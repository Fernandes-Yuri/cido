package br.com.jotta.core.domain.notification

import br.com.jotta.core.domain.account.NotificationPaymentExtractor
import br.com.jotta.core.domain.model.ParsedNotificationResult
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionStatus
import br.com.jotta.core.domain.normalize.PtBrNormalizer

enum class NotificationRejectionReason {
    EMPTY,
    MARKETING_OR_NON_TX,
    NO_AMOUNT_OR_PATTERN,
}

sealed interface NotificationRouteDiagnosis {
    data class Accepted(val result: ParsedNotificationResult) : NotificationRouteDiagnosis
    data class Rejected(val reason: NotificationRejectionReason) : NotificationRouteDiagnosis
}

/**
 * Routes opt-in Android notifications through:
 * 1. Anti-marketing / OTP / invoice-closing filter.
 * 2. Dedicated parser rules for the 10 major Brazilian banks in [BrazilianBankCatalog].
 * 3. Safe fallback to [GenericNotificationParser] for unknown packages or layouts.
 */
object BankNotificationRouter {
    private val MONEY_REGEX = Regex(
        "R\\$\\s*(\\d{1,6}(?:\\.\\d{3})*,\\d{2}|\\d{1,6}\\.\\d{2})",
        RegexOption.IGNORE_CASE,
    )

    private val NON_TRANSACTIONAL_TERMS = listOf(
        "codigo de verificacao",
        "codigo de seguranca",
        "seu codigo",
        "token",
        "otp",
        "fatura fechada",
        "sua fatura fechou",
        "fechamento da fatura",
        "cashback disponivel",
        "limite pre-aprovado",
        "limite disponivel",
        "aumento de limite",
        "oferta",
        "promocao",
        "indique e ganhe",
        "emprestimo pre-aprovado",
        "emprestimo disponivel",
        "black friday",
        "parcelamento disponivel",
        "parcele sua fatura",
        "aproveite agora",
        "desconto exclusivo",
    )

    private val EXPLICIT_TX_OVERRIDE_TERMS = listOf(
        "compra aprovada",
        "compra realizada",
        "compra no debito",
        "compra no credito",
        "pix enviado",
        "pix recebido",
        "transferencia recebida",
        "transferencia enviada",
        "boleto pago",
        "pagamento efetuado",
        "pagamento realizado",
        "pagamento aprovado",
        "compra no cartao",
        "estorno",
        "reembolso",
        "devolucao",
        "voce recebeu um pix",
        "voce pagou",
    )

    private data class BankPattern(
        val bankId: String,
        val regex: Regex,
        val direction: TransactionDirection,
        val keyword: String,
        val counterpartyGroup: Int?,
        val confidenceMilli: Int = 920,
    )

    private val BANK_PATTERNS: List<BankPattern> = listOf(
        // Nubank
        BankPattern(
            bankId = "nubank",
            regex = Regex("compra\\s+aprovada\\s+(?:no\\s+valor\\s+de\\s+)?r\\$\\s*[\\d.,]+\\s+(?:em|no|na)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "compra aprovada",
            counterpartyGroup = 1,
            confidenceMilli = 950,
        ),
        BankPattern(
            bankId = "nubank",
            regex = Regex("voce\\s+recebeu\\s+(?:uma\\s+)?transferencia\\s+de\\s+r\\$\\s*[\\d.,]+\\s+de\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "transferencia recebida",
            counterpartyGroup = 1,
            confidenceMilli = 950,
        ),
        BankPattern(
            bankId = "nubank",
            regex = Regex("pix\\s+enviado\\s+(?:de\\s+)?r\\$\\s*[\\d.,]+\\s+para\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "pix enviado",
            counterpartyGroup = 1,
            confidenceMilli = 950,
        ),
        BankPattern(
            bankId = "nubank",
            regex = Regex("pix\\s+recebido\\s+(?:de\\s+)?r\\$\\s*[\\d.,]+\\s+de\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "pix recebido",
            counterpartyGroup = 1,
            confidenceMilli = 950,
        ),
        // Inter
        BankPattern(
            bankId = "inter",
            regex = Regex("(?:compra\\s+aprovada|pagamento\\s+realizado)\\s*[:\\-]?\\s*r\\$\\s*[\\d.,]+\\s+(?:em|no|na|para)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "compra aprovada",
            counterpartyGroup = 1,
            confidenceMilli = 920,
        ),
        BankPattern(
            bankId = "inter",
            regex = Regex("pix\\s+recebido\\s*[:\\-]?\\s*r\\$\\s*[\\d.,]+\\s+de\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "pix recebido",
            counterpartyGroup = 1,
            confidenceMilli = 930,
        ),
        // Itaú / iti / Itaucard
        BankPattern(
            bankId = "itau",
            regex = Regex("compra\\s+(?:no\\s+(?:credito|debito)\\s+)?aprovada\\s+(?:no\\s+valor\\s+de\\s+|de\\s+)?r\\$\\s*[\\d.,]+\\s+(?:em|no|na)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "compra aprovada",
            counterpartyGroup = 1,
            confidenceMilli = 940,
        ),
        BankPattern(
            bankId = "itau",
            regex = Regex("compra\\s+no\\s+cartao[^\\n\\r]*?r\\$\\s*[\\d.,]+\\s+(?:em|no|na)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "compra cartao",
            counterpartyGroup = 1,
            confidenceMilli = 930,
        ),
        BankPattern(
            bankId = "itau",
            regex = Regex("pix\\s+enviado\\s*[:\\-]?\\s*(?:de\\s+|no\\s+valor\\s+de\\s+)?r\\$\\s*[\\d.,]+\\s+para\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "pix enviado",
            counterpartyGroup = 1,
            confidenceMilli = 940,
        ),
        BankPattern(
            bankId = "itau",
            regex = Regex("pix\\s+recebido\\s*[:\\-]?\\s*(?:de\\s+|no\\s+valor\\s+de\\s+)?r\\$\\s*[\\d.,]+\\s+de\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "pix recebido",
            counterpartyGroup = 1,
            confidenceMilli = 940,
        ),
        BankPattern(
            bankId = "itau",
            regex = Regex("transferencia\\s+enviada\\s*[:\\-]?\\s*(?:de\\s+|no\\s+valor\\s+de\\s+)?r\\$\\s*[\\d.,]+\\s+para\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "transferencia enviada",
            counterpartyGroup = 1,
            confidenceMilli = 920,
        ),
        BankPattern(
            bankId = "itau",
            regex = Regex("transferencia\\s+recebida\\s*[:\\-]?\\s*(?:de\\s+|no\\s+valor\\s+de\\s+)?r\\$\\s*[\\d.,]+\\s+de\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "transferencia recebida",
            counterpartyGroup = 1,
            confidenceMilli = 920,
        ),
        BankPattern(
            bankId = "itau",
            regex = Regex("(?:boleto\\s+pago|pagamento\\s+efetuado)\\s*[:\\-]?\\s*(?:de\\s+|no\\s+valor\\s+de\\s+)?r\\$\\s*[\\d.,]+\\s+(?:para|em)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "boleto pago",
            counterpartyGroup = 1,
            confidenceMilli = 920,
        ),
        BankPattern(
            bankId = "itau",
            regex = Regex("(?:estorno|devolucao)\\s+(?:recebid[ao]\\s+)?(?:de\\s+)?r\\$\\s*[\\d.,]+\\s+(?:em|de)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "estorno",
            counterpartyGroup = 1,
            confidenceMilli = 930,
        ),
        // Banco do Brasil
        BankPattern(
            bankId = "bb",
            regex = Regex("(?:compra\\s+(?:com\\s+cartao|aprovada)|bb\\s*[:]?\\s*compra)\\s+de\\s+r\\$\\s*[\\d.,]+\\s+(?:em|no|na)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "compra aprovada",
            counterpartyGroup = 1,
            confidenceMilli = 920,
        ),
        BankPattern(
            bankId = "bb",
            regex = Regex("pix\\s+recebido\\s+de\\s+([^.,;\\n\\r]+?)\\s+no\\s+valor\\s+de\\s+r\\$\\s*[\\d.,]+", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "pix recebido",
            counterpartyGroup = 1,
            confidenceMilli = 930,
        ),
        // Bradesco / Bradesco Cartões / Prime / Next
        BankPattern(
            bankId = "bradesco",
            regex = Regex("compra\\s+(?:(?:no\\s+)?(?:cartao|credito|debito)\\s+)?(?:aprovada|realizada)(?:\\s+(?:no\\s+)?(?:cartao|credito|debito))?\\s*[:\\-]?\\s*(?:de\\s+|no\\s+valor\\s+de\\s+)?r\\$\\s*[\\d.,]+\\s+(?:em|no|na)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "compra aprovada",
            counterpartyGroup = 1,
            confidenceMilli = 930,
        ),
        BankPattern(
            bankId = "bradesco",
            regex = Regex("pix\\s+enviado\\s*[:\\-]?\\s*(?:de\\s+|no\\s+valor\\s+de\\s+)?r\\$\\s*[\\d.,]+\\s+para\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "pix enviado",
            counterpartyGroup = 1,
            confidenceMilli = 930,
        ),
        BankPattern(
            bankId = "bradesco",
            regex = Regex("pix\\s+recebido\\s*[:\\-]?\\s*(?:de\\s+|no\\s+valor\\s+de\\s+)?r\\$\\s*[\\d.,]+\\s+de\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "pix recebido",
            counterpartyGroup = 1,
            confidenceMilli = 930,
        ),
        BankPattern(
            bankId = "bradesco",
            regex = Regex("transferencia\\s+enviada\\s*[:\\-]?\\s*(?:de\\s+|no\\s+valor\\s+de\\s+)?r\\$\\s*[\\d.,]+\\s+para\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "transferencia enviada",
            counterpartyGroup = 1,
            confidenceMilli = 910,
        ),
        BankPattern(
            bankId = "bradesco",
            regex = Regex("transferencia\\s+recebida\\s*[:\\-]?\\s*(?:de\\s+|no\\s+valor\\s+de\\s+)?r\\$\\s*[\\d.,]+\\s+de\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "transferencia recebida",
            counterpartyGroup = 1,
            confidenceMilli = 910,
        ),
        BankPattern(
            bankId = "bradesco",
            regex = Regex("boleto\\s+pago\\s*[:\\-]?\\s*(?:de\\s+)?r\\$\\s*[\\d.,]+\\s+(?:para|em)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "boleto pago",
            counterpartyGroup = 1,
            confidenceMilli = 910,
        ),
        BankPattern(
            bankId = "bradesco",
            regex = Regex("(?:estorno|devolucao)\\s+(?:recebid[ao]\\s+)?(?:de\\s+)?r\\$\\s*[\\d.,]+\\s+(?:de|em)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "estorno",
            counterpartyGroup = 1,
            confidenceMilli = 920,
        ),
        // Santander
        BankPattern(
            bankId = "santander",
            regex = Regex("compra\\s+aprovada\\s+no\\s+(?:cartao|debito|credito)[^\\n\\r]*?r\\$\\s*[\\d.,]+\\s+(?:em|no|na)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "compra aprovada",
            counterpartyGroup = 1,
            confidenceMilli = 920,
        ),
        // Caixa / Caixa Tem
        BankPattern(
            bankId = "caixa",
            regex = Regex("(?:debito\\s+realizado|compra\\s+aprovada|pix\\s+enviado)\\s+(?:de\\s+)?r\\$\\s*[\\d.,]+\\s+(?:em|para|no|na)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "debito realizado",
            counterpartyGroup = 1,
            confidenceMilli = 910,
        ),
        // C6 Bank
        BankPattern(
            bankId = "c6",
            regex = Regex("compra\\s+aprovada\\s+no\\s+(?:credito|debito)\\s+r\\$\\s*[\\d.,]+\\s+(?:em|no|na)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "compra aprovada",
            counterpartyGroup = 1,
            confidenceMilli = 930,
        ),
        // Mercado Pago
        BankPattern(
            bankId = "mercadopago",
            regex = Regex("(?:voce\\s+pagou|pagamento\\s+aprovado|compra\\s+aprovada)\\s*(?:no\\s+(?:cartao|credito|debito)\\s+)?[:\\-]?\\s*(?:de\\s+)?r\\$\\s*[\\d.,]+\\s+(?:para|em|no|na)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "pagamento aprovado",
            counterpartyGroup = 1,
            confidenceMilli = 930,
        ),
        BankPattern(
            bankId = "mercadopago",
            regex = Regex("(?:pix\\s+enviado|transferencia\\s+enviada)\\s*[:\\-]?\\s*(?:de\\s+|no\\s+valor\\s+de\\s+)?r\\$\\s*[\\d.,]+\\s+para\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "pix enviado",
            counterpartyGroup = 1,
            confidenceMilli = 930,
        ),
        BankPattern(
            bankId = "mercadopago",
            regex = Regex("(?:pix\\s+recebido|transferencia\\s+recebida)\\s*[:\\-]?\\s*(?:de\\s+|no\\s+valor\\s+de\\s+)?r\\$\\s*[\\d.,]+\\s+de\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "pix recebido",
            counterpartyGroup = 1,
            confidenceMilli = 930,
        ),
        BankPattern(
            bankId = "mercadopago",
            regex = Regex("(?:voce\\s+recebeu|dinheiro\\s+recebido)\\s*[:\\-]?\\s*(?:de\\s+)?r\\$\\s*[\\d.,]+\\s+de\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "recebido",
            counterpartyGroup = 1,
            confidenceMilli = 930,
        ),
        BankPattern(
            bankId = "mercadopago",
            regex = Regex("(?:estorno|devolucao|reembolso)\\s+(?:recebid[ao]\\s+)?(?:de\\s+)?r\\$\\s*[\\d.,]+\\s+(?:de|em)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "reembolso",
            counterpartyGroup = 1,
            confidenceMilli = 920,
        ),
        // PicPay
        BankPattern(
            bankId = "picpay",
            regex = Regex("(?:voce\\s+pagou|pix\\s+enviado\\s+de)\\s+r\\$\\s*[\\d.,]+\\s+(?:para|em)\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.EXPENSE,
            keyword = "pix enviado",
            counterpartyGroup = 1,
            confidenceMilli = 920,
        ),
        BankPattern(
            bankId = "picpay",
            regex = Regex("(?:voce\\s+recebeu|pix\\s+recebido\\s+de)\\s+r\\$\\s*[\\d.,]+\\s+de\\s+([^.,;\\n\\r]+)", RegexOption.IGNORE_CASE),
            direction = TransactionDirection.INCOME,
            keyword = "pix recebido",
            counterpartyGroup = 1,
            confidenceMilli = 920,
        ),
    )

    private val TRAILING_NOISE_REGEX = Regex(
        "\\s+(?:no\\s+cartao|com\\s+cartao|cartao\\s+final|final\\s+\\d+|pelo\\s+app|em\\s+\\d{2}/\\d{2}|as\\s+\\d{2}:\\d{2}|dia\\s+\\d{2}/\\d{2}|para\\s+\\d+x).*$",
        RegexOption.IGNORE_CASE,
    )

    fun isMarketingOrNonTransactional(title: String?, text: String?, bigText: String? = null): Boolean {
        val combined = joinContent(title, text, bigText)
        if (combined.isBlank()) return true
        val normalized = PtBrNormalizer.stripAccents(combined).lowercase()
        val hasExplicitTx = EXPLICIT_TX_OVERRIDE_TERMS.any { normalized.contains(it) }
        if (hasExplicitTx) return false
        return NON_TRANSACTIONAL_TERMS.any { normalized.contains(it) }
    }

    fun diagnose(
        packageName: String?,
        title: String?,
        text: String?,
        bigText: String? = null,
    ): NotificationRouteDiagnosis {
        val combined = joinContent(title, text, bigText)
        if (combined.isBlank()) {
            return NotificationRouteDiagnosis.Rejected(NotificationRejectionReason.EMPTY)
        }

        // Filter out marketing, OTP, cashback, and invoice-closing alerts before parsing.
        if (isMarketingOrNonTransactional(title, text, bigText)) {
            return NotificationRouteDiagnosis.Rejected(NotificationRejectionReason.MARKETING_OR_NON_TX)
        }

        val extractedPayment = NotificationPaymentExtractor.extract(title = title, text = text, bigText = bigText)
        val bank = BrazilianBankCatalog.findByPackage(packageName)
        if (bank != null) {
            parseForBank(bank, combined)?.let {
                return NotificationRouteDiagnosis.Accepted(
                    it.copy(
                        paymentModality = extractedPayment.modality,
                        cardLastFour = extractedPayment.lastFour,
                        bankId = bank.id,
                    ),
                )
            }
        }

        val fallback = GenericNotificationParser.parse(title = title, text = text, bigText = bigText)
            ?: return NotificationRouteDiagnosis.Rejected(NotificationRejectionReason.NO_AMOUNT_OR_PATTERN)
        val enriched = if (bank != null && fallback.counterpartyNorm.isNotBlank()) {
            fallback.copy(
                confidenceMilli = maxOf(fallback.confidenceMilli, 850),
                status = TransactionStatus.CONFIRMED,
                matchedKeywords = (fallback.matchedKeywords + "bank:${bank.id}").distinct(),
                paymentModality = extractedPayment.modality,
                cardLastFour = extractedPayment.lastFour,
                bankId = bank.id,
            )
        } else {
            fallback.copy(
                paymentModality = extractedPayment.modality,
                cardLastFour = extractedPayment.lastFour,
                bankId = bank?.id,
            )
        }
        return NotificationRouteDiagnosis.Accepted(enriched)
    }

    fun parse(
        packageName: String?,
        title: String?,
        text: String?,
        bigText: String? = null,
    ): ParsedNotificationResult? = when (val diagnosis = diagnose(packageName, title, text, bigText)) {
        is NotificationRouteDiagnosis.Accepted -> diagnosis.result
        is NotificationRouteDiagnosis.Rejected -> null
    }

    private fun parseForBank(bank: BrazilianBankDescriptor, combined: String): ParsedNotificationResult? {
        val moneyMatch = MONEY_REGEX.find(combined) ?: return null
        val amountCents = PtBrNormalizer.parsePositiveMoneyCents(moneyMatch.groupValues[1]) ?: return null
        val normalized = PtBrNormalizer.stripAccents(combined).lowercase()

        for (pattern in BANK_PATTERNS) {
            if (pattern.bankId != bank.id) continue
            val match = pattern.regex.find(normalized) ?: continue
            val rawCounterparty = pattern.counterpartyGroup?.let { groupIndex ->
                cleanCounterparty(match.groupValues.getOrNull(groupIndex).orEmpty())
            }.orEmpty()
            val normCounterparty = PtBrNormalizer.normalizeCounterparty(rawCounterparty)
            val confidence = if (normCounterparty.length >= 2) pattern.confidenceMilli else (pattern.confidenceMilli - 150)
            val clamped = confidence.coerceIn(0, 1_000)

            return ParsedNotificationResult(
                amountCents = amountCents,
                direction = pattern.direction,
                counterpartyRaw = rawCounterparty,
                counterpartyNorm = normCounterparty,
                confidenceMilli = clamped,
                status = if (clamped >= GenericNotificationParser.AUTO_CONFIRM_THRESHOLD_MILLI) {
                    TransactionStatus.CONFIRMED
                } else {
                    TransactionStatus.PENDING_REVIEW
                },
                matchedKeywords = listOf(pattern.keyword, "bank:${bank.id}"),
            )
        }
        return null
    }

    private fun cleanCounterparty(value: String): String {
        val trimmed = value.trim().trimEnd('.', ',', ';', ':')
        val noise = TRAILING_NOISE_REGEX.find(trimmed)
        val withoutNoise = if (noise != null) trimmed.substring(0, noise.range.first).trim() else trimmed
        return withoutNoise.trimEnd('-', ':').trim()
    }

    private fun joinContent(title: String?, text: String?, bigText: String?): String =
        listOfNotNull(bigText, text, title)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
}
