package br.com.cido.core.domain.report

import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.tax.TaxDeductibleKind
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaxDossierTest {
    private fun ts(year: Int, month: Int, day: Int, seq: Int = 0): Long =
        LocalDate.of(year, month, day).atTime(12, 0).toInstant(ZoneOffset.ofHours(-3)).toEpochMilli() + seq * 1_000L

    private fun expense(
        idx: Int,
        amountCents: Long,
        kind: TaxDeductibleKind,
        provider: String = "Prestador $idx",
        doc: String? = "11222333000181",
        beneficiary: String? = "Titular",
        direction: TransactionDirection = TransactionDirection.EXPENSE,
        status: TransactionStatus = TransactionStatus.CONFIRMED,
        year: Int = 2026,
    ) = ReportTransactionInput(
        id = "tax-$idx",
        occurredAtEpochMs = ts(year, ((idx - 1) % 12) + 1, ((idx - 1) % 28) + 1, idx),
        amountCents = amountCents,
        direction = direction,
        status = status,
        counterpartyRaw = provider,
        categoryName = "Saúde",
        accountName = "Conta Principal",
        notes = if (idx % 5 == 0) "=SUM(A1:A2)" else null,
        taxDeductibleKind = kind.name,
        providerTaxId = doc,
        taxBeneficiaryName = beneficiary,
    )

    @Test
    fun `handles 0 1 50 500 and 1200 deductible expenses consistently in dossier and CSV`() {
        for (size in listOf(0, 1, 50, 500, 1_200)) {
            val inputs = (1..size).map { idx ->
                val kind = TaxDeductibleKind.entries[(idx - 1) % TaxDeductibleKind.entries.size]
                val doc = if (idx % 3 == 0) null else "11222333000181"
                val beneficiary = if (idx % 2 == 0) "Dependente A" else "Titular"
                expense(idx, 10_000L, kind, "Clínica São José Extensa #$idx", doc, beneficiary)
            }
            val dossier = TaxDossierBuilder.build(
                calendarYear = 2026,
                allTransactions = inputs,
                taxableIncomeReferenceCents = 12_000_000L,
            )
            assertEquals(2026, dossier.calendarYear)
            assertEquals(2027, dossier.exerciseYear)
            assertEquals(size, dossier.items.size)
            assertEquals(size * 10_000L, dossier.totalRegisteredCents)
            assertEquals(inputs.count { it.providerTaxId == null }, dossier.missingDocumentCount)

            val csv = OfflineCsvReportFormatter.formatTaxDossier(dossier)
            assertTrue(csv.startsWith("\uFEFFAno_Calendario;Exercicio;Data;Natureza_Fiscal;Prestador;CPF_CNPJ_Prestador;Status_Documento;Beneficiario;Valor_Registrado_BRL"))
            assertEquals(size, csv.lineSequence().count { it.startsWith("2026;2027;") })
            assertTrue(csv.contains("TOTAL_GERAL;$size;"))
            if (size >= 5) {
                // CSV formula injection sanitized
                assertTrue(csv.contains("'=SUM(A1:A2)"))
            }
        }
    }

    @Test
    fun `distinguishes registered totals from legal deductible caps and filters legacy invalid rows`() {
        val inputs = listOf(
            expense(1, 800_000L, TaxDeductibleKind.HEALTH, "Hospital Central", "11222333000181", "Titular"),
            expense(2, 500_000L, TaxDeductibleKind.EDUCATION, "Faculdade Alpha", null, "Titular"),
            expense(3, 400_000L, TaxDeductibleKind.EDUCATION, "Escola Beta", "11222333000181", "Filho"),
            expense(4, 2_000_000L, TaxDeductibleKind.PGBL, "Previdência Gama", "11222333000181", "Titular"),
            expense(5, 300_000L, TaxDeductibleKind.ALIMONY_JUDICIAL, "Pensão Judicial", "52998224725", "Filho"),
            // Legacy inconsistent rows must NEVER enter dossier totals
            expense(6, 999_999L, TaxDeductibleKind.HEALTH, "Receita Errada", "11222333000181", direction = TransactionDirection.INCOME),
            expense(7, 888_888L, TaxDeductibleKind.HEALTH, "Transferência Errada", "11222333000181", direction = TransactionDirection.TRANSFER),
            expense(8, 777_777L, TaxDeductibleKind.HEALTH, "Pendente", "11222333000181", status = TransactionStatus.PENDING_REVIEW),
            expense(9, 666_666L, TaxDeductibleKind.HEALTH, "Ano Anterior", "11222333000181", year = 2025),
        )
        val dossier = TaxDossierBuilder.build(
            calendarYear = 2026,
            allTransactions = inputs,
            taxableIncomeReferenceCents = 12_000_000L, // PGBL cap = 1.440.000
        )
        assertEquals(5, dossier.items.size)
        assertEquals(4_000_000L, dossier.totalRegisteredCents)
        // Health 800k + Edu 2 * 356.150 (712.300) + PGBL 1.440.000 + Alimony 300k = 3.252.300
        assertEquals(3_252_300L, dossier.totalEstimatedDeductibleCents)
        assertEquals(747_700L, dossier.nonDeductibleExcessCents)
        assertEquals(1, dossier.missingDocumentCount)
        assertEquals(500_000L, dossier.missingDocumentTotalCents)

        val csv = OfflineCsvReportFormatter.formatTaxDossier(dossier)
        assertFalse(csv.contains("Receita Errada"))
        assertFalse(csv.contains("Transferência Errada"))
        assertFalse(csv.contains("Ano Anterior"))
        assertTrue(csv.contains(TaxDossierBuilder.MISSING_DOC_LABEL))
        assertTrue(csv.contains("11.222.333/0001-81"))
        assertTrue(csv.contains("529.982.247-25"))
    }
}
