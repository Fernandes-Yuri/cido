package br.com.cido.core.domain.assistant

import br.com.cido.core.domain.normalize.PtBrNormalizer
import kotlin.math.abs

sealed interface AssistantReply {
    val message: String
    val updatedContext: AssistantConversationContext
    val suggestions: List<String>

    data class Answer(
        val title: String,
        val headlineCents: Long?,
        override val message: String,
        override val updatedContext: AssistantConversationContext,
        override val suggestions: List<String> = emptyList(),
        val footer: String = DEFAULT_FOOTER,
    ) : AssistantReply

    data class ClarificationNeeded(
        override val message: String,
        val options: List<String>,
        override val updatedContext: AssistantConversationContext,
    ) : AssistantReply {
        override val suggestions: List<String> get() = options
    }

    data class MissingData(
        override val message: String,
        override val updatedContext: AssistantConversationContext,
        override val suggestions: List<String> = emptyList(),
    ) : AssistantReply

    data class OutOfScope(
        override val message: String,
        override val updatedContext: AssistantConversationContext,
        override val suggestions: List<String> = listOf("Saldo do mês", "Maiores gastos", "Limites", "IRPF"),
    ) : AssistantReply

    companion object {
        const val DEFAULT_FOOTER = "Respondido 100% offline no seu aparelho."
    }
}

/**
 * Fully offline, deterministic PT-BR conversational financial assistant backed by
 * [UnifiedFinancialQueryService]. Zero LLM required.
 */
object LocalFinancialAssistant {
    fun respond(
        userQuery: String,
        universe: AssistantDataUniverse,
        context: AssistantConversationContext = AssistantConversationContext(),
    ): AssistantReply {
        val parsed = PtBrAssistantNlu.parse(userQuery, universe, context)
        return when (parsed) {
            is AssistantParseResult.OutOfScope -> AssistantReply.OutOfScope(
                message = "Ainda não consigo responder isso por aqui. Posso consultar saldo, gastos por categoria ou loja, limites, metas e deduções de IRPF.",
                updatedContext = context.copy(pendingClarificationTerm = null),
            )

            is AssistantParseResult.Ambiguous -> {
                val options = listOf(
                    "Categoria ${parsed.categoryName}",
                    "Estabelecimento ${parsed.rawTerm}",
                )
                AssistantReply.ClarificationNeeded(
                    message = "“${parsed.rawTerm}” pode indicar a categoria ${parsed.categoryName} ou estabelecimentos como ${parsed.merchantExamples.joinToString(", ")}. Qual você prefere consultar?",
                    options = options,
                    updatedContext = context.copy(
                        lastIntent = AssistantIntentKind.CATEGORY_SPEND,
                        lastYearMonth = parsed.yearMonth,
                        lastCategoryId = parsed.categoryId,
                        lastCategoryName = parsed.categoryName,
                        pendingClarificationTerm = parsed.rawTerm,
                    ),
                )
            }

            is AssistantParseResult.Resolved -> answerResolved(parsed, universe, context)
        }
    }

