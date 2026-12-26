package br.com.cido.core.domain.tax

import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import java.math.BigDecimal
import java.math.RoundingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IrpfSimulatorEngineTest {
    private fun simplified(year: Int, grossIncomeCents: Long): IrpfModelResult =
        IrpfSimulatorEngine.simulate(TaxYearProfileInput(year, grossIncomeCents), emptyList()).simplified

    @Test
    fun `2026 official reference points match Lei 15270_2025`() {
        val expected = listOf(
            0L to 0L,
            3_000_000L to 0L,
            5_999_999L to 0L,
            6_000_000L to 0L,
            6_000_001L to 0L,
            7_500_000L to 433_373L,
            8_819_999L to 849_932L,
            8_820_000L to 849_932L,
            8_820_001L to 849_934L,
            12_000_000L to 1_724_434L,
        )
        for ((income, expectedDue) in expected) {
            val result = simplified(2026, income)
            assertEquals("Unexpected 2026 tax due for gross=$income", expectedDue, result.taxDueCents)
        }
        assertEquals(1_764_000L, simplified(2026, 12_000_000L).totalDeductionCents)
        assertEquals(0L, simplified(2026, 12_000_000L).annualReductionCents)
        assertEquals(269_415L, simplified(2026, 6_000_000L).annualReductionCents)
        assertEquals(269_415L, simplified(2026, 6_000_000L).progressiveTaxCents)
        assertEquals(2027, IrpfTaxTable.forYear(2026).exerciseYear)
        assertEquals(2026, IrpfTaxTable.forYear(2025).exerciseYear)
        assertEquals(2025, IrpfTaxTable.forYear(2024).exerciseYear)
    }

    @Test
    fun `2026 transition formula matches linear equation across boundaries`() {
        val gross = 7_500_000L // R$ 75.000,00
        val res = simplified(2026, gross)
        val expectedReduction = BigDecimal("842973")
            .subtract(BigDecimal.valueOf(gross).multiply(BigDecimal("0.095575")))
            .setScale(0, RoundingMode.HALF_UP)
            .longValueExact()
        assertEquals(126_161L, expectedReduction)
        assertEquals(expectedReduction, res.annualReductionCents)
        assertEquals(res.progressiveTaxCents - expectedReduction, res.taxDueCents)
    }

    @Test
    fun `recommends simplified when legal deductions are below 20 percent discount in 2026`() {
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
        // Art. 10, X da Lei nº 9.250/1995 (Lei nº 15.270/2025): teto 2026 = R$ 17.640,00
        assertEquals(1_764_000L, result.simplified.totalDeductionCents)
        assertEquals(300_000L, result.complete.totalDeductionCents)
        assertTrue(result.savingsCents > 0L)
        assertEquals(0, result.missingTaxIdCount)
        assertTrue(result.simplified.taxBalanceCents < 0L) // restituição
    }

    @Test
    fun `2025 and 2024 tables keep official simplified cap of 16754_34 and no annual reduction`() {
        val r2025 = simplified(2025, 12_000_000L)
        assertEquals(1_675_434L, r2025.totalDeductionCents)
        assertEquals(0L, r2025.annualReductionCents)
        // (120000 - 16754.34) * 27.5% - 10853.78 = 17538.78
        assertEquals(1_753_878L, r2025.taxDueCents)

        val r2024 = simplified(2024, 12_000_000L)
        assertEquals(1_675_434L, r2024.totalDeductionCents)
        assertEquals(0L, r2024.annualReductionCents)
        // (120000 - 16754.34) * 27.5% - 10740.98 = 17651.58
        assertEquals(1_765_158L, r2024.taxDueCents)

        // R$ 60.000 in 2025 has no Lei 15.270/2025 annual reduction
        assertTrue(simplified(2025, 6_000_000L).taxDueCents > 0L)
        assertEquals(0L, simplified(2025, 6_000_000L).annualReductionCents)
    }

    @Test
    fun `progressive bracket boundary checks for 2024 2025 and 2026`() {
        data class BoundaryCase(
            val boundCents: Long,
            val expectedBelowCents: Long,
            val expectedExactCents: Long,
            val expectedAboveCents: Long,
            val expectedPlusOneRealCents: Long,
        )
        val cases = listOf(
            2024 to listOf(
                BoundaryCase(2_696_320L, 0L, 0L, 0L, 8L),
                // RFB statutory deduction at 15% rounds up half a cent (4.566,225 -> 4.566,23)
                BoundaryCase(3_391_980L, 52_174L, 52_175L, 52_174L, 52_189L),
                BoundaryCase(4_501_260L, 218_566L, 218_566L, 218_567L, 218_589L),
                BoundaryCase(5_597_616L, 465_246L, 465_247L, 465_247L, 465_274L),
            ),
            2025 to listOf(
                BoundaryCase(2_846_720L, 0L, 0L, 0L, 8L),
                // RFB statutory deduction at 15% rounds up half a cent (4.679,025 -> 4.679,03)
                BoundaryCase(3_391_980L, 40_894L, 40_895L, 40_894L, 40_909L),
                BoundaryCase(4_501_260L, 207_286L, 207_286L, 207_287L, 207_309L),
                BoundaryCase(5_597_616L, 453_966L, 453_967L, 453_967L, 453_994L),
            ),
            2026 to listOf(
                BoundaryCase(2_914_560L, 0L, 0L, 0L, 8L),
                // RFB statutory deduction at 15% rounds up half a cent (4.729,905 -> 4.729,91)
                BoundaryCase(3_391_980L, 35_806L, 35_807L, 35_806L, 35_821L),
                BoundaryCase(4_501_260L, 202_198L, 202_198L, 202_199L, 202_221L),
                BoundaryCase(5_597_616L, 448_878L, 448_879L, 448_879L, 448_906L),
            ),
        )
        for ((year, bounds) in cases) {
            val table = IrpfTaxTable.forYear(year)
            // Exact upper bound of exempt bracket yields 0 tax
            assertEquals(0L, IrpfSimulatorEngine.computeProgressiveTax(bounds[0].boundCents - 1L, table.brackets))
            assertEquals(0L, IrpfSimulatorEngine.computeProgressiveTax(bounds[0].boundCents, table.brackets))
            assertTrue(IrpfSimulatorEngine.computeProgressiveTax(bounds[0].boundCents + 100L, table.brackets) > 0L)

            for (c in bounds) {
                val below = IrpfSimulatorEngine.computeProgressiveTax(c.boundCents - 1L, table.brackets)
                val exact = IrpfSimulatorEngine.computeProgressiveTax(c.boundCents, table.brackets)
                val above = IrpfSimulatorEngine.computeProgressiveTax(c.boundCents + 1L, table.brackets)
                val plusOneReal = IrpfSimulatorEngine.computeProgressiveTax(c.boundCents + 100L, table.brackets)
                assertEquals("year=$year bound=${c.boundCents} below", c.expectedBelowCents, below)
                assertEquals("year=$year bound=${c.boundCents} exact", c.expectedExactCents, exact)
                assertEquals("year=$year bound=${c.boundCents} above", c.expectedAboveCents, above)
                assertEquals("year=$year bound=${c.boundCents} +100", c.expectedPlusOneRealCents, plusOneReal)
                assertTrue("year=$year bound=${c.boundCents} below<=exact", below <= exact)
                assertTrue("year=$year bound=${c.boundCents} |above-exact|<=1", kotlin.math.abs(above - exact) <= 1L)
                assertTrue("year=$year bound=${c.boundCents} +100>exact", plusOneReal > exact)
            }
        }
    }

    @Test
    fun `recommends complete with multiple dependents education caps health PGBL and tax balance`() {
        val result = IrpfSimulatorEngine.simulate(
            profile = TaxYearProfileInput(
                taxYear = 2026,
                taxableIncomeCents = 12_000_000L, // R$ 120.000,00
                withheldTaxCents = 500_000L,
                dependentsCount = 2,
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
                // Legacy inconsistent income/pending records must be ignored
                DeductibleExpenseRecord("5", 1L, 900_000L, TaxDeductibleKind.HEALTH, "Receita Inconsistente", "11222333000181", direction = TransactionDirection.INCOME),
                DeductibleExpenseRecord("6", 1L, 700_000L, TaxDeductibleKind.HEALTH, "Pendente", "11222333000181", status = TransactionStatus.PENDING_REVIEW),
            ),
        )
        assertEquals(IrpfModel.COMPLETE, result.recommendedModel)
        assertEquals(800_000L, result.healthTotalCents)
        assertEquals(712_300L, result.educationDeductibleCents) // 2 * 356_150
        assertEquals(1_440_000L, result.pgblDeductibleCents) // 12% of 12_000_000
        assertEquals(455_016L, result.dependentsDeductionCents) // 2 * 227_508
        assertEquals(1, result.missingTaxIdCount)
        assertTrue(result.complete.taxBalanceCents > 0L) // imposto a pagar
        assertTrue(result.explanationsPtBr.any { it.contains("Educação formal limitada") })
        assertTrue(result.explanationsPtBr.any { it.contains("PGBL limitado") })
    }

    @Test
    fun `deductions exceeding income clamp taxable base and due tax to zero`() {
        val result = IrpfSimulatorEngine.simulate(
            profile = TaxYearProfileInput(taxYear = 2026, taxableIncomeCents = 4_000_000L, withheldTaxCents = 100_000L),
            deductibles = listOf(
                DeductibleExpenseRecord("1", 1L, 9_000_000L, TaxDeductibleKind.HEALTH, "Cirurgia", "11222333000181"),
            ),
        )
        assertEquals(4_000_000L, result.complete.totalDeductionCents)
        assertEquals(0L, result.complete.taxableBaseCents)
        assertEquals(0L, result.complete.taxDueCents)
        assertEquals(-100_000L, result.complete.taxBalanceCents)
    }

    @Test
    fun `exempt income pays zero tax in both models`() {
        val result = IrpfSimulatorEngine.simulate(
            profile = TaxYearProfileInput(
                taxYear = 2026,
                taxableIncomeCents = 2_400_000L,
            ),
            deductibles = emptyList(),
        )
        assertEquals(0L, result.complete.taxDueCents)
        assertEquals(0L, result.simplified.taxDueCents)
        assertEquals(0L, result.savingsCents)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects unsupported future year 2027 without silent extrapolation`() {
        IrpfTaxTable.forYear(2027)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects unsupported past year 2023 without silent extrapolation`() {
        IrpfTaxTable.forYear(2023)
    }

    @Test
    fun `income taxability classifier separates salary from exempt or exclusive inflows`() {
        assertEquals(
            IncomeTaxabilityKind.POTENTIALLY_TAXABLE_ANNUAL,
            IncomeTaxabilityClassifier.classify(DefaultPfCategories.RENDA_PRINCIPAL.id, DefaultPfCategories.RENDA_SALARIO.id, "Empresa XYZ"),
        )
        assertEquals(
            IncomeTaxabilityKind.NON_TAXABLE_OR_EXCLUSIVE,
            IncomeTaxabilityClassifier.classify(DefaultPfCategories.RENDA_EXTRA.id, DefaultPfCategories.RENDA_RENDIMENTOS.id, "Banco"),
        )
        assertEquals(
            IncomeTaxabilityKind.NON_TAXABLE_OR_EXCLUSIVE,
            IncomeTaxabilityClassifier.classify(DefaultPfCategories.RENDA_EXTRA.id, null, "Reembolso plano de saúde"),
        )
    }
}
