package br.com.jotta.core.domain.account

import br.com.jotta.core.domain.model.AccountType
import br.com.jotta.core.domain.normalize.PtBrNormalizer

enum class PaymentModality(val label: String) {
    CREDIT("Crédito"),
    DEBIT("Débito"),
    ACCOUNT("Conta"),
    UNKNOWN("Desconhecida"),
}

data class AccountLinkProfile(
    val id: String,
    val name: String,
    val accountType: AccountType,
    val bankId: String? = null,
    val bankCode: String? = null,
    val externalAccountRef: String? = null,
    val lastFour: String? = null,
    val parentAccountId: String? = null,
    val isArchived: Boolean = false,
)

sealed interface AccountMatchResult {
    data class Matched(
        val accountId: String,
        val reason: String,
    ) : AccountMatchResult

    data class Ambiguous(
        val candidateIds: List<String>,
        val reason: String,
    ) : AccountMatchResult

    data class Unmatched(
        val reason: String,
    ) : AccountMatchResult
}

data class ExtractedNotificationPayment(
    val modality: PaymentModality,
    val lastFour: String?,
)

/**
 * Masks and sanitizes account/card identifiers so full card numbers or CVVs are never stored
 * or displayed.
 */
object AccountIdentifierMasker {
    private val NON_DIGIT_REGEX = Regex("\\D")
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]")

    /**
     * Accepts strictly 4 digits (e.g. `1234`). Full card numbers, partial values, or blank
     * strings return `null`.
     */
    fun sanitizeLastFour(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        val digits = trimmed.replace(NON_DIGIT_REGEX, "")
        return if (digits.length == 4) digits else null
    }

    /**
     * Normalizes a bank code by trimming and dropping leading zeros (`"0341"` -> `"341"`).
     */
    fun normalizeBankCode(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val digits = raw.replace(NON_DIGIT_REGEX, "")
        if (digits.isEmpty()) return null
        return digits.trimStart('0').ifEmpty { "0" }
    }

    /**
     * Normalizes an external account reference (e.g. OFX `ACCTID`) for deterministic matching.
     */
    fun normalizeExternalRef(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().lowercase().replace(NON_ALNUM_REGEX, "")
        return cleaned.ifEmpty { null }
    }

    fun maskLastFour(lastFour: String?): String? {
        val clean = sanitizeLastFour(lastFour) ?: return null
        return "•••• $clean"
    }

    fun maskExternalRef(raw: String?): String? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (clean.length <= 4) {
            "••••"
        } else {
            "••••${clean.takeLast(4)}"
        }
    }
}

object NotificationPaymentExtractor {
    private val CREDIT_REGEX = Regex("\\b(?:credito|credit|cartao\\s+de\\s+credito)\\b", RegexOption.IGNORE_CASE)
    private val DEBIT_REGEX = Regex("\\b(?:debito|debit|cartao\\s+de\\s+debito)\\b", RegexOption.IGNORE_CASE)
    private val ACCOUNT_REGEX = Regex("\\b(?:pix|transferencia|ted|doc|boleto|conta\\s+corrente|saque|deposito)\\b", RegexOption.IGNORE_CASE)
    private val LAST_FOUR_PATTERNS = listOf(
        Regex("\\bfinal\\s*[:\\-]?\\s*(\\d{4})\\b", RegexOption.IGNORE_CASE),
        Regex("\\btermina(?:do)?\\s+em\\s+(\\d{4})\\b", RegexOption.IGNORE_CASE),
        Regex("(?:\\*{2,4}|x{2,4})\\s*(\\d{4})\\b", RegexOption.IGNORE_CASE),
    )

    fun extract(title: String?, text: String?, bigText: String? = null): ExtractedNotificationPayment {
        val combined = listOfNotNull(bigText, text, title)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        if (combined.isBlank()) {
            return ExtractedNotificationPayment(PaymentModality.UNKNOWN, null)
        }
        val normalized = PtBrNormalizer.stripAccents(combined).lowercase()
        val hasCredit = CREDIT_REGEX.containsMatchIn(normalized)
        val hasDebit = DEBIT_REGEX.containsMatchIn(normalized)
        val hasAccount = ACCOUNT_REGEX.containsMatchIn(normalized)

        val modality = when {
            hasCredit && !hasDebit -> PaymentModality.CREDIT
            hasDebit && !hasCredit -> PaymentModality.DEBIT
            hasAccount && !hasCredit && !hasDebit -> PaymentModality.ACCOUNT
            else -> PaymentModality.UNKNOWN
        }

        val lastFour = LAST_FOUR_PATTERNS.firstNotNullOfOrNull { regex ->
            regex.find(normalized)?.groupValues?.getOrNull(1)
        }
        return ExtractedNotificationPayment(modality = modality, lastFour = lastFour)
    }
}

/**
 * Deterministic, unambiguous matcher for accounts and cards. Never assigns automatically when
 * more than one active account matches, and never matches archived accounts.
 */
