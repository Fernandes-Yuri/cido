package br.com.cido.core.domain.tax

import java.math.BigDecimal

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
 * Annual IRPF tax reduction rule introduced by Lei nº 15.270/2025 (Art. 11-A da Lei nº 9.250/1995),
 * effective from calendar year 2026 (exercise 2027).
 *
 * Applies over gross taxable income subject to annual adjustment (`rendimentos tributáveis`),
 * never over the post-deduction taxable base (`base de cálculo`).
 */
data class IrpfAnnualReductionRule(
    val exemptUpToGrossCents: Long = 6_000_000L,
    val maxExemptionReductionCents: Long = 269_415L,
    val phaseOutUpToGrossCents: Long = 8_820_000L,
    val linearInterceptCents: Long = 842_973L,
    val linearFactor: BigDecimal = BigDecimal("0.095575"),
    val legalReferencePtBr: String = "Lei nº 15.270/2025 (art. 11-A da Lei nº 9.250/1995)",
)

/**
 * Versioned annual Brazilian IRPF PF parameters.
 * All monetary amounts are in BRL cents (`Long`), rates in basis points (`Long`),
 * and linear reduction factors in exact [BigDecimal].
 *
 * Distinguishes [calendarYear] (ano-calendário) from [exerciseYear] (exercício = ano-calendário + 1).
 */
data class IrpfTaxTable(
    val taxYear: Int,
    val exerciseYear: Int = taxYear + 1,
    val vigenciaLabelPtBr: String,
    val simplifiedDiscountBps: Long,
    val simplifiedDiscountCapCents: Long,
    val dependentDeductionCents: Long,
    val educationCapPerBeneficiaryCents: Long,
    val pgblGrossIncomeCapBps: Long,
    val brackets: List<IrpfAnnualBracket>,
    val annualReduction: IrpfAnnualReductionRule? = null,
) {
    val calendarYear: Int get() = taxYear

    companion object {
        val SUPPORTED_YEARS: List<Int> = listOf(2024, 2025, 2026)

        // Ano-calendário 2024 / Exercício 2025 (Lei nº 14.848/2024)
        private val BRACKETS_2024 = listOf(
            IrpfAnnualBracket(upToCents = 2_696_320L, rateBps = 0L, deductionCents = 0L),
            IrpfAnnualBracket(upToCents = 3_391_980L, rateBps = 750L, deductionCents = 202_224L),
            IrpfAnnualBracket(upToCents = 4_501_260L, rateBps = 1_500L, deductionCents = 456_623L),
            IrpfAnnualBracket(upToCents = 5_597_616L, rateBps = 2_250L, deductionCents = 794_217L),
            IrpfAnnualBracket(upToCents = null, rateBps = 2_750L, deductionCents = 1_074_098L),
        )

        // Ano-calendário 2025 / Exercício 2026 (Lei nº 15.191/2025 e Art. 10, IX da Lei nº 9.250/1995)
        private val BRACKETS_2025 = listOf(
            IrpfAnnualBracket(upToCents = 2_846_720L, rateBps = 0L, deductionCents = 0L),
            IrpfAnnualBracket(upToCents = 3_391_980L, rateBps = 750L, deductionCents = 213_504L),
            IrpfAnnualBracket(upToCents = 4_501_260L, rateBps = 1_500L, deductionCents = 467_903L),
            IrpfAnnualBracket(upToCents = 5_597_616L, rateBps = 2_250L, deductionCents = 805_497L),
            IrpfAnnualBracket(upToCents = null, rateBps = 2_750L, deductionCents = 1_085_378L),
        )

        // Ano-calendário 2026 / Exercício 2027 (Leis nº 15.191/2025 e nº 15.270/2025;
        // Art. 10, X e Art. 11-A da Lei nº 9.250/1995)
        private val BRACKETS_2026 = listOf(
            IrpfAnnualBracket(upToCents = 2_914_560L, rateBps = 0L, deductionCents = 0L),
            IrpfAnnualBracket(upToCents = 3_391_980L, rateBps = 750L, deductionCents = 218_592L),
            IrpfAnnualBracket(upToCents = 4_501_260L, rateBps = 1_500L, deductionCents = 472_991L),
            IrpfAnnualBracket(upToCents = 5_597_616L, rateBps = 2_250L, deductionCents = 810_585L),
            IrpfAnnualBracket(upToCents = null, rateBps = 2_750L, deductionCents = 1_090_466L),
        )

        val TABLE_2024 = IrpfTaxTable(
            taxYear = 2024,
            exerciseYear = 2025,
            vigenciaLabelPtBr = "Ano-calendário 2024 · Exercício 2025 (Lei nº 14.848/2024)",
            simplifiedDiscountBps = 2_000L,
            simplifiedDiscountCapCents = 1_675_434L,
            dependentDeductionCents = 227_508L,
            educationCapPerBeneficiaryCents = 356_150L,
            pgblGrossIncomeCapBps = 1_200L,
            brackets = BRACKETS_2024,
            annualReduction = null,
        )

        val TABLE_2025 = IrpfTaxTable(
            taxYear = 2025,
            exerciseYear = 2026,
            vigenciaLabelPtBr = "Ano-calendário 2025 · Exercício 2026 (Lei nº 15.191/2025)",
            simplifiedDiscountBps = 2_000L,
            simplifiedDiscountCapCents = 1_675_434L,
            dependentDeductionCents = 227_508L,
            educationCapPerBeneficiaryCents = 356_150L,
            pgblGrossIncomeCapBps = 1_200L,
            brackets = BRACKETS_2025,
            annualReduction = null,
        )

        val TABLE_2026 = IrpfTaxTable(
            taxYear = 2026,
            exerciseYear = 2027,
            vigenciaLabelPtBr = "Ano-calendário 2026 · Exercício 2027 (Leis nº 15.191/2025 e nº 15.270/2025)",
            simplifiedDiscountBps = 2_000L,
            simplifiedDiscountCapCents = 1_764_000L,
            dependentDeductionCents = 227_508L,
            educationCapPerBeneficiaryCents = 356_150L,
            pgblGrossIncomeCapBps = 1_200L,
            brackets = BRACKETS_2026,
            annualReduction = IrpfAnnualReductionRule(),
        )

        fun forYearOrNull(taxYear: Int): IrpfTaxTable? = when (taxYear) {
            2024 -> TABLE_2024
            2025 -> TABLE_2025
            2026 -> TABLE_2026
            else -> null
        }

        fun forYear(taxYear: Int): IrpfTaxTable =
            forYearOrNull(taxYear)
                ?: throw IllegalArgumentException(
                    "Ano-calendário $taxYear não suportado pelo simulador IRPF. Anos disponíveis: ${SUPPORTED_YEARS.joinToString(", ")}.",
                )
    }
}
