package br.com.jotta

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.jotta.core.data.local.JotaDatabaseFactory
import br.com.jotta.core.data.local.JotaInitialSeeder
import br.com.jotta.core.data.local.entity.BudgetEntity
import br.com.jotta.core.data.local.entity.GoalEntity
import br.com.jotta.core.data.local.entity.ShoppingSessionEntity
import br.com.jotta.core.data.local.entity.ShoppingSessionItemEntity
import br.com.jotta.core.data.repository.IngestResult
import br.com.jotta.core.data.repository.IngestTransactionRequest
import br.com.jotta.core.data.repository.JotaRepository
import br.com.jotta.core.domain.catalog.DefaultPfCategories
import br.com.jotta.core.domain.model.CategoryBudgetSnapshot
import br.com.jotta.core.domain.model.EntityId
import br.com.jotta.core.domain.model.FinancialSnapshot
import br.com.jotta.core.domain.model.LocalQueryIntent
import br.com.jotta.core.domain.model.QueryAnswer
import br.com.jotta.core.domain.model.SourceType
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionSummaryItem
import br.com.jotta.core.domain.normalize.PtBrNormalizer
import br.com.jotta.core.domain.price.DosageUnit
import br.com.jotta.core.domain.price.HistoricalProductPrice
import br.com.jotta.core.domain.price.PriceComparisonStatus
import br.com.jotta.core.domain.price.PriceComparisonWindow
import br.com.jotta.core.domain.price.PriceTrend
import br.com.jotta.core.domain.price.ProductIdentityParser
import br.com.jotta.core.domain.price.ProductMeasureSignature
import br.com.jotta.core.domain.price.ProductPriceHistoryMatcher
import br.com.jotta.core.domain.rules.DeclarativeKotlinRuleEngine
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end populated SQLCipher smoke test covering realistic PF data, cross-brand & unit
 * price-history matching, Consultor privacy masking, and CRUD mutations (#52).
 */
@RunWith(AndroidJUnit4::class)
class AppPopulatedE2eSmokeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @After
    fun cleanup() {
        runCatching { context.deleteDatabase(TEST_DB_NAME) }
    }

    @Test
    fun populatedDatabase_verifiesPriceHistory_consultorPrivacy_andCrudFlow() = runBlocking {
        val db = JotaDatabaseFactory.open(
            context = context,
            passphrase = "jota-ftl-populated-e2e-pass".toByteArray(StandardCharsets.UTF_8),
            databaseName = TEST_DB_NAME,
        )
        try {
            val baseTime = 1_766_300_000_000L
            JotaInitialSeeder.seedIfNeeded(db, nowEpochMs = baseTime)
            val repo = JotaRepository(db)
            val ruleEngine = DeclarativeKotlinRuleEngine()

            // 1. Seed 6 synthetic transactions across categories (1 income, 5 expenses).
            val txSpecs = listOf(
                Triple(TransactionDirection.INCOME, 550_000L, "SALARIO EMPRESA"),
                Triple(TransactionDirection.EXPENSE, 24_900L, "SUPERMERCADO BAIRRO"),
                Triple(TransactionDirection.EXPENSE, 6_500L, "IFOOD PEDIDO"),
                Triple(TransactionDirection.EXPENSE, 3_900L, "UBER TRIP"),
                Triple(TransactionDirection.EXPENSE, 8_490L, "DROGARIA SAO PAULO"),
                Triple(TransactionDirection.EXPENSE, 15_000L, "CONTA ENERGIA"),
            )
            val insertedIds = mutableListOf<String>()
            txSpecs.forEachIndexed { idx, (dir, cents, cp) ->
                val result = repo.ingestTransaction(
                    IngestTransactionRequest(
                        accountId = JotaInitialSeeder.DEFAULT_ACCOUNT_ID,
                        amountCents = cents,
                        direction = dir,
                        occurredAtEpochMs = baseTime + idx * 3_600_000L,
                        counterpartyRaw = cp,
                        sourceType = SourceType.MANUAL,
                        payloadHash = JotaRepository.sha256Hex("E2E|$idx|$cp|$cents"),
                    ),
                    nowEpochMs = baseTime + idx * 3_600_000L,
                )
                assertTrue(result is IngestResult.Inserted)
                insertedIds.add((result as IngestResult.Inserted).transactionId)
            }
            assertEquals(6, db.transactionDao().listAll().size)

            // 2. Seed 2 budgets and 1 goal.
            val foodBudgetId = EntityId.newUuidV4()
            val transportBudgetId = EntityId.newUuidV4()
            db.budgetDao().upsert(
                BudgetEntity(
                    id = foodBudgetId,
                    categoryId = DefaultPfCategories.ALIMENTACAO.id,
                    yearMonth = "2026-12",
                    limitCents = 40_000L,
                    updatedAt = baseTime,
                ),
            )
            db.budgetDao().upsert(
                BudgetEntity(
                    id = transportBudgetId,
                    categoryId = DefaultPfCategories.TRANSPORTE.id,
                    yearMonth = "2026-12",
                    limitCents = 20_000L,
                    updatedAt = baseTime,
                ),
            )
            val goalId = EntityId.newUuidV4()
            db.goalDao().upsert(
                GoalEntity(
                    id = goalId,
                    name = "Reserva Emergência",
                    targetCents = 1_000_000L,
                    currentCents = 150_000L,
                    status = "ACTIVE",
                    createdAt = baseTime,
                    updatedAt = baseTime,
                ),
            )

            // 3. Seed 2 completed shopping sessions with structured v3 items.
            val session1Id = EntityId.newUuidV4()
            val session2Id = EntityId.newUuidV4()
            val day1 = baseTime - 7L * 86_400_000L
            val day2 = baseTime
            db.shoppingSessionDao().upsertSession(
                ShoppingSessionEntity(
                    id = session1Id,
                    storeName = "Mercado Anterior",
                    status = "COMPLETED",
                    totalCents = 3_039L,
                    startedAt = day1,
                    finishedAt = day1,
                ),
            )
            db.shoppingSessionDao().upsertSession(
                ShoppingSessionEntity(
                    id = session2Id,
                    storeName = "Mercado Atual",
                    status = "COMPLETED",
                    totalCents = 3_279L,
                    startedAt = day2,
                    finishedAt = day2,
                ),
            )

            suspend fun insertItem(sessionId: String, label: String, brand: String, priceCents: Long, createdAt: Long) {
                val id = ProductIdentityParser.parse(rawLabel = label, explicitBrand = brand)
                db.shoppingSessionDao().upsertItem(
                    ShoppingSessionItemEntity(
                        id = EntityId.newUuidV4(),
                        sessionId = sessionId,
                        label = label,
                        unitPriceCents = priceCents,
                        quantityMilli = 1_000L,
                        lineTotalCents = priceCents,
                        priceKind = "REGULAR",
                        brandRaw = id.brandRaw,
                        brandNorm = id.brandNorm,
                        canonicalProductKey = id.canonicalProductKey,
                        dosageMcg = id.measureSignature.dosageMcg,
                        dosageUnit = id.measureSignature.dosageUnit?.name,
                        massMg = id.measureSignature.massMg,
                        volumeMicroL = id.measureSignature.volumeMicroL,
                        packCount = id.measureSignature.packCount,
                        isPerKg = id.measureSignature.isPerKg,
                        createdAt = createdAt,
                    ),
                )
            }

            // Session 1 (baseline)
            insertItem(session1Id, "Arroz Branco Tipo 1 Tio João 5kg", "Tio João", 2_490L, day1)
            insertItem(session1Id, "Leite Integral Piracanjuba 1L", "Piracanjuba", 549L, day1)
            insertItem(session1Id, "Dipirona 500mg", "Medley", 890L, day1)

            // Session 2 (new prices)
            val arrozAtual = ProductIdentityParser.parse("Arroz Branco Tipo 1 Camil 5kg", explicitBrand = "Camil")
            val leiteAtual = ProductIdentityParser.parse("Leite Integral Italac 1000ml", explicitBrand = "Italac")
            val dipirona1g = ProductIdentityParser.parse("Dipirona 1g", explicitBrand = "Medley")

            val historyRows = db.shoppingSessionDao().getCompletedHistoryItems(limit = 100)
            assertEquals(3, historyRows.size)
            val history = historyRows.map { row ->
                HistoricalProductPrice(
                    itemId = row.itemId,
                    sessionId = row.sessionId,
                    storeName = row.storeName,
                    label = row.label,
                    brandRaw = row.brandRaw,
                    brandNorm = row.brandNorm,
                    canonicalProductKey = row.canonicalProductKey,
                    measureSignature = ProductMeasureSignature(
                        dosageMcg = row.dosageMcg,
                        dosageUnit = row.dosageUnit?.let { DosageUnit.valueOf(it) },
                        massMg = row.massMg,
                        volumeMicroL = row.volumeMicroL,
                        packCount = row.packCount,
                        isPerKg = row.isPerKg,
                    ),
                    unitPriceCents = row.unitPriceCents,
                    recordedAtEpochMs = row.createdAt,
                )
            }

            // Arroz 5kg cross-brand: Tio João R$ 24,90 -> Camil R$ 27,90 (+12,0%)
            val arrozCmp = ProductPriceHistoryMatcher.compare(
                current = arrozAtual,
                currentPriceCents = 2_790L,
                currentTimestampMs = day2,
                history = history,
                window = PriceComparisonWindow.LAST_PURCHASE,
            )
            assertEquals(PriceComparisonStatus.COMPARED, arrozCmp.status)
            assertEquals(PriceTrend.HIGHER, arrozCmp.trend)
            assertTrue(arrozCmp.brandChanged)
            assertEquals(300L, arrozCmp.deltaCents)

            // Leite Integral 1L == 1000ml cross-brand: Piracanjuba R$ 5,49 -> Italac R$ 4,89 (-10,9%)
            val leiteCmp = ProductPriceHistoryMatcher.compare(
                current = leiteAtual,
                currentPriceCents = 489L,
                currentTimestampMs = day2,
                history = history,
                window = PriceComparisonWindow.LAST_PURCHASE,
            )
            assertEquals(PriceComparisonStatus.COMPARED, leiteCmp.status)
            assertEquals(PriceTrend.LOWER, leiteCmp.trend)
            assertTrue(leiteCmp.brandChanged)
            assertEquals(-60L, leiteCmp.deltaCents)

            // Dipirona 500mg vs 1g must NOT match!
            val dipironaCmp = ProductPriceHistoryMatcher.compare(
                current = dipirona1g,
                currentPriceCents = 1_490L,
                currentTimestampMs = day2,
                history = history,
                window = PriceComparisonWindow.LAST_PURCHASE,
            )
            assertEquals(PriceComparisonStatus.NO_HISTORY, dipironaCmp.status)

            // 4. Verify Consultor answers & hideBalances privacy masking.
            val catMap = db.categoryDao().listAll().associateBy { it.id }
            val allTxs = db.transactionDao().listAll()
            val summaryItems = allTxs.map { tx ->
                TransactionSummaryItem(
                    id = tx.id,
                    amountCents = tx.amountCents,
                    direction = TransactionDirection.valueOf(tx.direction),
                    categoryId = tx.categoryId,
                    categoryName = catMap[tx.categoryId]?.name ?: "Outros",
                    occurredAtEpochMs = tx.occurredAtEpochMs,
                    counterpartyRaw = tx.counterpartyRaw,
                    counterpartyNorm = tx.counterpartyNorm,
                )
            }
            val snapshot = FinancialSnapshot(
                yearMonth = "2026-12",
                totalIncomeCents = 550_000L,
                totalExpenseCents = 58_790L,
                daysElapsedInMonth = 22,
                totalDaysInMonth = 31,
                budgets = listOf(
                    CategoryBudgetSnapshot(
                        categoryId = DefaultPfCategories.ALIMENTACAO.id,
                        categoryName = "Alimentação",
                        yearMonth = "2026-12",
                        limitCents = 40_000L,
                        spentCents = 31_400L,
                    ),
                ),
                recentTransactions = summaryItems,
            )
            val unmaskedDigitsRegex = Regex("R\\$\\s*\\d")
            val balanceAnswer = ruleEngine.answerQuery(LocalQueryIntent.MonthBalance, snapshot)
            assertEquals("Saldo de Dezembro 2026", balanceAnswer.title)
            assertEquals(QueryAnswer.DEFAULT_FOOTER, balanceAnswer.footerNote)
            assertFalse(unmaskedDigitsRegex.containsMatchIn(PtBrNormalizer.maskMonetaryAmountsInText(balanceAnswer.bodyText)))

            val topExpenses = ruleEngine.answerQuery(LocalQueryIntent.TopExpenseCategories(3), snapshot)
            assertEquals("Maiores despesas em Dezembro 2026", topExpenses.title)
            assertFalse(unmaskedDigitsRegex.containsMatchIn(PtBrNormalizer.maskMonetaryAmountsInText(topExpenses.bodyText)))

            val insights = ruleEngine.evaluateInsights(snapshot)
            assertTrue(insights.isNotEmpty())
            insights.forEach { card ->
                assertFalse(
                    "Insight message must mask all R$ amounts: ${card.message}",
                    unmaskedDigitsRegex.containsMatchIn(PtBrNormalizer.maskMonetaryAmountsInText(card.message)),
                )
            }

            // 5. Verify CRUD edit & delete round-trip.
            val targetTxId = insertedIds.last()
            db.transactionDao().updateDetails(
                id = targetTxId,
                accountId = JotaInitialSeeder.DEFAULT_ACCOUNT_ID,
                amountCents = 17_500L,
                direction = TransactionDirection.EXPENSE.name,
                occurredAtEpochMs = baseTime + 86_400_000L,
                counterpartyRaw = "CONTA ENERGIA REVISADA",
                counterpartyNorm = "conta energia revisada",
                categoryId = DefaultPfCategories.MORADIA.id,
                subcategoryId = null,
                notes = "Valor ajustado",
                explanationJson = null,
                updatedAt = baseTime + 86_400_000L,
            )
            assertEquals(17_500L, db.transactionDao().getById(targetTxId)?.amountCents)
            db.transactionDao().deleteById(targetTxId)
            assertNull(db.transactionDao().getById(targetTxId))
            assertTrue(db.transactionSourceDao().listForTransaction(targetTxId).isEmpty())

            db.budgetDao().deleteById(transportBudgetId)
            assertEquals(1, db.budgetDao().listByMonth("2026-12").size)

            db.goalDao().updateDetails(goalId, "Reserva Viagem", 1_200_000L, "ACTIVE", baseTime + 1_000L)
            assertEquals("Reserva Viagem", db.goalDao().getById(goalId)?.name)
            db.goalDao().deleteById(goalId)
            assertNull(db.goalDao().getById(goalId))
        } finally {
            db.close()
        }
    }

    companion object {
        private const val TEST_DB_NAME = "ftl-populated-e2e.db"
    }
}
