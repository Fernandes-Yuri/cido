package br.com.cido.core.domain.tax

import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.normalize.PtBrNormalizer

enum class TaxDeductibleKind(val labelPtBr: String) {
    HEALTH("Saúde"),
    EDUCATION("Educação formal"),
    PGBL("PGBL (previdência)"),
    ALIMONY_JUDICIAL("Pensão judicial"),
    ;

    companion object {
        fun fromStored(raw: String?): TaxDeductibleKind? =
            raw?.let { name -> entries.firstOrNull { it.name == name } }
    }
}

enum class IncomeTaxabilityKind(val labelPtBr: String) {
    POTENTIALLY_TAXABLE_ANNUAL("Potencialmente tributável no ajuste anual"),
    NON_TAXABLE_OR_EXCLUSIVE("Isento, reembolso ou tributação exclusiva"),
}

/**
 * Single eligibility rule preventing non-expense or non-confirmed records (including legacy
 * inconsistent rows restored from older backups) from entering IRPF calculations or dossiers.
 */
object TaxDeductibleEligibility {
    fun isEligible(
        direction: TransactionDirection,
        status: TransactionStatus,
        rawKind: String?,
    ): Boolean =
        direction == TransactionDirection.EXPENSE &&
            status == TransactionStatus.CONFIRMED &&
            TaxDeductibleKind.fromStored(rawKind) != null

    fun isEligibleRaw(
        directionRaw: String,
        statusRaw: String,
        rawKind: String?,
    ): Boolean =
        directionRaw == TransactionDirection.EXPENSE.name &&
            statusRaw == TransactionStatus.CONFIRMED.name &&
            TaxDeductibleKind.fromStored(rawKind) != null
}

/**
 * Advisory classifier separating entries typically subject to annual IRPF adjustment from
 * likely exempt, reimbursed, or exclusively taxed entries (e.g., investments, refunds, gifts).
 */
object IncomeTaxabilityClassifier {
    private val NON_TAXABLE_CATEGORY_IDS = setOf(
        DefaultPfCategories.RENDA_RENDIMENTOS.id,
        DefaultPfCategories.RENDA_REEMBOLSO.id,
        DefaultPfCategories.RENDA_PRESENTE.id,
        DefaultPfCategories.RENDA_VENDA.id,
    )
    private val NON_TAXABLE_TERMS = listOf(
        "reembolso", "estorno", "cashback", "dividendo", "jcp", "rendimento",
        "resgate", "poupanca", "cdb", "lci", "lca", "tesouro", "presente",
        "doacao", "heranca", "fgts", "seguro", "indenizacao",
    )

    fun classify(
        categoryId: String,
        subcategoryId: String?,
        counterpartyRaw: String,
        notes: String? = null,
    ): IncomeTaxabilityKind {
        if (categoryId in NON_TAXABLE_CATEGORY_IDS || subcategoryId in NON_TAXABLE_CATEGORY_IDS) {
            return IncomeTaxabilityKind.NON_TAXABLE_OR_EXCLUSIVE
        }
        val text = PtBrNormalizer.stripAccents(listOfNotNull(counterpartyRaw, notes).joinToString(" ")).lowercase()
        if (NON_TAXABLE_TERMS.any { text.contains(it) }) {
            return IncomeTaxabilityKind.NON_TAXABLE_OR_EXCLUSIVE
        }
        return IncomeTaxabilityKind.POTENTIALLY_TAXABLE_ANNUAL
    }
}

data class DeductibleExpenseRecord(
    val transactionId: String,
    val occurredAtEpochMs: Long,
    val amountCents: Long,
    val kind: TaxDeductibleKind,
    val counterpartyRaw: String,
    val providerTaxId: String? = null,
    val beneficiaryName: String? = null,
    val direction: TransactionDirection = TransactionDirection.EXPENSE,
    val status: TransactionStatus = TransactionStatus.CONFIRMED,
) {
    val isMissingProviderTaxId: Boolean
        get() = BrazilianTaxIdValidator.sanitizeIfValid(providerTaxId) == null

    val normalizedBeneficiary: String
        get() = beneficiaryName?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_BENEFICIARY

    companion object {
        const val DEFAULT_BENEFICIARY = "Titular"
    }
}

data class TaxYearProfileInput(
    val taxYear: Int,
    val taxableIncomeCents: Long,
    val withheldTaxCents: Long = 0L,
    val dependentsCount: Int = 0,
    val inssOfficialContributionCents: Long = 0L,
)
