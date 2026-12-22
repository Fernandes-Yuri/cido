package br.com.jotta.core.domain.rules

import br.com.jotta.core.domain.catalog.DefaultPfCategories
import br.com.jotta.core.domain.model.CategoryBudgetSnapshot
import br.com.jotta.core.domain.model.ClassificationInput
import br.com.jotta.core.domain.model.FinancialSnapshot
import br.com.jotta.core.domain.model.InsightSeverity
import br.com.jotta.core.domain.model.LocalQueryIntent
import br.com.jotta.core.domain.model.MerchantRule
import br.com.jotta.core.domain.model.QueryAnswer
import br.com.jotta.core.domain.model.RuleMatchType
import br.com.jotta.core.domain.model.RuleSource
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionSummaryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeclarativeKotlinRuleEngineTest {
    private val engine = DeclarativeKotlinRuleEngine()

    @Test
    fun `default PF taxonomy has exactly 12 top-level categories`() {
        assertEquals(12, DefaultPfCategories.topLevel().size)
    }

    @Test
    fun `precedence respects MANUAL over USER over LEARNED over SYSTEM`() {
        val userRule = MerchantRule(
            id = "u1",
            pattern = "uber",
            matchType = RuleMatchType.CONTAINS,
            categoryId = DefaultPfCategories.SERVICOS.id,
            subcategoryId = null,
            source = RuleSource.USER,
            priority = 10,
        )
        val learnedRule = MerchantRule(
            id = "l1",
            pattern = "uber",
            matchType = RuleMatchType.CONTAINS,
            categoryId = DefaultPfCategories.LAZER.id,
            subcategoryId = null,
            source = RuleSource.LEARNED,
            hitCount = 5,
        )

        val manualResult = engine.classify(
            ClassificationInput(
                counterpartyRaw = "UBER TRIP",
                counterpartyNorm = "uber trip",
                direction = TransactionDirection.EXPENSE,
                amountCents = 2_500L,
                manualCategoryId = DefaultPfCategories.EDUCACAO.id,
            ),
            RuleContext(rules = listOf(userRule, learnedRule)),
        )
        assertEquals(DefaultPfCategories.EDUCACAO.id, manualResult.categoryId)
        assertEquals(RuleSource.MANUAL_OVERRIDE, manualResult.explanation.source)

        val userResult = engine.classify(
            ClassificationInput("UBER TRIP", "uber trip", TransactionDirection.EXPENSE, 2_500L),
            RuleContext(rules = listOf(learnedRule, userRule)),
        )
        assertEquals(DefaultPfCategories.SERVICOS.id, userResult.categoryId)
        assertEquals(RuleSource.USER, userResult.explanation.source)
        assertEquals("u1", userResult.explanation.ruleId)

        val learnedResult = engine.classify(
            ClassificationInput("UBER TRIP", "uber trip", TransactionDirection.EXPENSE, 2_500L),
            RuleContext(rules = listOf(learnedRule)),
        )
        assertEquals(DefaultPfCategories.LAZER.id, learnedResult.categoryId)
        assertEquals(RuleSource.LEARNED, learnedResult.explanation.source)

        val systemResult = engine.classify(
            ClassificationInput("UBER TRIP", "uber trip", TransactionDirection.EXPENSE, 2_500L),
            RuleContext(),
        )
        assertEquals(DefaultPfCategories.TRANSPORTE.id, systemResult.categoryId)
        assertEquals(DefaultPfCategories.TRANSPORTE_APP.id, systemResult.subcategoryId)
        assertEquals(RuleSource.SYSTEM, systemResult.explanation.source)
    }

    @Test
    fun `system rules isolate EXPENSE from INCOME and handle normalized ampersand stores`() {
        val refund = engine.classify(
            ClassificationInput("ESTORNO UBER", "estorno uber", TransactionDirection.INCOME, 2_000L),
        )
        assertEquals(DefaultPfCategories.RENDA_EXTRA.id, refund.categoryId)
        assertEquals(DefaultPfCategories.RENDA_REEMBOLSO.id, refund.subcategoryId)

        val tokStok = engine.classify(
            ClassificationInput("TOK&STOK S.A.", "tok stok", TransactionDirection.EXPENSE, 15_000L),
        )
        assertEquals(DefaultPfCategories.COMPRAS.id, tokStok.categoryId)
        assertEquals(DefaultPfCategories.COMPRAS_CASA.id, tokStok.subcategoryId)

        val fallback = engine.classify(
            ClassificationInput("LOJA DESCONHECIDA XYZ", "loja desconhecida xyz", TransactionDirection.EXPENSE, 4_200L),
        )
        assertEquals(DefaultPfCategories.OUTROS.id, fallback.categoryId)
        assertEquals(RuleSource.FALLBACK, fallback.explanation.source)
        assertEquals(0, fallback.confidenceMilli)
    }

    @Test
    fun `evaluateInsights emits sober PT-BR alerts for duplicates budgets and projection`() {
        val snapshot = FinancialSnapshot(
            yearMonth = "2026-12",
            totalIncomeCents = 500_000L,
            totalExpenseCents = 250_000L,
            daysElapsedInMonth = 15,
            totalDaysInMonth = 30,
            openDuplicatesCount = 2,
            budgets = listOf(
                CategoryBudgetSnapshot(
                    categoryId = DefaultPfCategories.ALIMENTACAO.id,
                    categoryName = "Alimentação",
                    yearMonth = "2026-12",
                    limitCents = 100_000L,
                    spentCents = 85_000L,
                ),
                CategoryBudgetSnapshot(
                    categoryId = DefaultPfCategories.LAZER.id,
                    categoryName = "Lazer",
                    yearMonth = "2026-12",
                    limitCents = 30_000L,
                    spentCents = 35_000L,
                ),
            ),
        )

        val insights = engine.evaluateInsights(snapshot)
        assertTrue(insights.any { it.id.startsWith("insight_duplicates_") && it.severity == InsightSeverity.WARNING })
        assertTrue(insights.any { it.categoryId == DefaultPfCategories.ALIMENTACAO.id && it.percentage == 85 && it.message.contains("85%") })
        assertTrue(insights.any { it.categoryId == DefaultPfCategories.LAZER.id && it.severity == InsightSeverity.ALERT })
        assertTrue(insights.any { it.id.startsWith("insight_projection_") && it.amountCents == 500_000L })
    }

    @Test
    fun `answerQuery returns deterministic local answers with exact cents`() {
        val classified = engine.classify(
            ClassificationInput("IFOOD", "ifood", TransactionDirection.EXPENSE, 6_500L),
        )
        val snapshot = FinancialSnapshot(
            yearMonth = "2026-12",
            totalIncomeCents = 400_000L,
            totalExpenseCents = 150_000L,
            totalTransferCents = 50_000L,
            previousMonthExpenseByCategory = mapOf(DefaultPfCategories.ALIMENTACAO.id to 100_000L),
            recentTransactions = listOf(
                TransactionSummaryItem(
                    id = "tx-1",
                    amountCents = 6_500L,
                    direction = TransactionDirection.EXPENSE,
                    categoryId = classified.categoryId,
                    categoryName = "Alimentação",
                    subcategoryId = classified.subcategoryId,
                    occurredAtEpochMs = 1_766_300_000_000L,
                    counterpartyRaw = "IFOOD",
                    counterpartyNorm = "ifood",
                    explanation = classified.explanation,
                ),
                TransactionSummaryItem(
                    id = "tx-2",
                    amountCents = 13_500L,
                    direction = TransactionDirection.EXPENSE,
                    categoryId = DefaultPfCategories.ALIMENTACAO.id,
                    categoryName = "Alimentação",
                    occurredAtEpochMs = 1_766_310_000_000L,
                    counterpartyRaw = "CARREFOUR",
                    counterpartyNorm = "carrefour",
                ),
            ),
        )

        val balance = engine.answerQuery(LocalQueryIntent.MonthBalance, snapshot)
        assertEquals("Saldo de Dezembro 2026", balance.title)
        assertEquals(250_000L, balance.headlineValueCents)
        assertEquals("Calculado 100% offline no seu aparelho.", balance.footerNote)
        assertEquals(QueryAnswer.DEFAULT_FOOTER, balance.footerNote)

        val explain = engine.answerQuery(LocalQueryIntent.ExplainTransaction("tx-1"), snapshot)
        assertNotNull(explain.bodyText)
        assertTrue(explain.bodyText.contains("ifood"))

        val avg = engine.answerQuery(LocalQueryIntent.AverageCategorySpend(DefaultPfCategories.ALIMENTACAO.id), snapshot)
        assertEquals(10_000L, avg.headlineValueCents)

        val compare = engine.answerQuery(LocalQueryIntent.CompareWithPreviousMonth, snapshot)
        assertEquals(50_000L, compare.headlineValueCents)
        assertTrue(compare.bodyText.contains("50% acima"))
    }
}