object AccountMatcher {
    fun matchFromNotification(
        accounts: List<AccountLinkProfile>,
        bankId: String?,
        modality: PaymentModality,
        lastFour: String?,
    ): AccountMatchResult {
        val active = accounts.filterNot { it.isArchived }
        if (active.isEmpty()) {
            return AccountMatchResult.Unmatched("Nenhuma conta ativa cadastrada.")
        }

        val cleanBank = bankId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val cleanLastFour = AccountIdentifierMasker.sanitizeLastFour(lastFour)

        val scopedByBank = if (cleanBank != null) {
            active.filter { it.bankId?.trim()?.lowercase() == cleanBank }
        } else {
            active
        }

        if (cleanBank != null && scopedByBank.isEmpty()) {
            return AccountMatchResult.Unmatched("Nenhuma conta ativa vinculada a este banco.")
        }

        if (cleanLastFour != null) {
            val byLastFour = scopedByBank.filter {
                AccountIdentifierMasker.sanitizeLastFour(it.lastFour) == cleanLastFour
            }
            val compatible = when (modality) {
                PaymentModality.CREDIT -> byLastFour.filter { it.accountType == AccountType.CREDIT }
                    .ifEmpty { byLastFour }
                PaymentModality.DEBIT -> byLastFour.filter { it.accountType != AccountType.CREDIT }
                    .ifEmpty { byLastFour }
                else -> byLastFour
            }
            return when (compatible.size) {
                1 -> AccountMatchResult.Matched(
                    accountId = compatible.first().id,
                    reason = "Vinculado por banco e final •••• $cleanLastFour.",
                )
                0 -> AccountMatchResult.Unmatched("Cartão final •••• $cleanLastFour não vinculado.")
                else -> AccountMatchResult.Ambiguous(
                    candidateIds = compatible.map { it.id },
                    reason = "Mais de uma conta/cartão com final •••• $cleanLastFour.",
                )
            }
        }

        val byModality = when (modality) {
            PaymentModality.CREDIT -> scopedByBank.filter { it.accountType == AccountType.CREDIT }
            PaymentModality.DEBIT, PaymentModality.ACCOUNT -> scopedByBank.filter {
                it.accountType == AccountType.CHECKING || it.accountType == AccountType.WALLET
            }
            PaymentModality.UNKNOWN -> scopedByBank
        }

        return when (byModality.size) {
            1 -> AccountMatchResult.Matched(
                accountId = byModality.first().id,
                reason = "Vinculado por banco e modalidade (${modality.label}).",
            )
            0 -> AccountMatchResult.Unmatched("Nenhuma conta compatível com a modalidade ${modality.label}.")
            else -> AccountMatchResult.Ambiguous(
                candidateIds = byModality.map { it.id },
                reason = "Mais de uma conta/cartão possível para esta notificação.",
            )
        }
    }

    fun matchFromOfx(
        accounts: List<AccountLinkProfile>,
        bankCode: String?,
        accountRef: String?,
    ): AccountMatchResult {
        val active = accounts.filterNot { it.isArchived }
        if (active.isEmpty()) {
            return AccountMatchResult.Unmatched("Nenhuma conta ativa cadastrada.")
        }
        val normBank = AccountIdentifierMasker.normalizeBankCode(bankCode)
        val normRef = AccountIdentifierMasker.normalizeExternalRef(accountRef)
        if (normRef == null) {
            return AccountMatchResult.Unmatched("Arquivo OFX sem identificador de conta (ACCTID).")
        }

        val exactPair = if (normBank != null) {
            active.filter { acc ->
                AccountIdentifierMasker.normalizeBankCode(acc.bankCode) == normBank &&
                    AccountIdentifierMasker.normalizeExternalRef(acc.externalAccountRef) == normRef
            }
        } else {
            emptyList()
        }
        if (exactPair.size == 1) {
            return AccountMatchResult.Matched(
                accountId = exactPair.first().id,
                reason = "Vinculado por banco e conta OFX.",
            )
        }
        if (exactPair.size > 1) {
            return AccountMatchResult.Ambiguous(
                candidateIds = exactPair.map { it.id },
                reason = "Mais de uma conta possui o mesmo banco e identificador OFX.",
            )
        }

        val byRefOnly = active.filter { acc ->
            AccountIdentifierMasker.normalizeExternalRef(acc.externalAccountRef) == normRef &&
                (normBank == null || AccountIdentifierMasker.normalizeBankCode(acc.bankCode) == null)
        }
        return when (byRefOnly.size) {
            1 -> AccountMatchResult.Matched(
                accountId = byRefOnly.first().id,
                reason = "Vinculado pelo identificador OFX.",
            )
            0 -> AccountMatchResult.Unmatched("Nenhuma conta ativa corresponde ao ACCTID do OFX.")
            else -> AccountMatchResult.Ambiguous(
                candidateIds = byRefOnly.map { it.id },
                reason = "Mais de uma conta corresponde ao identificador OFX.",
            )
        }
    }

    fun matchFromCsvIdentifier(
        accounts: List<AccountLinkProfile>,
        identifier: String?,
    ): AccountMatchResult {
        val active = accounts.filterNot { it.isArchived }
        val clean = identifier?.trim()?.takeIf { it.isNotEmpty() }
            ?: return AccountMatchResult.Unmatched("Linha CSV sem identificação de conta.")
        val normText = PtBrNormalizer.stripAccents(clean).lowercase()
        val normRef = AccountIdentifierMasker.normalizeExternalRef(clean)
        val lastFour = AccountIdentifierMasker.sanitizeLastFour(clean)

        val candidates = active.filter { acc ->
            val nameNorm = PtBrNormalizer.stripAccents(acc.name).lowercase().trim()
            val accRef = AccountIdentifierMasker.normalizeExternalRef(acc.externalAccountRef)
            val accLastFour = AccountIdentifierMasker.sanitizeLastFour(acc.lastFour)
            nameNorm == normText ||
                (normRef != null && accRef != null && accRef == normRef) ||
                (lastFour != null && accLastFour != null && accLastFour == lastFour)
        }
        return when (candidates.size) {
            1 -> AccountMatchResult.Matched(
                accountId = candidates.first().id,
                reason = "Vinculado pela coluna de identificação do CSV.",
            )
            0 -> AccountMatchResult.Unmatched("Nenhuma conta ativa corresponde a \"$clean\".")
            else -> AccountMatchResult.Ambiguous(
                candidateIds = candidates.map { it.id },
                reason = "Mais de uma conta corresponde ao identificador do CSV.",
            )
        }
    }
}
