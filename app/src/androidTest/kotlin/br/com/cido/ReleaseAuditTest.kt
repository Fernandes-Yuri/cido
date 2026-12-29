package br.com.cido

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.assistant.*
import br.com.cido.core.data.catalog.AssetPdvLexiconLoader
import br.com.cido.core.data.catalog.BrEanSeedIndex
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.entity.CatalogProductEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.local.entity.StoreProductCodeEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.data.repository.IngestResult
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.data.repository.PurchaseEditor
import br.com.cido.core.domain.assistant.*
import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.price.BarcodeClassification
import br.com.cido.core.domain.price.BarcodeClassifier
import br.com.cido.core.domain.price.MarketSpeech
import br.com.cido.core.domain.receipt.FullReceiptItemParser
import br.com.cido.core.domain.receipt.ReceiptMultiPhotoStitcher
import br.com.cido.core.domain.receipt.ShelfItem
import br.com.cido.core.domain.receipt.ShoppingSessionReceiptReconciler
import br.com.cido.core.domain.receipt.StitchWarningKind
import br.com.cido.core.domain.report.*
import br.com.cido.core.domain.tax.*
import br.com.cido.core.vault.format.VaultCodec
import br.com.cido.core.vault.format.VaultException
import br.com.cido.core.vault.format.VaultHeader
import br.com.cido.core.vault.kdf.Argon2IdPasswordKdf
import br.com.cido.core.vault.kdf.KdfParams
import br.com.cido.core.vault.manager.VaultBackupManager
import br.com.cido.core.vault.provider.DirectoryBackupProvider
import br.com.cido.di.AppContainer
import br.com.cido.reporting.OfflinePdfReportRenderer
import br.com.cido.ui.consultor.buildReportData
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancelAndJoin
import androidx.lifecycle.SavedStateHandle
import br.com.cido.ui.state.ConsultorViewModel
import br.com.cido.ui.state.ExtratoViewModel
import br.com.cido.ui.state.UiMessageBus
import br.com.cido.widget.WidgetSnapshot
import br.com.cido.widget.WidgetStateFormatter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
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

    @Test fun localAssistantNeedsNoAccountOrKeyEvenWithLegacyConsent() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("cido-byok-prefs", android.content.Context.MODE_PRIVATE)
        prefs.edit().putBoolean("byok_enabled", true).putBoolean("byok_consented", true).commit()
        val vm = ConsultorViewModel((context.applicationContext as CidoApplication).container, UiMessageBus())
        try {
            val at = LocalDate.of(2026, 12, 10).atTime(12, 0).toInstant(ZoneOffset.ofHours(-3)).toEpochMilli()
            val localData = universe.copy(transactions = listOf(
                AssistantTxRef("local-income", 10_000L, TransactionDirection.INCOME, TransactionStatus.CONFIRMED, at,
                    categoryId = "cat_renda", counterpartyRaw = "Renda fictícia", counterpartyNorm = "renda ficticia"),
                AssistantTxRef("local-expense", 2_500L, TransactionDirection.EXPENSE, TransactionStatus.CONFIRMED, at,
                    categoryId = DefaultPfCategories.ALIMENTACAO.id, counterpartyRaw = "Loja fictícia", counterpartyNorm = "loja ficticia"),
            ))
            val reply = vm.answerAssistantQuery("Qual meu saldo do mês?", localData, AssistantConversationContext())
            assertTrue(reply is AssistantReply.Answer)
            reply as AssistantReply.Answer
            assertEquals(7_500L, requireNotNull(reply.headlineCents))
            assertEquals(AssistantReply.DEFAULT_FOOTER, reply.footer)
        } finally {
            prefs.edit().clear().commit()
            vm.viewModelScope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
        }
    }

    @Test fun retiredRemoteAssistantClientIsAbsent() {
        assertTrue(runCatching { Class.forName("br.com.cido.assistant.GeminiByokClient") }.exceptionOrNull() is ClassNotFoundException)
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

    @Test fun vaultV2StreamingAndLegacyV1Restore() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fastKdf = KdfParams(memoryKiB = 8_192, iterations = 1, parallelism = 1)
        val codec = VaultCodec(kdf = Argon2IdPasswordKdf())
        val password = "SenhaAudit18#2026".toCharArray()

        // 1. Streaming v2 multi-chunk (> 200 KiB = 4+ chunks of 64 KiB) + tamper rejection in chunk 2
        val plain = ByteArray(220_000) { idx -> (idx * 31 + 7).toByte() }
        val plainSha = MessageDigest.getInstance("SHA-256").digest(plain)
            .joinToString("") { "%02x".format(it) }
        val v2Out = ByteArrayOutputStream()
        val encodeResult = codec.encodeStream(
            plainInput = ByteArrayInputStream(plain),
            payloadPlainSizeBytes = plain.size.toLong(),
            payloadSha256Hex = plainSha,
            vaultOutput = v2Out,
            password = password,
            schemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
            appVersion = "1.8",
            appVersionCode = 10800,
            kdfParams = fastKdf,
            createdAtEpochMs = start,
            enforcePasswordPolicy = false,
        )
        val v2Bytes = v2Out.toByteArray()
        assertEquals("CIDOVLT", String(v2Bytes, 0, 7, Charsets.US_ASCII))
        assertEquals(2, v2Bytes[7].toInt() and 0xFF)
        assertEquals(VaultHeader.FORMAT_VERSION_V2, encodeResult.header.formatVersion)
        assertEquals(VaultHeader.DEFAULT_CHUNK_PLAIN_SIZE_BYTES, encodeResult.header.chunkPlainSizeBytes)

        val decodedV2 = ByteArrayOutputStream()
        val v2Header = codec.decodeStream(
            vaultInput = ByteArrayInputStream(v2Bytes),
            plainOutput = decodedV2,
            password = password,
            maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
        )
        assertEquals(VaultHeader.FORMAT_VERSION_V2, v2Header.formatVersion)
        assertArrayEquals(plain, decodedV2.toByteArray())

        // Flip 1 byte deep inside chunk 2 (~80 KiB into ciphertext) -> must abort with VaultException
        val tampered = v2Bytes.copyOf()
        tampered[80_000] = (tampered[80_000].toInt() xor 0x01).toByte()
        var tamperedRejected = false
        try {
            codec.decodeStream(
                vaultInput = ByteArrayInputStream(tampered),
                plainOutput = ByteArrayOutputStream(),
                password = password,
                maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
            )
        } catch (_: VaultException) {
            tamperedRejected = true
        }
        assertTrue("Tampered chunk 2 must be rejected", tamperedRejected)

        // 2. Legacy v1 (CIDOVLT\x01) round-trip compatibility
        val v1Payload = "legacy-v1-compat-payload".repeat(128).toByteArray(Charsets.UTF_8)
        val v1Encoded = codec.encode(
            payloadPlainBytes = v1Payload,
            password = password,
            schemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
            appVersion = "1.7",
            appVersionCode = 10700,
            kdfParams = fastKdf,
            createdAtEpochMs = start,
            enforcePasswordPolicy = false,
            formatVersion = VaultHeader.FORMAT_VERSION_V1,
        )
        assertEquals(1, v1Encoded.vaultBytes[7].toInt() and 0xFF)
        val v1Decoded = codec.decode(
            vaultBytes = v1Encoded.vaultBytes,
            password = password,
            maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
        )
        assertEquals(VaultHeader.FORMAT_VERSION_V1, v1Decoded.header.formatVersion)
        assertArrayEquals(v1Payload, v1Decoded.payloadPlainBytes)

        // 3. Full VaultBackupManager v2 round-trip across two DEKs preserving ean_gtin & store_product_codes
        val srcName = "audit-v18-src.db"
        val dstName = "audit-v18-dst.db"
        context.deleteDatabase(srcName)
        context.deleteDatabase(dstName)
        val backupDir = File(context.noBackupFilesDir, "audit_v18_backup_${System.nanoTime()}").apply { mkdirs() }
        val stagingDir = File(context.noBackupFilesDir, "audit_v18_staging_${System.nanoTime()}").apply { mkdirs() }
        val random = SecureRandom()
        val srcDek = ByteArray(32).also(random::nextBytes)
        val dstDek = ByteArray(32).also(random::nextBytes)
        val srcDb = CidoDatabaseFactory.open(context, srcDek, srcName)
        try {
            CidoInitialSeeder.seedIfNeeded(srcDb, nowEpochMs = start)
            val seed = BrEanSeedIndex.fromContextAssets(context)
            val prod = requireNotNull(
                CidoRepository(srcDb).resolveOrMaterializeByEan(
                    rawEanOrGtin = "7896005800027",
                    eanSeedCatalog = seed,
                    nowEpochMs = start,
                ),
            )
            srcDb.catalogDao().upsertStoreProductCode(
                StoreProductCodeEntity(
                    id = "spc-audit-1",
                    storeNorm = "hortifruti central",
                    internalCode = "4011",
                    productId = prod.id,
                    updatedAt = start,
                ),
            )
            val manager = VaultBackupManager(context = context, codec = codec, stagingRootDir = stagingDir)
            val provider = DirectoryBackupProvider(backupDir)
            val exportRes = manager.export(
                db = srcDb,
                password = password,
                provider = provider,
                appVersion = "1.8",
                appVersionCode = 10800,
                kdfParams = fastKdf,
                nowEpochMs = start,
                enforcePasswordPolicy = false,
            )
            assertEquals(VaultHeader.FORMAT_VERSION_V2, exportRes.header.formatVersion)

            val vaultFile = File(backupDir, exportRes.writeResult.fileName)
            val prepared = vaultFile.inputStream().use { stream ->
                manager.prepareRestore(
                    vaultStream = stream,
                    password = password,
                    maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
                )
            }
            manager.commitRestore(
                prepared = prepared,
                localDek = dstDek,
                targetDatabaseName = dstName,
                activeDatabase = null,
                appVersion = "1.8",
                fileName = exportRes.writeResult.fileName,
                nowEpochMs = start,
            )
            val dstDb = CidoDatabaseFactory.open(context, dstDek, dstName)
            try {
                assertNotNull(dstDb.catalogDao().findByEanGtin("7896005800027"))
                val restoredStoreProd = dstDb.catalogDao().findProductByStoreCode("hortifruti central", "4011")
                assertEquals(prod.id, restoredStoreProd?.id)
            } finally {
                dstDb.close()
            }
        } finally {
            srcDb.close()
            context.deleteDatabase(srcName)
            context.deleteDatabase(dstName)
            backupDir.deleteRecursively()
            stagingDir.deleteRecursively()
        }
    }

    @Test fun indexedIngestBatchDeduplication() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "audit-v18-batch.db"
        context.deleteDatabase(name)
        val db = CidoDatabaseFactory.open(context, ByteArray(32).also(SecureRandom()::nextBytes), name)
        try {
            CidoInitialSeeder.seedIfNeeded(db, nowEpochMs = start)
            val repo = CidoRepository(db)

            // Seed 1 OFX externalId and 1 manual transaction for +-48h probable dedupe
            repo.ingestTransaction(
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 1_500L,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = start,
                    counterpartyRaw = "Loja Origem",
                    sourceType = SourceType.OFX,
                    externalId = "FITID-18-001",
                    payloadHash = CidoRepository.sha256Hex("fitid-18-001"),
                ),
                nowEpochMs = start,
            )
            repo.ingestTransaction(
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 4_590L,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = start + 3_600_000L,
                    counterpartyRaw = "Padaria Bairro",
                    sourceType = SourceType.MANUAL,
                    payloadHash = CidoRepository.sha256Hex("padaria-orig"),
                ),
                nowEpochMs = start,
            )

            val uniqueBatch = (1..297).map { i ->
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 2_000L + i,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = start + i * 60_000L,
                    counterpartyRaw = "Comercio Batch $i",
                    sourceType = SourceType.OFX,
                    externalId = "FITID-B-$i",
                    payloadHash = CidoRepository.sha256Hex("batch-$i"),
                )
            }
            val dupExactExternal = uniqueBatch.first().copy(
                externalId = "FITID-18-001",
                payloadHash = CidoRepository.sha256Hex("batch-dup-ext"),
            )
            val dupIntraBatch = uniqueBatch[1].copy(
                externalId = "FITID-B-DUP-INTRA",
            )
            val dupProbable = IngestTransactionRequest(
                accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                amountCents = 4_590L,
                direction = TransactionDirection.EXPENSE,
                occurredAtEpochMs = start + 5_400_000L,
                counterpartyRaw = "Padaria Bairro Ltda",
                sourceType = SourceType.NOTIFICATION,
                payloadHash = CidoRepository.sha256Hex("padaria-notif"),
            )

            val results = repo.ingestBatch(
                uniqueBatch + listOf(dupExactExternal, dupIntraBatch, dupProbable),
                nowEpochMs = start,
            )
            assertEquals(300, results.size)
            assertEquals(298, results.count { it is IngestResult.Inserted })
            assertEquals(2, results.count { it is IngestResult.DiscardedExactDuplicate })
            assertEquals(1, results.filterIsInstance<IngestResult.Inserted>().sumOf { it.duplicateCandidatesCreated })
            assertEquals(300, db.transactionDao().listAll().size)
            assertEquals(1, db.duplicateCandidateDao().listOpen().size)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun ean13CopyOnUseSeedAndShrinkflation() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "audit-v18-ean.db"
        context.deleteDatabase(name)
        val db = CidoDatabaseFactory.open(context, ByteArray(32).also(SecureRandom()::nextBytes), name)
        try {
            CidoInitialSeeder.seedIfNeeded(db, nowEpochMs = start)
            val repo = CidoRepository(db)
            val seed = BrEanSeedIndex.fromContextAssets(context)
            val lexicon = AssetPdvLexiconLoader.loadFromContextAssets(context)
            assertTrue("PDV lexicon must contain >= 400 entries, got ${lexicon.size}", lexicon.size >= 400)
            assertEquals("Copy-on-use DB must start with 0 catalog rows", 0, db.catalogDao().countProducts())

            val first = requireNotNull(
                repo.resolveOrMaterializeByEan("7896005800027", eanSeedCatalog = seed, nowEpochMs = start),
            )
            assertEquals(1, db.catalogDao().countProducts())
            assertEquals("7896005800027", first.eanGtin)
            assertEquals(250_000L, first.massMg)

            val shrinkflated = requireNotNull(
                repo.resolveOrMaterializeByEan(
                    rawEanOrGtin = "7896005800027",
                    eanSeedCatalog = seed,
                    observedLabel = "Café Torrado e Moído 3 Corações 200g",
                    nowEpochMs = start + 86_400_000L,
                ),
            )
            assertEquals(2, db.catalogDao().countProducts())
            assertEquals("7896005800027", shrinkflated.eanGtin)
            assertEquals(200_000L, shrinkflated.massMg)
            assertNull("Old 250g row must release EAN on shrinkflation", db.catalogDao().product(first.canonicalKey)?.eanGtin)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun bulkProduceRailStoreCodesAndResilientSpeech() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "audit-v18-bulk.db"
        context.deleteDatabase(name)
        val db = CidoDatabaseFactory.open(context, ByteArray(32).also(SecureRandom()::nextBytes), name)
        try {
            val scale = BarcodeClassifier.classify("2040110007733")
            assertTrue(scale is BarcodeClassification.ScaleVariableBarcode)
            val (eanMeta, internalMeta) = PurchaseEditor.extractBarcodeMetadata(scale)
            assertNull("Scale barcode 20..29 must never enter global ean_gtin", eanMeta)
            assertEquals("4011", internalMeta)

            CidoInitialSeeder.seedIfNeeded(db, nowEpochMs = start)
            val seed = BrEanSeedIndex.fromContextAssets(context)
            val lexicon = AssetPdvLexiconLoader.loadFromContextAssets(context)
            val repo = CidoRepository(db)
            val inserted = repo.ingestTransaction(
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 690L,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = start,
                    counterpartyRaw = "Hortifruti Central",
                    sourceType = SourceType.OCR_SESSION,
                    payloadHash = CidoRepository.sha256Hex("audit-bulk-tx"),
                ),
                nowEpochMs = start,
            ) as IngestResult.Inserted
            val sessionDao = db.shoppingSessionDao()
            sessionDao.upsertSession(
                ShoppingSessionEntity(
                    id = "bulk-session-18",
                    transactionId = inserted.transactionId,
                    storeName = "Hortifruti Central",
                    status = "COMPLETED",
                    totalCents = 690L,
                    startedAt = start,
                    finishedAt = start,
                ),
            )
            val catalogProduct = CatalogProductEntity(
                id = "prod-banana-18",
                canonicalKey = "banana prata|kg",
                displayTitle = "Banana Prata",
                isPerKg = true,
                needsNameReview = false,
                confirmedByUser = true,
                createdAt = start,
                updatedAt = start,
            )
            db.catalogDao().save(catalogProduct)
            sessionDao.upsertItem(
                ShoppingSessionItemEntity(
                    id = "bulk-item-18",
                    sessionId = "bulk-session-18",
                    productId = catalogProduct.id,
                    label = "Banana Prata",
                    unitPriceCents = 690L,
                    quantityMilli = 1_000L,
                    lineTotalCents = 690L,
                    priceKind = "PER_KG",
                    canonicalProductKey = "banana prata|kg",
                    isPerKg = true,
                    createdAt = start,
                ),
            )

            val receipt = FullReceiptItemParser.parse(
                """
                HORTIFRUTI CENTRAL
                001 4011 BANANA PRATA
                1,120 KG X 6,90 7,73
                Valor a pagar R$ 7,73
                """.trimIndent(),
            )
            val matches = ShoppingSessionReceiptReconciler.reconcile(
                shelf = listOf(ShelfItem("bulk-item-18", "banana prata|kg", "Banana Prata", 1_000L, true, 690L, 690L)),
                receipt = receipt,
                lexicon = lexicon,
            )
            assertEquals("MATCHED", matches.single().state)

            val editor = PurchaseEditor(db, seed, lexicon)
            val before = requireNotNull(editor.load(inserted.transactionId))
            editor.applyReceipt(before, receipt, null)

            val updatedItem = sessionDao.listItems("bulk-session-18").single()
            assertEquals(1_120L, updatedItem.quantityMilli)
            assertEquals(773L, updatedItem.lineTotalCents)
            assertNull(updatedItem.eanGtin)
            assertEquals("4011", updatedItem.storeInternalCode)
            assertNotNull(db.catalogDao().findProductByStoreCode("hortifruti central", "4011"))
            assertNull(db.catalogDao().findProductByStoreCode("outro mercado", "4011"))

            val coca = MarketSpeech.parse("Coca-Cola 2 litros 9,99")
            assertEquals(999L, coca?.cents)
            val reversed = MarketSpeech.parse("8,99 dois pacotes de azeitona")
            assertEquals(899L, reversed?.cents)
            assertEquals(2_000L, reversed?.quantity)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun multiPhotoReceiptStitchingAndGaps() {
        val part1 = FullReceiptItemParser.parse(
            """
            MERCADO LONGO
            001 100101 ARROZ 5KG 1 UN X 25,00 25,00
            002 100102 FEIJAO 1KG 1 UN X 8,00 8,00
            003 100103 ACUCAR 1KG 1 UN X 5,00 5,00
            004 100104 SAL 1KG 1 UN X 2,00 2,00
            005 100105 OLEO 900ML 1 UN X 7,00 7,00
            006 100106 LEITE 1L 1 UN X 5,50 5,50
            """.trimIndent(),
        )
        val part2 = FullReceiptItemParser.parse(
            """
            005 100105 OLEO 900ML 1 UN X 7,00 7,00
            006 100106 LEITE 1L 1 UN X 5,50 5,50
            007 100107 CAFE 250G 1 UN X 12,50 12,50
            008 100108 MACARRAO 500G 1 UN X 4,50 4,50
            009 100109 MOLHO 300G 1 UN X 3,00 3,00
            010 100110 FARINHA 1KG 1 UN X 6,50 6,50
            Subtotal R$ 79,00
            Valor a pagar R$ 79,00
            """.trimIndent(),
        )
        val ok = ReceiptMultiPhotoStitcher.stitchReceipts(listOf(part1, part2))
        assertEquals((1..10).toList(), ok.receipt.items.map { it.index })
        assertTrue(ok.receipt.isTotalReconciled)
        assertTrue(ok.warnings.isEmpty())

        val gapPart1 = FullReceiptItemParser.parse(
            """
            MERCADO LONGO
            001 100101 ARROZ 5KG 1 UN X 25,00 25,00
            002 100102 FEIJAO 1KG 1 UN X 8,00 8,00
            003 100103 ACUCAR 1KG 1 UN X 5,00 5,00
            004 100104 SAL 1KG 1 UN X 2,00 2,00
            """.trimIndent(),
        )
        val gapPart2 = FullReceiptItemParser.parse(
            """
            007 100107 CAFE 250G 1 UN X 12,50 12,50
            008 100108 MACARRAO 500G 1 UN X 4,50 4,50
            009 100109 MOLHO 300G 1 UN X 3,00 3,00
            010 100110 FARINHA 1KG 1 UN X 6,50 6,50
            Subtotal R$ 79,00
            Valor a pagar R$ 79,00
            """.trimIndent(),
        )
        val gapped = ReceiptMultiPhotoStitcher.stitchReceipts(listOf(gapPart1, gapPart2))
        assertEquals(listOf(5, 6), gapped.missingIndices)
        assertTrue(gapped.warnings.any { it.kind == StitchWarningKind.SEQUENCE_GAPS })
        assertTrue(gapped.warnings.any { it.kind == StitchWarningKind.TOTAL_MISMATCH })
    }
}
