package br.com.cido.core.domain.tax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IrpfSimulatorEngineTest {
    @Test
    fun `recommends simplified when legal deductions are below 20 percent discount`() {
        val result = IrpfSimulatorEngine.simulate(
            profile = TaxYearProfileInput(
                taxYear = 2026,
                taxableIncomeCents = 10_000_000L, // R$ 100.000,00
                withheldTaxCents = 1_200_000L,
            ),
            deductibles = listOf(
                DeductibleExpenseRecord("1", 1L, 300_000L, TaxDeductibleKind.HEALTH, "Clinica A", "11222333000181"),
            ),
        )
        assertEquals(IrpfModel.SIMPLIFIED, result.recommendedModel)
        // 20% of R$ 100k = R$ 20k capped at R$ 16.754,34
        assertEquals(1_675_434L, result.simplified.totalDeductionCents)
        assertEquals(300_000L, result.complete.totalDeductionCents)
        assertTrue(result.savingsCents > 0L)
        assertEquals(0, result.missingTaxIdCount)
    }

    @Test
    fun `recommends complete when health, education per beneficiary, PGBL and dependents beat simplified`() {
        val result = IrpfSimulatorEngine.simulate(
            profile = TaxYearProfileInput(
                taxYear = 2026,
                taxableIncomeCents = 12_000_000L, // R$ 120.000,00
                withheldTaxCents = 1_500_000L,
                dependentsCount = 1,
                inssOfficialContributionCents = 500_000L,
            ),
            deductibles = listOf(
                // Health uncapped + missing CNPJ flagged
                DeductibleExpenseRecord("1", 1L, 800_000L, TaxDeductibleKind.HEALTH, "Dentista"),
                // Education capped per beneficiary: Titular R$ 5.000 -> R$ 3.561,50
                DeductibleExpenseRecord("2", 1L, 500_000L, TaxDeductibleKind.EDUCATION, "Faculdade", "11222333000181", "Titular"),
                // Dependent R$ 4.000 -> R$ 3.561,50
                DeductibleExpenseRecord("3", 1L, 400_000L, TaxDeductibleKind.EDUCATION, "Escola", "11222333000181", "Filho"),
                // PGBL capped at 12% of R$ 120k = R$ 14.400,00
                DeductibleExpenseRecord("4", 1L, 2_000_000L, TaxDeductibleKind.PGBL, "Previdencia", "11222333000181"),
            ),
        )
        assertEquals(IrpfModel.COMPLETE, result.recommendedModel)
        assertEquals(712_300L, result.educationDeductibleCents) // 2 * 356_150
        assertEquals(1_440_000L, result.pgblDeductibleCents) // 12% of 12_000_000
        assertEquals(227_508L, result.dependentsDeductionCents)
        assertEquals(1, result.missingTaxIdCount)
        assertTrue(result.explanationsPtBr.any { it.contains("Educação formal limitada") })
        assertTrue(result.explanationsPtBr.any { it.contains("PGBL limitado") })
    }

    @Test
    fun `exempt income pays zero tax in both models`() {
        val result = IrpfSimulatorEngine.simulate(
            profile = TaxYearProfileInput(
                taxYear = 2026,
                taxableIncomeCents = 2_400_000L, // R$ 24.000,00
            ),
            deductibles = emptyList(),
        )
        assertEquals(0L, result.complete.taxDueCents)
        assertEquals(0L, result.simplified.taxDueCents)
        assertEquals(0L, result.savingsCents)
    }
}
