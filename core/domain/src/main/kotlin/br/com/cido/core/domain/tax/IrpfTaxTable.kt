package br.com.cido.core.domain.tax

/**
 * Progressive annual IRPF tax bracket represented strictly in integer cents (`Long`) and
 * basis points (`Long`, where `2_750L = 27,50%`).
 */
data class IrpfAnnualBracket(
    val upToCents: Long?,
    val rateBps: Long,
    val deductionCents: Long,
)

/**
 * Versioned annual Brazilian IRPF PF parameters.
 * All monetary amounts are in BRL cents (`Long`) and rates in basis points (`Long`).
 */
data class IrpfTaxTable(
    val taxYear: Int,
    val vigenciaLabelPtBr: String,
    val simplifiedDiscountBps: Long,
    val simplifiedDiscountCapCents: Long,
    val dependentDeductionCents: Long,
    val educationCapPerBeneficiaryCents: Long,
    val pgblGrossIncomeCapBps: Long,
    val brackets: List<IrpfAnnualBracket>,
) {
    companion object {
        // Annualized values aligned with Lei 14.848/2024 (applied to IRPF 2024/2025 base years)
        // and used as documented baseline for 2026 estimation until official annual consolidation.
        private val BRACKETS_2024 = listOf(
            IrpfAnnualBracket(upToCents = 2_696_320L, rateBps = 0L, deductionCents = 0L),
            IrpfAnnualBracket(upToCents = 3_391_980L, rateBps = 750L, deductionCents = 202_224L),
            IrpfAnnualBracket(upToCents = 4_501_260L, rateBps = 1_500L, deductionCents = 456_623L),
            IrpfAnnualBracket(upToCents = 5_597_616L, rateBps = 2_250L, deductionCents = 794_217L),
            IrpfAnnualBracket(upToCents = null, rateBps = 2_750L, deductionCents = 1_074_098L),
        )

        private val BRACKETS_2025_2026 = listOf(
            IrpfAnnualBracket(upToCents = 2_711_040L, rateBps = 0L, deductionCents = 0L),
            IrpfAnnualBracket(upToCents = 3_391_980L, rateBps = 750L, deductionCents = 203_328L),
            IrpfAnnualBracket(upToCents = 4_501_260L, rateBps = 1_500L, deductionCents = 457_727L),
            IrpfAnnualBracket(upToCents = 5_597_616L, rateBps = 2_250L, deductionCents = 795_321L),
            IrpfAnnualBracket(upToCents = null, rateBps = 2_750L, deductionCents = 1_075_202L),
        )

        val TABLE_2024 = IrpfTaxTable(
            taxYear = 2024,
            vigenciaLabelPtBr = "Base anual 2024 (referência Lei 14.848/2024)",
            simplifiedDiscountBps = 2_000L,
            simplifiedDiscountCapCents = 1_675_434L,
            dependentDeductionCents = 227_508L,
            educationCapPerBeneficiaryCents = 356_150L,
            pgblGrossIncomeCapBps = 1_200L,
            brackets = BRACKETS_2024,
        )

        val TABLE_2025 = IrpfTaxTable(
            taxYear = 2025,
            vigenciaLabelPtBr = "Base anual 2025 (referência Receita Federal)",
            simplifiedDiscountBps = 2_000L,
            simplifiedDiscountCapCents = 1_675_434L,
            dependentDeductionCents = 227_508L,
            educationCapPerBeneficiaryCents = 356_150L,
            pgblGrossIncomeCapBps = 1_200L,
            brackets = BRACKETS_2025_2026,
        )

        val TABLE_2026 = IrpfTaxTable(
            taxYear = 2026,
            vigenciaLabelPtBr = "Base anual 2026 (estimativa informativa sobre tabela vigente)",
            simplifiedDiscountBps = 2_000L,
            simplifiedDiscountCapCents = 1_675_434L,
            dependentDeductionCents = 227_508L,
            educationCapPerBeneficiaryCents = 356_150L,
            pgblGrossIncomeCapBps = 1_200L,
            brackets = BRACKETS_2025_2026,
        )

        fun forYear(taxYear: Int): IrpfTaxTable = when (taxYear) {
            2024 -> TABLE_2024
            2025 -> TABLE_2025
            2026 -> TABLE_2026
            else -> if (taxYear < 2024) {
                TABLE_2024.copy(
                    taxYear = taxYear,
                    vigenciaLabelPtBr = "Referência 2024 aplicada como estimativa para $taxYear",
                )
            } else {
                TABLE_2026.copy(
                    taxYear = taxYear,
                    vigenciaLabelPtBr = "Referência 2026 aplicada como estimativa para $taxYear",
                )
            }
        }
    }
}
