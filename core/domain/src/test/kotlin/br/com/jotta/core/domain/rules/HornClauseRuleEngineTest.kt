package br.com.jotta.core.domain.rules

import br.com.jotta.core.domain.catalog.DefaultPfCategories
import br.com.jotta.core.domain.model.CategoryBudgetSnapshot
import br.com.jotta.core.domain.model.ClassificationInput
import br.com.jotta.core.domain.model.FinancialSnapshot
import br.com.jotta.core.domain.model.LocalQueryIntent
import br.com.jotta.core.domain.model.MerchantRule
import br.com.jotta.core.domain.model.RuleMatchType
import br.com.jotta.core.domain.model.RuleSource
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionSummaryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HornClauseRuleEngineTest {
    private val declarative = DeclarativeKotlinRuleEngine()
    private val horn = HornClauseRuleEngine()

    @Test
    fun `matches exact parity with DeclarativeKotlinRuleEngine across canonical PF inputs`() {
        val samples = listOf(
            ClassificationInput("UBER TRIP", "uber trip", TransactionDirection.EXPENSE, 2_500L),
            ClassificationInput("IFOOD PEDIDO", "ifood pedido", TransactionDirection.EXPENSE, 6_500L),
            ClassificationInput("DROGARIA SAO PAULO", "drogaria sao paulo", TransactionDirection.EXPENSE, 8_490L),
            ClassificationInput("SALARIO EMPRESA", "salario empresa", TransactionDirection.INCOME, 550_000L),
            ClassificationInput("ESTORNO UBER", "estorno uber", TransactionDirection.INCOME, 2_000L),
            ClassificationInput("ENTRE MINHAS CONTAS", "entre minhas contas", TransactionDirection.TRANSFER, 50_000L),
            ClassificationInput("NETFLIX", "netflix", TransactionDirection.EXPENSE, 5_590L),
            ClassificationInput("TOK&STOK", "tok stok", TransactionDirection.EXPENSE, 15_000L),
            ClassificationInput("CONTA ENERGIA ENEL", "conta energia enel", TransactionDirection.EXPENSE, 18_000L),
            ClassificationInput("LOJA DESCONHECIDA XYZ", "loja desconhecida xyz", TransactionDirection.EXPENSE, 4_200L),
        )
        for (input in samples) {
            val expected = declarative.classify(input)
            val actual = horn.classify(input)
            assertEquals("Category mismatch for ${input.counterpartyRaw}", expected.categoryId, actual.categoryId)
            assertEquals("Subcategory mismatch for ${input.counterpartyRaw}", expected.subcategoryId, actual.subcategoryId)
            assertEquals("Confidence mismatch for ${input.counterpartyRaw}", expected.confidenceMilli, actual.confidenceMilli)
            assertEquals("Source mismatch for ${input.counterpartyRaw}", expected.explanation.source, actual.explanation.source)
        }
    }

    @Test
    fun `respects MANUAL over USER over LEARNED over SYSTEM precedence`() {
        val userRule = MerchantRule("u1", "uber", RuleMatchType.CONTAINS, DefaultPfCategories.SERVICOS.id, null, RuleSource.USER, priority = 10)
        val learnedRule = MerchantRule("l1", "uber", RuleMatchType.CONTAINS, DefaultPfCategories.LAZER.id, null, RuleSource.LEARNED, hitCount = 4)
        val ctx = RuleContext(rules = listOf(learnedRule, userRule))

        val manual = horn.classify(
            ClassificationInput("UBER", "uber", TransactionDirection.EXPENSE, 2_000L, manualCategoryId = DefaultPfCategories.EDUCACAO.id),
            ctx,
        )
        assertEquals(DefaultPfCategories.EDUCACAO.id, manual.categoryId)
        assertEquals(RuleSource.MANUAL_OVERRIDE, manual.explanation.source)

        val user = horn.classify(ClassificationInput("UBER", "uber", TransactionDirection.EXPENSE, 2_000L), ctx)
        assertEquals(DefaultPfCategories.SERVICOS.id, user.categoryId)
        assertEquals(RuleSource.USER, user.explanation.source)

        val learned = horn.classify(
            ClassificationInput("UBER", "uber", TransactionDirection.EXPENSE, 2_000L),
            RuleContext(rules = listOf(learnedRule)),
        )
        assertEquals(DefaultPfCategories.LAZER.id, learned.categoryId)
        assertEquals(RuleSource.LEARNED, learned.explanation.source)
    }

    @Test
    fun `evaluates custom multi-predicate Horn clause with amount threshold`() {
        val customEngine = HornClauseRuleEngine(
            customClauses = listOf(
                HornClause(
                    id = "hc_mensalidade_academia",
                    categoryId = DefaultPfCategories.SAUDE.id,
                    subcategoryId = DefaultPfCategories.SAUDE_CONSULTA.id,
                    body = listOf(
                        BodyPredicate.HasDirection(TransactionDirection.EXPENSE),
                        BodyPredicate.ContainsTerm("academia"),
                        BodyPredicate.AmountAtLeast(5_000L),
                    ),
                    source = RuleSource.USER,
                    priority = 200,
                    reasonLabel = "Mensalidade de academia",
                ),
            ),
        )

        val monthly = customEngine.classify(ClassificationInput("ACADEMIA FIT", "academia fit", TransactionDirection.EXPENSE, 9_900L))
        assertEquals(DefaultPfCategories.SAUDE.id, monthly.categoryId)
        assertEquals("hc_mensalidade_academia", monthly.explanation.ruleId)

        // Small purchase under R$ 50,00 must NOT fire the custom clause.
        val snack = customEngine.classify(ClassificationInput("ACADEMIA FIT GARRAFA", "academia fit garrafa", TransactionDirection.EXPENSE, 600L))
        assertEquals(RuleSource.FALLBACK, snack.explanation.source)
    }

    @Test
    fun `supports AmountAtMost predicate for micro-expenses`() {
        val customEngine = HornClauseRuleEngine(
            customClauses = listOf(
                HornClause(
                    id = "hc_cafe_rapido",
                    categoryId = DefaultPfCategories.ALIMENTACAO.id,
                    subcategoryId = DefaultPfCategories.ALIMENTACAO_PADARIA.id,
                    body = listOf(
                        BodyPredicate.ContainsTerm("banca"),
                        BodyPredicate.AmountAtMost(1_500L),
                    ),
                    source = RuleSource.USER,
                    priority = 50,
                ),
            ),
        )
        assertEquals(
            DefaultPfCategories.ALIMENTACAO.id,
            customEngine.classify(ClassificationInput("BANCA CENTRAL", "banca central", TransactionDirection.EXPENSE, 1_200L)).categoryId,
        )
        assertEquals(
            RuleSource.FALLBACK,
            customEngine.classify(ClassificationInput("BANCA CENTRAL", "banca central", TransactionDirection.EXPENSE, 8_000L)).explanation.source,
        )
    }

    @Test
    fun `empty body Horn clause never proves true`() {
        val clause = HornClause(
            id = "empty",
            categoryId = DefaultPfCategories.LAZER.id,
            body = emptyList(),
            source = RuleSource.USER,
        )
        val engine = HornClauseRuleEngine(customClauses = listOf(clause))
        assertEquals(
            RuleSource.FALLBACK,
            engine.classify(ClassificationInput("TESTE QUALQUER", "teste qualquer", TransactionDirection.EXPENSE, 1_000L)).explanation.source,
        )
    }

    @Test
    fun `exact normalized rule produces 1000 milli confidence for USER source`() {
        val exactRule = MerchantRule("ex1", "mercado bairro", RuleMatchType.EXACT_NORM, DefaultPfCategories.ALIMENTACAO.id, null, RuleSource.USER)
        val result = horn.classify(
            ClassificationInput("Mercado Bairro", "mercado bairro", TransactionDirection.EXPENSE, 4_000L),
            RuleContext(rules = listOf(exactRule)),
        )
        assertEquals(1_000, result.confidenceMilli)
        assertEquals("mercado bairro", result.explanation.matchedToken)
    }

    @Test
    fun `exact normalized rule does not match partial text`() {
        val exactRule = MerchantRule("ex2", "mercado", RuleMatchType.EXACT_NORM, DefaultPfCategories.LAZER.id, null, RuleSource.USER)
        val result = horn.classify(
            ClassificationInput("Mercado Bairro", "mercado bairro", TransactionDirection.EXPENSE, 4_000L),
            RuleContext(rules = listOf(exactRule)),
        )
        assertEquals(DefaultPfCategories.ALIMENTACAO.id, result.categoryId)
        assertEquals(RuleSource.SYSTEM, result.explanation.source)
    }

    @Test
    fun `handles income and transfer fallbacks identically`() {
        assertEquals(
            DefaultPfCategories.RENDA_EXTRA.id,
            horn.classify(ClassificationInput("ORIGEM DESCONHECIDA", "origem desconhecida", TransactionDirection.INCOME, 1_000L)).categoryId,
        )
        assertEquals(
            DefaultPfCategories.TRANSFERENCIAS.id,
            horn.classify(ClassificationInput("ORIGEM DESCONHECIDA", "origem desconhecida", TransactionDirection.TRANSFER, 1_000L)).categoryId,
        )
    }

    @Test
    fun `searches normalized notes when counterparty alone does not match`() {
        val result = horn.classify(
            ClassificationInput("PIX JOAO", "pix joao", TransactionDirection.EXPENSE, 5_000L, notes = "Pagamento farmacia"),
        )
        assertEquals(DefaultPfCategories.SAUDE.id, result.categoryId)
        assertEquals(DefaultPfCategories.SAUDE_FARMACIA.id, result.subcategoryId)
    }

    @Test
    fun `ignores invalid regex rules safely without crashing`() {
        val badRegexRule = MerchantRule("bad", "[unclosed", RuleMatchType.REGEX, DefaultPfCategories.LAZER.id, null, RuleSource.USER)
        val result = horn.classify(
            ClassificationInput("LOJA NOVA", "loja nova", TransactionDirection.EXPENSE, 1_000L),
            RuleContext(rules = listOf(badRegexRule)),
        )
        assertEquals(RuleSource.FALLBACK, result.explanation.source)
    }

    @Test
    fun `evaluateInsights achieves 100 percent parity with DeclarativeKotlinRuleEngine`() {
        val snapshot = FinancialSnapshot(
            yearMonth = "2026-12",
            totalIncomeCents = 400_000L,
            totalExpenseCents = 200_000L,
            daysElapsedInMonth = 15,
            totalDaysInMonth = 30,
            openDuplicatesCount = 1,
            budgets = listOf(
                CategoryBudgetSnapshot(DefaultPfCategories.ALIMENTACAO.id, "Alimentação", "2026-12", 100_000L, 90_000L),
            ),
        )
        assertEquals(declarative.evaluateInsights(snapshot), horn.evaluateInsights(snapshot))
    }

    @Test
    fun `answerQuery achieves 100 percent parity with DeclarativeKotlinRuleEngine`() {
        val snapshot = FinancialSnapshot(
            yearMonth = "2026-12",
            totalIncomeCents = 400_000L,
            totalExpenseCents = 150_000L,
            recentTransactions = listOf(
                TransactionSummaryItem(
                    id = "tx-1",
                    amountCents = 150_000L,
                    direction = TransactionDirection.EXPENSE,
                    categoryId = DefaultPfCategories.ALIMENTACAO.id,
                    categoryName = "Alimentação",
                    occurredAtEpochMs = 1_766_300_000_000L,
                    counterpartyRaw = "MERCADO",
                    counterpartyNorm = "mercado",
                ),
            ),
        )
        val balance = horn.answerQuery(LocalQueryIntent.MonthBalance, snapshot)
        assertNotNull(balance)
        assertEquals(declarative.answerQuery(LocalQueryIntent.MonthBalance, snapshot), balance)
        assertEquals(
            declarative.answerQuery(LocalQueryIntent.TopExpenseCategories(3), snapshot),
            horn.answerQuery(LocalQueryIntent.TopExpenseCategories(3), snapshot),
        )
        assertTrue(balance.title.contains("Dezembro 2026"))
    }
}
