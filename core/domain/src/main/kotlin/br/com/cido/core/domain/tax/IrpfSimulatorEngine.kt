package br.com.cido.core.domain.tax

import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.normalize.PtBrNormalizer
import java.math.BigDecimal
import java.math.RoundingMode

enum class IrpfModel(val labelPtBr: String) {
    COMPLETE("Completa (deduções legais)"),
    SIMPLIFIED("Simplificada (desconto 20%)"),
}

data class IrpfModelResult(
    val model: IrpfModel,
    val totalDeductionCents: Long,
    val taxableBaseCents: Long,
    val taxDueCents: Long,
    val withheldTaxCents: Long,
    /** Positive = imposto a pagar; negative = imposto a restituir. */
    val taxBalanceCents: Long,
    val effectiveRateBps: Long,
    val progressiveTaxCents: Long = taxDueCents,
    val annualReductionCents: Long = 0L,
)

data class IrpfSimulationResult(
    val table: IrpfTaxTable,
    val grossIncomeCents: Long,
    val healthTotalCents: Long,
    val educationRawTotalCents: Long,
    val educationDeductibleCents: Long,
    val pgblRawTotalCents: Long,
    val pgblDeductibleCents: Long,
    val alimonyTotalCents: Long,
    val dependentsDeductionCents: Long,
    val inssDeductionCents: Long,
    val complete: IrpfModelResult,
    val simplified: IrpfModelResult,
    val recommendedModel: IrpfModel,
    val savingsCents: Long,
    val missingTaxIdCount: Int,
    val explanationsPtBr: List<String>,
)

/**
 * Deterministic Brazilian IRPF PF Level-2 simulator (Complete vs Simplified).
 * Strictly integer cents (`Long`), basis points (`10_000L = 100,00%`), and exact [BigDecimal]
 * for intermediate calculations. Never uses `Float` or `Double` for money.
 *
 * Informative estimation only — does not replace the official Receita Federal PGD / Meu IRPF.
 */
object IrpfSimulatorEngine {
    const val DISCLAIMER_PT_BR =
        "Estimativa informativa baseada nos dados registrados localmente. Não substitui o programa oficial da Receita Federal (PGD / Meu Imposto de Renda)."

