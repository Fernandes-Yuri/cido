package br.com.cido

import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.di.AppContainer
import br.com.cido.ui.state.CidoAppState
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.assistant.*
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.domain.assistant.*
import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.report.*
import br.com.cido.core.domain.tax.*
import br.com.cido.reporting.OfflinePdfReportRenderer
import br.com.cido.ui.consultor.buildReportData
import br.com.cido.widget.WidgetSnapshot
import br.com.cido.widget.WidgetStateFormatter
import java.io.ByteArrayOutputStream
import java.time.YearMonth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReleaseAuditTest {
    private val universe = AssistantDataUniverse(YearMonth.of(2026, 12), emptyList(), emptyList())

    private fun simplified(income: Long) =
        IrpfSimulatorEngine.simulate(TaxYearProfileInput(2026, income), emptyList()).simplified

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

    private suspend fun stateFor(db: CidoDatabase): CidoAppState {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val real = (context.applicationContext as CidoApplication).container
        val isolated = object : AppContainer by real {
            override val database = db
            override val repository = CidoRepository(db)
        }
        return CidoAppState(isolated).also { it.initialize() }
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
            state.saveTaxYearProfile(2025, 3000000L, false, 12000L, 1, 300L)
            state.saveTaxYearProfile(2026, 6000000L, false, 24000L, 2, 600L)
            assertEquals(3000000L, state.observeTaxYearProfile(2025).first()!!.taxableIncomeCents)
            assertEquals(2, state.observeTaxYearProfile(2026).first()!!.dependentsCount)
            state.updateTransaction(
                tx, tx.amountCents, TransactionDirection.INCOME, tx.occurredAtEpochMs,
                tx.counterpartyRaw, tx.categoryId, null, null, false,
            )
            val edited = state.transactions.first().single()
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
                counts.add(annual(state.transactions.first()).transactions.size)
            }
            assertEquals(sizes, counts)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