    private fun answerResolved(
        parsed: AssistantParseResult.Resolved,
        universe: AssistantDataUniverse,
        context: AssistantConversationContext,
    ): AssistantReply {
        val monthLabel = PtBrNormalizer.formatYearMonthPtBr(parsed.yearMonth.toString())
        val baseContext = context.copy(
            lastIntent = parsed.intent,
            lastYearMonth = parsed.yearMonth,
            lastCategoryId = parsed.categoryId,
            lastCategoryName = parsed.categoryName,
            lastMerchantTerm = parsed.merchantTerm,
            lastTaxKind = parsed.taxKind,
            lastTaxYear = parsed.taxYear,
            pendingClarificationTerm = null,
        )

        return when (parsed.intent) {
            AssistantIntentKind.MONTH_BALANCE -> {
                val summary = UnifiedFinancialQueryService.monthBalance(universe, parsed.yearMonth)
                if (summary.transactionCount == 0) {
                    AssistantReply.MissingData(
                        message = "Não encontrei lançamentos confirmados em $monthLabel.",
                        updatedContext = baseContext,
                        suggestions = listOf("E no mês passado?", "Saldo livre real"),
                    )
                } else {
                    AssistantReply.Answer(
                        title = "Saldo de $monthLabel",
                        headlineCents = summary.netBalanceCents,
                        message = "Entradas: ${PtBrNormalizer.formatMoneyCents(summary.incomeCents)} · Saídas: ${PtBrNormalizer.formatMoneyCents(summary.expenseCents)}.",
                        updatedContext = baseContext,
                        suggestions = listOf("E no mês passado?", "Maiores gastos", "Saldo livre real"),
                    )
                }
            }

            AssistantIntentKind.FREE_BALANCE -> {
                val summary = UnifiedFinancialQueryService.monthBalance(universe, parsed.yearMonth)
                AssistantReply.Answer(
                    title = "Saldo livre real ($monthLabel)",
                    headlineCents = summary.freeBalanceCents,
                    message = "Saldo do mês ${PtBrNormalizer.formatMoneyCents(summary.netBalanceCents)} menos contas fixas (${PtBrNormalizer.formatMoneyCents(universe.pendingRecurringCents)}) e parcelas abertas (${PtBrNormalizer.formatMoneyCents(universe.pendingInstallmentsCents)}).",
                    updatedContext = baseContext,
                    suggestions = listOf("Como estão meus limites?", "Maiores gastos"),
                )
            }

            AssistantIntentKind.INCOME_SUMMARY -> {
                val summary = UnifiedFinancialQueryService.monthBalance(universe, parsed.yearMonth)
                if (summary.incomeCents == 0L) {
                    AssistantReply.MissingData(
                        message = "Nenhuma receita confirmada registrada em $monthLabel.",
                        updatedContext = baseContext,
                        suggestions = listOf("E no mês passado?", "Saldo do mês"),
                    )
                } else {
                    AssistantReply.Answer(
                        title = "Receitas de $monthLabel",
                        headlineCents = summary.incomeCents,
                        message = "Total de entradas confirmadas no período.",
                        updatedContext = baseContext,
                        suggestions = listOf("E no mês passado?", "Total de gastos"),
                    )
                }
            }

            AssistantIntentKind.EXPENSE_SUMMARY -> {
                val summary = UnifiedFinancialQueryService.monthBalance(universe, parsed.yearMonth)
                if (summary.expenseCents == 0L) {
                    AssistantReply.MissingData(
                        message = "Nenhuma despesa confirmada registrada em $monthLabel.",
                        updatedContext = baseContext,
                        suggestions = listOf("E no mês passado?", "Saldo do mês"),
                    )
                } else {
                    AssistantReply.Answer(
                        title = "Despesas de $monthLabel",
                        headlineCents = summary.expenseCents,
                        message = "Total de saídas confirmadas no período.",
                        updatedContext = baseContext,
                        suggestions = listOf("Maiores gastos", "E no mês passado?"),
                    )
                }
            }

            AssistantIntentKind.CATEGORY_SPEND -> {
                val catId = parsed.categoryId ?: return AssistantReply.MissingData("Categoria não encontrada.", baseContext)
                val catName = parsed.categoryName ?: "Categoria"
                val result = UnifiedFinancialQueryService.spendByCategoryOrSubcategory(universe, parsed.yearMonth, catId)
                if (result.transactionCount == 0) {
                    AssistantReply.MissingData(
                        message = "Sem gastos confirmados em $catName em $monthLabel.",
                        updatedContext = baseContext,
                        suggestions = listOf("E no mês passado?", "Maiores gastos"),
                    )
                } else {
                    AssistantReply.Answer(
                        title = "$catName · $monthLabel",
                        headlineCents = result.totalCents,
                        message = "${result.transactionCount} lançamento(s) confirmado(s) em $catName.",
                        updatedContext = baseContext,
                        suggestions = listOf("E no mês passado?", "Maiores gastos"),
                    )
                }
            }

            AssistantIntentKind.MERCHANT_SPEND -> {
                val term = parsed.merchantTerm ?: return AssistantReply.MissingData("Estabelecimento não identificado.", baseContext)
                val result = UnifiedFinancialQueryService.spendByMerchantTerm(universe, parsed.yearMonth, term)
                if (result.transactionCount == 0) {
                    AssistantReply.MissingData(
                        message = "Nenhum gasto encontrado para “$term” em $monthLabel.",
                        updatedContext = baseContext,
                        suggestions = listOf("E no mês passado?", "Total de gastos"),
                    )
                } else {
                    AssistantReply.Answer(
                        title = "Gastos em “$term” · $monthLabel",
                        headlineCents = result.totalCents,
                        message = "${result.transactionCount} lançamento(s) encontrado(s).",
                        updatedContext = baseContext,
                        suggestions = listOf("E no mês passado?"),
                    )
                }
            }

            AssistantIntentKind.TOP_CATEGORIES -> {
                val top = UnifiedFinancialQueryService.topExpenseCategories(universe, parsed.yearMonth, limit = 3)
                if (top.isEmpty()) {
                    AssistantReply.MissingData(
                        message = "Sem despesas confirmadas em $monthLabel para ranquear categorias.",
                        updatedContext = baseContext,
                    )
                } else {
                    val text = top.mapIndexed { idx, (name, cents) ->
                        "${idx + 1}. $name: ${PtBrNormalizer.formatMoneyCents(cents)}"
                    }.joinToString("\n")
                    AssistantReply.Answer(
                        title = "Maiores gastos · $monthLabel",
                        headlineCents = top.first().second,
                        message = text,
                        updatedContext = baseContext,
                        suggestions = listOf("E no mês passado?", "Como estão meus limites?"),
                    )
                }
            }

            AssistantIntentKind.COMPARE_PREVIOUS_MONTH -> {
                val curr = UnifiedFinancialQueryService.monthBalance(universe, parsed.yearMonth)
                val prevMonth = parsed.yearMonth.minusMonths(1)
                val prev = UnifiedFinancialQueryService.monthBalance(universe, prevMonth)
                val diff = curr.expenseCents - prev.expenseCents
                val verb = when {
                    diff > 0L -> "a mais"
                    diff < 0L -> "a menos"
                    else -> "iguais"
                }
                AssistantReply.Answer(
                    title = "Comparativo de despesas",
                    headlineCents = abs(diff),
                    message = "$monthLabel (${PtBrNormalizer.formatMoneyCents(curr.expenseCents)}) vs. ${PtBrNormalizer.formatYearMonthPtBr(prevMonth.toString())} (${PtBrNormalizer.formatMoneyCents(prev.expenseCents)}): $verb.",
                    updatedContext = baseContext,
                    suggestions = listOf("Maiores gastos", "Saldo do mês"),
                )
            }

            AssistantIntentKind.BUDGET_STATUS -> {
                if (universe.budgets.isEmpty()) {
                    AssistantReply.MissingData(
                        message = "Nenhum limite mensal configurado para $monthLabel.",
                        updatedContext = baseContext,
                        suggestions = listOf("Saldo do mês", "Maiores gastos"),
                    )
                } else {
                    val lines = universe.budgets.joinToString("\n") { b ->
                        "• ${b.categoryName}: ${PtBrNormalizer.formatMoneyCents(b.spentCents)} de ${PtBrNormalizer.formatMoneyCents(b.limitCents)} (${b.usagePercent}%)"
                    }
                    AssistantReply.Answer(
                        title = "Limites do mês",
                        headlineCents = universe.budgets.sumOf { it.spentCents },
                        message = lines,
                        updatedContext = baseContext,
                        suggestions = listOf("Saldo livre real", "Maiores gastos"),
                    )
                }
            }

            AssistantIntentKind.GOALS_SUMMARY -> {
                if (universe.goals.isEmpty()) {
                    AssistantReply.MissingData(
                        message = "Você ainda não cadastrou metas ativas.",
                        updatedContext = baseContext,
                    )
                } else {
                    val totalSaved = universe.goals.sumOf { it.currentCents }
                    val totalTarget = universe.goals.sumOf { it.targetCents }
                    val lines = universe.goals.joinToString("\n") { g ->
                        "• ${g.name}: ${PtBrNormalizer.formatMoneyCents(g.currentCents)} / ${PtBrNormalizer.formatMoneyCents(g.targetCents)}"
                    }
                    AssistantReply.Answer(
                        title = "Metas ativas (${PtBrNormalizer.formatMoneyCents(totalTarget)})",
                        headlineCents = totalSaved,
                        message = lines,
                        updatedContext = baseContext,
                    )
                }
            }

            AssistantIntentKind.TAX_DEDUCTIONS -> {
                val year = parsed.taxYear ?: parsed.yearMonth.year
                val result = UnifiedFinancialQueryService.annualDeductibles(universe, year, parsed.taxKind)
                val label = parsed.taxKind?.labelPtBr ?: "Todas as deduções"
                if (result.transactionCount == 0) {
                    AssistantReply.MissingData(
                        message = "Nenhuma despesa dedutível ($label) registrada em $year.",
                        updatedContext = baseContext,
                    )
                } else {
                    AssistantReply.Answer(
                        title = "IRPF $year · $label",
                        headlineCents = result.totalCents,
                        message = "${result.transactionCount} lançamento(s) marcado(s) como dedutível(is) em $year.",
                        updatedContext = baseContext,
                    )
                }
            }
        }
    }
}
