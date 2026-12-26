package br.com.cido.core.domain.tax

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

data class DeductibleExpenseRecord(
    val transactionId: String,
    val occurredAtEpochMs: Long,
    val amountCents: Long,
    val kind: TaxDeductibleKind,
    val counterpartyRaw: String,
    val providerTaxId: String? = null,
    val beneficiaryName: String? = null,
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
