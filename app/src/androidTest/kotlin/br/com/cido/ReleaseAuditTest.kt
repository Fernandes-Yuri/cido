package br.com.cido

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.assistant.*
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.domain.assistant.*
import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.report.*
import br.com.cido.core.domain.tax.*
import br.com.cido.di.AppContainer
import br.com.cido.reporting.OfflinePdfReportRenderer
import br.com.cido.ui.consultor.buildReportData
import androidx.lifecycle.SavedStateHandle
import br.com.cido.ui.state.ConsultorViewModel
import br.com.cido.ui.state.ExtratoViewModel
import br.com.cido.ui.state.UiMessageBus
import br.com.cido.widget.WidgetSnapshot
import br.com.cido.widget.WidgetStateFormatter
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReleaseAuditTest {
    private val universe = AssistantDataUniverse(YearMonth.of(2026, 12), emptyList(), emptyList())

    private fun simplified(income: Long) =
        IrpfSimulatorEngine.simulate(TaxYearProfileInput(2026, income), emptyList()).simplified

    @Test fun receiptPriceOutcomesAndStorePrograms() {
        val shelf = listOf(br.com.cido.core.domain.receipt.ShelfItem("a", "", "ARROZ", 1000L, false, 990L))
        for ((footer, expected) in listOf(
            "Desc(-) 1,00\nValor a Pagar 9,90" to "MATCHED",
            "Subtotal 10,90\nValor a Pagar 9,90" to "DISCOUNTED_AT_SUBTOTAL",
            "Subtotal 10,90\nValor a Pagar 10,90" to "PRICE_DISCREPANCY",
        )) {
            val receipt = br.com.cido.core.domain.receipt.FullReceiptItemParser.parse(
                "001 ARROZ 1 UN X 10,90 10,90\n$footer",
            )
            val matches = br.com.cido.core.domain.receipt.ShoppingSessionReceiptReconciler.reconcile(shelf, receipt)
            assertEquals(expected, matches.single().state)
        }
        val programs = br.com.cido.core.domain.ocr.BrazilianStorePrograms
        assertEquals("CLUB", programs.detect("Meu Carrefour")?.kind?.name)
        assertEquals("STORE_CARD", programs.detect("Cartão Carrefour")?.kind?.name)
    }

    @Test fun annualReduction2026() {
        assertEquals(0L, simplified(6_000_000L).taxDueCents)
    }

    @Test fun annualDiscountCap2026() {
        assertEquals(1_764_000L, simplified(12_000_000L).totalDeductionCents)
    }

    @Test fun annualTaxAboveReduction2026() {
        // 102360 * 27.5% - 10904.66
        assertEquals(1_724_434L, simplified(12_000_000L).taxDueCents)
    }

    private class Recorder : ByokHttpTransport {
        val bodies = mutableListOf<String>()
        var status = 429
        override suspend fun postJson(request: ByokHttpRequest): ByokHttpResponse {
            bodies.add(request.jsonBody)
            return ByokHttpResponse(status, "{}")
        }
    }

    private suspend fun query(recorder: Recorder, enabled: Boolean, consent: Boolean, key: String?) =
        GeminiByokClient(recorder).askOrFallback(
            "Quanto gastei com CLINICA_FICTICIA_473?",
            universe, AssistantConversationContext(), OutboundConsentState(enabled, consent), key,
        )

    @Test fun consentAndFallback() = runBlocking {
        val recorder = Recorder()
        query(recorder, false, true, "fixture")
        query(recorder, true, false, "fixture")
        query(recorder, true, true, null)
        assertTrue(recorder.bodies.isEmpty())
        for (status in listOf(401, 429, 500, 200)) {
            recorder.status = status
            assertTrue(query(recorder, true, true, "fixture") is ByokOutcome.FallbackToLocal)
        }
        assertEquals(4, recorder.bodies.size)
    }

    @Test fun summariesOnly() = runBlocking {
        val recorder = Recorder()
        query(recorder, true, true, "fixture")
        assertFalse("Free text in outbound body", recorder.bodies.single().contains("CLINICA_FICTICIA_473"))
    }

    @Test fun singleConfirmation() {
        val coordinator = AssistantMutationCoordinator()
        for (command in listOf("gastei 25,00 no mercado", "criar meta viagem de 500")) {
            val mutation = requireNotNull(AssistantMutationCommandParser.tryParse(command, universe))
            coordinator.stage(mutation)
            assertEquals(mutation, coordinator.confirmOnce(mutation.confirmationToken))
            assertNull(coordinator.confirmOnce(mutation.confirmationToken))
        }
    }

    @Test fun widgetMasking() {
        for (bits in 0..7) {
            val snapshot = WidgetSnapshot("Dez", -12345L, bits and 1 != 0, bits and 2 != 0, bits and 4 != 0)
            val display = WidgetStateFormatter.format(snapshot)
            assertEquals(bits != 4, display.isMasked)
            if (display.isMasked) assertFalse(display.balanceText.any { it.isDigit() })
        }
    }

    private val start = 1_767_268_800_000L // January 2026
    private fun row(i: Int) = TransactionEntity(
        id = "audit-$i", accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
        categoryId = DefaultPfCategories.ALIMENTACAO.id, amountCents = 100L,
        direction = "EXPENSE", occurredAtEpochMs = start + i * 1000L,
        zoneOffsetMinutes = -180, counterpartyRaw = "Mercado $i", counterpartyNorm = "mercado $i",
        dedupeFingerprint = "audit-$i", createdAt = start, updatedAt = start,
        taxDeductibleKind = "HEALTH", taxBeneficiaryName = "Beneficiário $i",
    )

    private fun annual(rows: List<TransactionEntity>) =
        buildReportData(ReportPeriod.Annual(2026), rows, emptyList(), emptyList())

    @Test fun realPdfAndCsv() {
        val report = annual((1..1095).map(::row))
        val csv = OfflineCsvReportFormatter.format(report)
        assertEquals(1095, csv.lineSequence().count { it.contains("Beneficiário ") })
        val bytes = ByteArrayOutputStream()
        OfflinePdfReportRenderer.render(report, bytes)
        assertEquals("%PDF", String(bytes.toByteArray(), 0, 4, Charsets.US_ASCII))
    }

    private data class AuditState(
        val extrato: ExtratoViewModel,
        val consultor: ConsultorViewModel,
    )

    private suspend fun stateFor(db: CidoDatabase): AuditState {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val real = (context.applicationContext as CidoApplication).container
        val isolated = object : AppContainer by real {
            override val database = db
            override val repository = CidoRepository(db)
        }
        CidoInitialSeeder.seedIfNeeded(db)
        val bus = UiMessageBus()
        return AuditState(
            extrato = ExtratoViewModel(isolated, SavedStateHandle(), bus),
            consultor = ConsultorViewModel(isolated, bus),
        )
    }

    @Test fun fiscalProfileAndDirectionChange() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "audit-edit.db"
        context.deleteDatabase(name)
        val db = CidoDatabaseFactory.open(context, java.util.UUID.randomUUID().toString().toByteArray(), name)
        try {
            val state = stateFor(db)
            val tx = row(1)
            db.transactionDao().upsert(tx)
            state.consultor.saveTaxYearProfile(2025, 3000000L, false, 12000L, 1, 300L)
            state.consultor.saveTaxYearProfile(2026, 6000000L, false, 24000L, 2, 600L)
            assertEquals(3000000L, state.consultor.observeTaxYearProfile(2025).first()!!.taxableIncomeCents)
            assertEquals(2, state.consultor.observeTaxYearProfile(2026).first()!!.dependentsCount)
            state.extrato.updateTransaction(
                tx, tx.amountCents, TransactionDirection.INCOME, tx.occurredAtEpochMs,
                tx.counterpartyRaw, tx.categoryId, null, null, false,
            )
            val edited = state.extrato.transactions.first().single()
            assertEquals("INCOME", edited.direction)
            assertNull("Income must not remain deductible", edited.taxDeductibleKind)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun annualReportFromRecentFeed() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "audit-history.db"
        context.deleteDatabase(name)
        val db = CidoDatabaseFactory.open(context, java.util.UUID.randomUUID().toString().toByteArray(), name)
        try {
            val state = stateFor(db)
            val dao = db.transactionDao()
            val counts = mutableListOf<Int>()
            val sizes = listOf(0, 1, 499, 500, 501, 1095)
            var inserted = 0
            for (size in sizes) {
                while (inserted < size) dao.upsert(row(++inserted))
                val full = dao.listInPeriod(start, start + 2_000_000L)
                assertEquals(size, annual(full).transactions.size)
                assertEquals(size * 100L, dao.sumByDirectionInPeriod("EXPENSE", start, start + 2_000_000L))
                // Exercise the real production report path backed by period-indexed Room queries.
                counts.add(state.consultor.buildFinancialReport(ReportPeriod.Annual(2026)).transactions.size)
            }
            assertEquals(sizes, counts)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun tenThousandMultiYearHistoryIntegrity() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "audit-10k.db"
        context.deleteDatabase(name)
        val db = CidoDatabaseFactory.open(context, java.util.UUID.randomUUID().toString().toByteArray(), name)
        try {
            val state = stateFor(db)
            val dao = db.transactionDao()
            val years = listOf(2023, 2024, 2025, 2026)
            val entities = (0 until 10_000).map { i ->
                val year = years[i % 4]
                val month = ((i / 4) % 12) + 1
                val day = ((i / 48) % 28) + 1
                val epochMs = LocalDate.of(year, month, day).atTime(12, 0)
                    .toInstant(ZoneOffset.ofHours(-3)).toEpochMilli() + (i % 100) * 1_000L
                val status = when {
                    i % 25 == 0 -> TransactionStatus.PENDING_REVIEW.name
                    i % 40 == 0 -> TransactionStatus.MERGED.name
                    else -> TransactionStatus.CONFIRMED.name
                }
                val direction = when {
                    i % 10 == 0 -> TransactionDirection.INCOME.name
                    i % 15 == 0 -> TransactionDirection.TRANSFER.name
                    else -> TransactionDirection.EXPENSE.name
                }
                val amount = 1_000L + (i % 200) * 50L
                val isDeductible = direction == TransactionDirection.EXPENSE.name && status == TransactionStatus.CONFIRMED.name && i % 50 == 1
                TransactionEntity(
                    id = "k10-$i",
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    categoryId = if (direction == TransactionDirection.INCOME.name) DefaultPfCategories.RENDA_PRINCIPAL.id else DefaultPfCategories.ALIMENTACAO.id,
                    amountCents = amount,
                    direction = direction,
                    status = status,
                    occurredAtEpochMs = epochMs,
                    zoneOffsetMinutes = -180,
                    counterpartyRaw = "Historico $year $i",
                    counterpartyNorm = "historico $year $i",
                    dedupeFingerprint = "k10-$i",
                    createdAt = epochMs,
                    updatedAt = epochMs,
                    taxDeductibleKind = if (isDeductible) TaxDeductibleKind.HEALTH.name else null,
                    providerTaxId = if (isDeductible) "11222333000181" else null,
                    taxBeneficiaryName = if (isDeductible) "Titular" else null,
                )
            }
            entities.chunked(1_000).forEach { dao.upsertAll(it) }

            val expected2026 = entities.filter {
                it.status == TransactionStatus.CONFIRMED.name &&
                    FinancialReportBuilder.competenceYearMonth(it.occurredAtEpochMs, it.zoneOffsetMinutes).year == 2026
            }
            val report2026 = state.consultor.buildFinancialReport(ReportPeriod.Annual(2026))
            assertEquals(expected2026.size, report2026.transactions.size)
            assertEquals(expected2026.filter { it.direction == "INCOME" }.sumOf { it.amountCents }, report2026.totalIncomeCents)
            assertEquals(expected2026.filter { it.direction == "EXPENSE" }.sumOf { it.amountCents }, report2026.totalExpenseCents)
            assertEquals(expected2026.filter { it.direction == "TRANSFER" }.sumOf { it.amountCents }, report2026.totalTransferCents)

            // Deductible total matches exact SQL/domain calculation
            val expectedDeductible2026 = expected2026.filter {
                it.direction == "EXPENSE" && it.taxDeductibleKind != null
            }.sumOf { it.amountCents }
            assertEquals(expectedDeductible2026, state.consultor.observeYearDeductibleTotalCents(2026).first())

            // Historical search reaches 2023 records beyond the first page
            val oldSearch = state.extrato.observeExtratoFeed(
                accountId = null,
                statusFilter = null,
                directionFilter = null,
                rawQuery = "historico 2023 0",
                matchingCategoryIds = emptyList(),
                limit = 200,
            ).first()
            assertTrue(oldSearch.any { it.id == "k10-0" })

            // Verify immediate recalculation after editing and deleting a 2026 record
            val targetTx = expected2026.first { it.direction == "EXPENSE" && it.taxDeductibleKind == null }
            state.extrato.updateTransaction(
                targetTx, targetTx.amountCents + 500L, TransactionDirection.EXPENSE, targetTx.occurredAtEpochMs,
                targetTx.counterpartyRaw, targetTx.categoryId, null, null, false,
            )
            assertEquals(
                report2026.totalExpenseCents + 500L,
                state.consultor.buildFinancialReport(ReportPeriod.Annual(2026)).totalExpenseCents,
            )
            state.extrato.deleteTransaction(targetTx.id)
            assertEquals(
                report2026.totalExpenseCents - targetTx.amountCents,
                state.consultor.buildFinancialReport(ReportPeriod.Annual(2026)).totalExpenseCents,
            )

            // Historical 2024 query stays intact and independent of 2026
            val expected2024Count = entities.count {
                it.status == TransactionStatus.CONFIRMED.name &&
                    FinancialReportBuilder.competenceYearMonth(it.occurredAtEpochMs, it.zoneOffsetMinutes).year == 2024
            }
            assertEquals(expected2024Count, state.consultor.buildFinancialReport(ReportPeriod.Annual(2024)).transactions.size)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun fiscalDirectionTransitionsAndLegacyIntegrity() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "audit-fiscal-transitions.db"
        context.deleteDatabase(name)
        val db = CidoDatabaseFactory.open(context, java.util.UUID.randomUUID().toString().toByteArray(), name)
        try {
            val state = stateFor(db)
            val dao = db.transactionDao()
            val tx = row(1).copy(amountCents = 50_000L, providerTaxId = "11222333000181")
            dao.upsert(tx)
            assertEquals(50_000L, state.consultor.observeYearDeductibleTotalCents(2026).first())

            // EXPENSE deductible -> INCOME clears deduction and recalculates dossier
            state.extrato.updateTransaction(
                tx, tx.amountCents, TransactionDirection.INCOME, tx.occurredAtEpochMs,
                tx.counterpartyRaw, tx.categoryId, null, null, false,
                taxDeductibleKind = TaxDeductibleKind.HEALTH,
                providerTaxId = "11222333000181",
                taxBeneficiaryName = "Titular",
            )
            var current = dao.getById(tx.id)!!
            assertNull(current.taxDeductibleKind)
            assertNull(current.taxBeneficiaryName)
            assertEquals(0L, state.consultor.observeYearDeductibleTotalCents(2026).first())
            assertEquals(0, state.consultor.buildTaxDossier(2026).items.size)

            // INCOME -> EXPENSE deductible re-enables cleanly
            state.extrato.updateTransaction(
                current, 60_000L, TransactionDirection.EXPENSE, tx.occurredAtEpochMs,
                tx.counterpartyRaw, tx.categoryId, null, null, false,
                taxDeductibleKind = TaxDeductibleKind.EDUCATION,
                providerTaxId = "11222333000181",
                taxBeneficiaryName = "Dependente 1",
            )
            current = dao.getById(tx.id)!!
            assertEquals("EDUCATION", current.taxDeductibleKind)
            assertEquals("Dependente 1", current.taxBeneficiaryName)
            assertEquals(60_000L, state.consultor.observeYearDeductibleTotalCents(2026).first())

            // EXPENSE deductible -> TRANSFER clears deduction
            state.extrato.updateTransaction(
                current, 60_000L, TransactionDirection.TRANSFER, tx.occurredAtEpochMs,
                tx.counterpartyRaw, tx.categoryId, null, null, false,
                taxDeductibleKind = TaxDeductibleKind.EDUCATION,
                providerTaxId = "11222333000181",
                taxBeneficiaryName = "Dependente 1",
            )
            current = dao.getById(tx.id)!!
            assertNull(current.taxDeductibleKind)
            assertNull(current.taxBeneficiaryName)
            assertEquals(0L, state.consultor.observeYearDeductibleTotalCents(2026).first())

            // Direct SQL legacy inconsistent rows (PENDING_REVIEW, MERGED, INCOME with HEALTH) never enter dossier
            dao.upsert(row(2).copy(direction = "INCOME", taxDeductibleKind = "HEALTH", amountCents = 99_999L))
            dao.upsert(row(3).copy(status = "PENDING_REVIEW", taxDeductibleKind = "HEALTH", amountCents = 88_888L))
            dao.upsert(row(4).copy(status = "MERGED", taxDeductibleKind = "HEALTH", amountCents = 77_777L))
            assertEquals(0L, state.consultor.observeYearDeductibleTotalCents(2026).first())
            assertEquals(0, state.consultor.buildTaxDossier(2026).items.size)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun taxDossierPdfAndCsvSemanticCompleteness() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sizes = listOf(0, 1, 50, 500, 1_095)
        val pageCounts = mutableListOf<Int>()
        for (size in sizes) {
            val inputs = (1..size).map { i ->
                val kind = TaxDeductibleKind.entries[(i - 1) % TaxDeductibleKind.entries.size]
                ReportTransactionInput(
                    id = "dos-$i",
                    occurredAtEpochMs = start + i * 86_400_000L / 4,
                    amountCents = 25_000L,
                    direction = TransactionDirection.EXPENSE,
                    status = TransactionStatus.CONFIRMED,
                    counterpartyRaw = "Instituição Médica e Educacional de Nome Muito Extenso Nº $i",
                    categoryName = "Saúde e Educação",
                    accountName = "Conta Principal",
                    taxDeductibleKind = kind.name,
                    providerTaxId = if (i % 4 == 0) null else "11222333000181",
                    taxBeneficiaryName = if (i % 2 == 0) "Dependente $i" else "Titular",
                )
            }
            val dossier = TaxDossierBuilder.build(2026, inputs, taxableIncomeReferenceCents = 12_000_000L)
            val csv = OfflineCsvReportFormatter.formatTaxDossier(dossier)
            assertEquals(size, csv.lineSequence().count { it.startsWith("2026;2027;") })
            assertTrue(csv.contains("TOTAL_GERAL;$size;"))

            val pdfFile = File(context.cacheDir, "audit-dossier-$size.pdf")
            try {
                pdfFile.outputStream().use { out -> OfflinePdfReportRenderer.renderTaxDossier(dossier, out) }
                assertTrue(pdfFile.length() > 500L)
                ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        assertTrue("Expected at least 1 page for size=$size", renderer.pageCount >= 1)
                        if (size >= 50) assertTrue("Expected multi-page PDF for size=$size", renderer.pageCount > 1)
                        pageCounts.add(renderer.pageCount)

                        // Render first and last page to verify actual non-blank visual content
                        for (pageIdx in listOf(0, renderer.pageCount - 1).distinct()) {
                            renderer.openPage(pageIdx).use { page ->
                                val bmp = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                                try {
                                    Canvas(bmp).drawColor(Color.WHITE)
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    var nonWhitePixels = 0
                                    for (y in 0 until bmp.height step 4) {
                                        for (x in 0 until bmp.width step 4) {
                                            if (bmp.getPixel(x, y) != Color.WHITE) nonWhitePixels++
                                        }
                                    }
                                    assertTrue("Page $pageIdx of dossier size=$size rendered blank", nonWhitePixels > 50)
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                    }
                }
            } finally {
                pdfFile.delete()
            }
        }
        assertTrue("1095-item dossier must have more pages than 50-item dossier", pageCounts.last() > pageCounts[2])
    }
}