    fun simulate(
        profile: TaxYearProfileInput,
        deductibles: List<DeductibleExpenseRecord>,
        table: IrpfTaxTable = IrpfTaxTable.forYear(profile.taxYear),
    ): IrpfSimulationResult {
        val gross = profile.taxableIncomeCents.coerceAtLeast(0L)
        val withheld = profile.withheldTaxCents.coerceAtLeast(0L)
        val dependents = profile.dependentsCount.coerceAtLeast(0)
        val inss = profile.inssOfficialContributionCents.coerceAtLeast(0L)

        // Defense in depth: only confirmed EXPENSE records may enter IRPF deductions.
        val eligibleDeductibles = deductibles.filter {
            it.direction == TransactionDirection.EXPENSE &&
                it.status == TransactionStatus.CONFIRMED &&
                it.amountCents > 0L
        }

        val healthTotal = eligibleDeductibles.filter { it.kind == TaxDeductibleKind.HEALTH }.sumOf { it.amountCents }
        val alimonyTotal = eligibleDeductibles.filter { it.kind == TaxDeductibleKind.ALIMONY_JUDICIAL }.sumOf { it.amountCents }

        val educationByBeneficiary = eligibleDeductibles
            .filter { it.kind == TaxDeductibleKind.EDUCATION }
            .groupBy { it.normalizedBeneficiary.lowercase() }
        val educationRawTotal = educationByBeneficiary.values.sumOf { rows -> rows.sumOf { it.amountCents } }
        val educationDeductible = educationByBeneficiary.values.sumOf { rows ->
            rows.sumOf { it.amountCents }.coerceAtMost(table.educationCapPerBeneficiaryCents)
        }

        val pgblRawTotal = eligibleDeductibles.filter { it.kind == TaxDeductibleKind.PGBL }.sumOf { it.amountCents }
        val pgblCap = applyBps(gross, table.pgblGrossIncomeCapBps)
        val pgblDeductible = pgblRawTotal.coerceAtMost(pgblCap)

        val dependentsDeduction = dependents.toLong() * table.dependentDeductionCents
        val completeDeductions = (
            healthTotal +
                educationDeductible +
                pgblDeductible +
                alimonyTotal +
                dependentsDeduction +
                inss
            ).coerceAtMost(gross)

        val completeBase = (gross - completeDeductions).coerceAtLeast(0L)
        val completeProgressiveTax = computeProgressiveTax(completeBase, table.brackets)
        val completeReduction = computeAnnualReduction(gross, completeProgressiveTax, table.annualReduction)
        val completeTaxDue = (completeProgressiveTax - completeReduction).coerceAtLeast(0L)
        val completeResult = IrpfModelResult(
            model = IrpfModel.COMPLETE,
            totalDeductionCents = completeDeductions,
            taxableBaseCents = completeBase,
            taxDueCents = completeTaxDue,
            withheldTaxCents = withheld,
            taxBalanceCents = completeTaxDue - withheld,
            effectiveRateBps = if (gross > 0L) percentBps(completeTaxDue, gross) else 0L,
            progressiveTaxCents = completeProgressiveTax,
            annualReductionCents = completeReduction,
        )

        val simplifiedRawDiscount = applyBps(gross, table.simplifiedDiscountBps)
        val simplifiedDiscount = simplifiedRawDiscount.coerceAtMost(table.simplifiedDiscountCapCents).coerceAtMost(gross)
        val simplifiedBase = (gross - simplifiedDiscount).coerceAtLeast(0L)
        val simplifiedProgressiveTax = computeProgressiveTax(simplifiedBase, table.brackets)
        val simplifiedReduction = computeAnnualReduction(gross, simplifiedProgressiveTax, table.annualReduction)
        val simplifiedTaxDue = (simplifiedProgressiveTax - simplifiedReduction).coerceAtLeast(0L)
        val simplifiedResult = IrpfModelResult(
            model = IrpfModel.SIMPLIFIED,
            totalDeductionCents = simplifiedDiscount,
            taxableBaseCents = simplifiedBase,
            taxDueCents = simplifiedTaxDue,
            withheldTaxCents = withheld,
            taxBalanceCents = simplifiedTaxDue - withheld,
            effectiveRateBps = if (gross > 0L) percentBps(simplifiedTaxDue, gross) else 0L,
            progressiveTaxCents = simplifiedProgressiveTax,
            annualReductionCents = simplifiedReduction,
        )

        val recommended = if (completeTaxDue < simplifiedTaxDue) IrpfModel.COMPLETE else IrpfModel.SIMPLIFIED
        val savings = kotlin.math.abs(simplifiedTaxDue - completeTaxDue)
        val missingTaxIdCount = eligibleDeductibles.count { it.isMissingProviderTaxId }

        val explanations = buildList {
            if (completeTaxDue < simplifiedTaxDue) {
                add(
                    "Deduções legais (${PtBrNormalizer.formatMoneyCents(completeDeductions)}) superam o desconto simplificado (${PtBrNormalizer.formatMoneyCents(simplifiedDiscount)}), gerando economia estimada de ${PtBrNormalizer.formatMoneyCents(savings)}.",
                )
            } else if (simplifiedTaxDue < completeTaxDue) {
                add(
                    "O desconto simplificado (${PtBrNormalizer.formatMoneyCents(simplifiedDiscount)}) é mais vantajoso que as deduções legais (${PtBrNormalizer.formatMoneyCents(completeDeductions)}), gerando economia estimada de ${PtBrNormalizer.formatMoneyCents(savings)}.",
                )
            } else {
                add("As duas modalidades resultam no mesmo imposto estimado com os dados informados.")
            }

            if (table.annualReduction != null && (completeReduction > 0L || simplifiedReduction > 0L)) {
                val appliedRef = maxOf(completeReduction, simplifiedReduction)
                add(
                    "Redução anual aplicada sobre rendimentos tributáveis brutos de ${PtBrNormalizer.formatMoneyCents(gross)} conforme ${table.annualReduction.legalReferencePtBr} (até ${PtBrNormalizer.formatMoneyCents(appliedRef)}).",
                )
            }
            if (educationRawTotal > educationDeductible) {
                add(
                    "Educação formal limitada ao teto de ${PtBrNormalizer.formatMoneyCents(table.educationCapPerBeneficiaryCents)} por beneficiário (aproveitado ${PtBrNormalizer.formatMoneyCents(educationDeductible)} de ${PtBrNormalizer.formatMoneyCents(educationRawTotal)}).",
                )
            }
            if (pgblRawTotal > pgblDeductible) {
                add(
                    "PGBL limitado a 12% da renda bruta tributável (${PtBrNormalizer.formatMoneyCents(pgblCap)}).",
                )
            }
            if (simplifiedRawDiscount > table.simplifiedDiscountCapCents) {
                add(
                    "Desconto simplificado limitado ao teto legal de ${PtBrNormalizer.formatMoneyCents(table.simplifiedDiscountCapCents)}.",
                )
            }
            if (missingTaxIdCount > 0) {
                add("$missingTaxIdCount despesa(s) dedutível(is) ainda estão sem CPF/CNPJ válido do prestador.")
            }
        }

        return IrpfSimulationResult(
            table = table,
            grossIncomeCents = gross,
            healthTotalCents = healthTotal,
            educationRawTotalCents = educationRawTotal,
            educationDeductibleCents = educationDeductible,
            pgblRawTotalCents = pgblRawTotal,
            pgblDeductibleCents = pgblDeductible,
            alimonyTotalCents = alimonyTotal,
            dependentsDeductionCents = dependentsDeduction,
            inssDeductionCents = inss,
            complete = completeResult,
            simplified = simplifiedResult,
            recommendedModel = recommended,
            savingsCents = savings,
            missingTaxIdCount = missingTaxIdCount,
            explanationsPtBr = explanations,
        )
    }

    internal fun computeProgressiveTax(baseCents: Long, brackets: List<IrpfAnnualBracket>): Long {
        if (baseCents <= 0L) return 0L
        val bracket = brackets.firstOrNull { b -> b.upToCents == null || baseCents <= b.upToCents }
            ?: brackets.last()
        val raw = applyBps(baseCents, bracket.rateBps) - bracket.deductionCents
        return raw.coerceAtLeast(0L)
    }

    internal fun computeAnnualReduction(
        grossTaxableIncomeCents: Long,
        progressiveTaxCents: Long,
        rule: IrpfAnnualReductionRule?,
    ): Long {
        if (rule == null || grossTaxableIncomeCents <= 0L || progressiveTaxCents <= 0L) return 0L
        return when {
            grossTaxableIncomeCents <= rule.exemptUpToGrossCents ->
                minOf(progressiveTaxCents, rule.maxExemptionReductionCents)
            grossTaxableIncomeCents <= rule.phaseOutUpToGrossCents -> {
                val raw = BigDecimal.valueOf(rule.linearInterceptCents)
                    .subtract(BigDecimal.valueOf(grossTaxableIncomeCents).multiply(rule.linearFactor))
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValueExact()
                    .coerceAtLeast(0L)
                minOf(progressiveTaxCents, raw)
            }
            else -> 0L
        }
    }

    internal fun applyBps(amountCents: Long, bps: Long): Long {
        if (amountCents <= 0L || bps <= 0L) return 0L
        return BigDecimal.valueOf(amountCents)
            .multiply(BigDecimal.valueOf(bps))
            .divide(BigDecimal.valueOf(10_000L), 0, RoundingMode.HALF_UP)
            .longValueExact()
    }

    internal fun percentBps(numerator: Long, denominator: Long): Long {
        if (denominator <= 0L) return 0L
        return BigDecimal.valueOf(numerator)
            .multiply(BigDecimal.valueOf(10_000L))
            .divide(BigDecimal.valueOf(denominator), 0, RoundingMode.HALF_UP)
            .longValueExact()
    }
}
