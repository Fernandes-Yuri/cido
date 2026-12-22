package br.com.jotta.core.domain.rules

import br.com.jotta.core.domain.catalog.DefaultPfCategories
import br.com.jotta.core.domain.model.ClassificationInput
import br.com.jotta.core.domain.model.ClassificationResult
import br.com.jotta.core.domain.model.FinancialSnapshot
import br.com.jotta.core.domain.model.InsightCard
import br.com.jotta.core.domain.model.InsightSeverity
import br.com.jotta.core.domain.model.LocalQueryIntent
import br.com.jotta.core.domain.model.MerchantRule
import br.com.jotta.core.domain.model.QueryAnswer
import br.com.jotta.core.domain.model.RuleExplanation
import br.com.jotta.core.domain.model.RuleMatchType
import br.com.jotta.core.domain.model.RuleSource
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.normalize.PtBrNormalizer

/**
 * Deterministic Kotlin implementation of [RuleEngine] (ADR-0003).
 *
 * Precedence order:
 * 1. Manual override on the transaction (`MANUAL_OVERRIDE`)
 * 2. Explicit user rules (`USER`)
 * 3. Learned associative memory rules (`LEARNED`)
 * 4. Built-in / provided system rules (`SYSTEM`)
 * 5. Fallback (`Outros`, confidence `0`)
 */
class DeclarativeKotlinRuleEngine(
    private val defaultSystemRules: List<MerchantRule> = DefaultSystemRules.ALL,
) : RuleEngine {

    private val compiledRegexCache = HashMap<String, Regex?>()

    override fun classify(input: ClassificationInput, context: RuleContext): ClassificationResult {
        // 1. Manual override
        val manualCategoryId = input.manualCategoryId
        if (!manualCategoryId.isNullOrBlank()) {
            return ClassificationResult(
                categoryId = manualCategoryId,
                subcategoryId = input.manualSubcategoryId,
                confidenceMilli = 1_000,
                explanation = RuleExplanation(
                    ruleId = null,
                    source = RuleSource.MANUAL_OVERRIDE,
                    matchedToken = null,
                    reasonText = "Categoria definida manualmente neste lançamento.",
                ),
            )
        }

        val normalizedTarget = buildSearchText(input)
        val combinedRules = if (context.rules.any { it.source == RuleSource.SYSTEM }) {
            context.rules
        } else {
            context.rules + defaultSystemRules
        }
        val enabledRules = combinedRules.filter { it.isEnabled }

        // 2. USER rules
        findBestMatch(
            rules = enabledRules.filter { it.source == RuleSource.USER }
                .sortedWith(compareByDescending<MerchantRule> { it.priority }.thenByDescending { it.hitCount }.thenByDescending { it.pattern.length }),
            normalizedTarget = normalizedTarget,
            counterpartyNorm = input.counterpartyNorm,
            direction = input.direction,
        )?.let { return it }

        // 3. LEARNED rules
        findBestMatch(
            rules = enabledRules.filter { it.source == RuleSource.LEARNED }
                .sortedWith(compareByDescending<MerchantRule> { it.hitCount }.thenByDescending { it.priority }.thenByDescending { it.pattern.length }),
            normalizedTarget = normalizedTarget,
            counterpartyNorm = input.counterpartyNorm,
            direction = input.direction,
        )?.let { return it }

        // 4. SYSTEM rules
        findBestMatch(
            rules = enabledRules.filter { it.source == RuleSource.SYSTEM }
                .sortedWith(compareByDescending<MerchantRule> { it.priority }.thenByDescending { it.pattern.length }),
            normalizedTarget = normalizedTarget,
            counterpartyNorm = input.counterpartyNorm,
            direction = input.direction,
        )?.let { return it }

        // 5. Fallback
        val fallbackCategoryId = when (input.direction) {
            TransactionDirection.INCOME -> DefaultPfCategories.RENDA_EXTRA.id
            TransactionDirection.TRANSFER -> DefaultPfCategories.TRANSFERENCIAS.id
            TransactionDirection.EXPENSE -> context.defaultFallbackCategoryId
        }
        val fallbackSubcategoryId = when (input.direction) {
            TransactionDirection.INCOME -> null
            TransactionDirection.TRANSFER -> DefaultPfCategories.TRANSFERENCIAS_CONTAS.id
            TransactionDirection.EXPENSE -> context.defaultFallbackSubcategoryId
        }
        return ClassificationResult(
            categoryId = fallbackCategoryId,
            subcategoryId = fallbackSubcategoryId,
            confidenceMilli = 0,
            explanation = RuleExplanation(
                ruleId = null,
                source = RuleSource.FALLBACK,
                matchedToken = null,
                reasonText = "Nenhuma regra correspondeu a \"${input.counterpartyRaw.ifBlank { "sem descrição" }}\".",
            ),
        )
    }

    private fun buildSearchText(input: ClassificationInput): String {
        val cp = input.counterpartyNorm.ifBlank { PtBrNormalizer.normalizeCounterparty(input.counterpartyRaw) }
        val notes = input.notes?.let(PtBrNormalizer::normalizeCounterparty).orEmpty()
        return listOf(cp, notes).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun findBestMatch(
        rules: List<MerchantRule>,
        normalizedTarget: String,
        counterpartyNorm: String,
        direction: TransactionDirection,
    ): ClassificationResult? {
        if (normalizedTarget.isBlank() && counterpartyNorm.isBlank()) return null
        val cpKey = counterpartyNorm.ifBlank { normalizedTarget }

        for (rule in rules) {
            if (rule.applicableDirection != null && rule.applicableDirection != direction) continue
            val matchedToken = matchRule(rule, normalizedTarget, cpKey) ?: continue
            val confidence = when (rule.source) {
                RuleSource.USER -> if (rule.matchType == RuleMatchType.EXACT_NORM) 1_000 else 950
                RuleSource.LEARNED -> (800 + (rule.hitCount.coerceAtMost(10) * 15)).coerceAtMost(950)
                RuleSource.SYSTEM -> if (rule.matchType == RuleMatchType.EXACT_NORM) 900 else 800
                RuleSource.MANUAL_OVERRIDE -> 1_000
                RuleSource.FALLBACK -> 0
            }
            val reasonText = when (rule.source) {
                RuleSource.USER -> "Regra criada por você: \"$matchedToken\"."
                RuleSource.LEARNED -> "Aprendida a partir de ${rule.hitCount} lançamentos semelhantes (\"$matchedToken\")."
                RuleSource.SYSTEM -> {
                    val label = rule.reasonLabel ?: "Regra padrão PF"
                    "$label (termo reconhecido: \"$matchedToken\")."
                }
                RuleSource.MANUAL_OVERRIDE -> "Categoria definida manualmente."
                RuleSource.FALLBACK -> "Classificação padrão."
            }
            return ClassificationResult(
                categoryId = rule.categoryId,
                subcategoryId = rule.subcategoryId,
                confidenceMilli = confidence,
                explanation = RuleExplanation(
                    ruleId = rule.id,
                    source = rule.source,
                    matchedToken = matchedToken,
                    reasonText = reasonText,
                ),
            )
        }
        return null
    }

    private fun matchRule(
        rule: MerchantRule,
        normalizedTarget: String,
        counterpartyNorm: String,
    ): String? {
        val normalizedPattern = if (rule.matchType == RuleMatchType.REGEX) {
            rule.pattern
        } else {
            PtBrNormalizer.normalizeCounterparty(rule.pattern)
        }
        if (normalizedPattern.isBlank()) return null

        return when (rule.matchType) {
            RuleMatchType.EXACT_NORM -> {
                if (counterpartyNorm == normalizedPattern) normalizedPattern else null
            }
            RuleMatchType.CONTAINS -> {
                if (normalizedTarget.contains(normalizedPattern)) normalizedPattern else null
            }
            RuleMatchType.REGEX -> {
                val regex = compiledRegexCache.getOrPut(normalizedPattern) {
                    runCatching { Regex(normalizedPattern, RegexOption.IGNORE_CASE) }.getOrNull()
                } ?: return null
                regex.find(normalizedTarget)?.value
            }
        }
    }

    override fun evaluateInsights(snapshot: FinancialSnapshot): List<InsightCard> {
        val cards = mutableListOf<InsightCard>()

        if (snapshot.openDuplicatesCount > 0) {
            val count = snapshot.openDuplicatesCount
            val message = if (count == 1) {
                "1 par de lançamentos parece igual. Revise antes de consolidar."
            } else {
                "$count lançamentos parecem iguais. Revise antes de consolidar."
            }
            cards.add(
                InsightCard(
                    id = "insight_duplicates_${snapshot.yearMonth}",
                    severity = InsightSeverity.WARNING,
                    title = "Revisar duplicatas",
                    message = message,
                    percentage = null,
                ),
            )
        }

        if (snapshot.pendingReviewCount > 0) {
            val count = snapshot.pendingReviewCount
            cards.add(
                InsightCard(
                    id = "insight_review_${snapshot.yearMonth}",
                    severity = InsightSeverity.WARNING,
                    title = "Lançamentos para revisar",
                    message = if (count == 1) {
                        "1 captura com baixa confiança aguarda sua confirmação."
                    } else {
                        "$count capturas com baixa confiança aguardam sua confirmação."
                    },
                ),
            )
        }

        // Budgets >= 100% and 80–99%
        snapshot.budgets
            .filter { it.limitCents > 0L }
            .sortedByDescending { it.usagePercent }
            .forEach { budget ->
                val pct = budget.usagePercent
                when {
                    pct >= budget.alertPercent -> {
                        val exceeded = (budget.spentCents - budget.limitCents).coerceAtLeast(0L)
                        cards.add(
                            InsightCard(
                                id = "insight_budget_alert_${budget.categoryId}",
                                severity = InsightSeverity.ALERT,
                                title = "${budget.categoryName} atingiu o limite",
                                message = if (exceeded > 0L) {
                                    "${budget.categoryName} está em $pct% do limite mensal (${PtBrNormalizer.formatMoneyCents(exceeded)} acima)."
                                } else {
                                    "${budget.categoryName} atingiu 100% do limite mensal."
                                },
                                categoryId = budget.categoryId,
                                amountCents = budget.spentCents,
                                percentage = pct,
                            ),
                        )
                    }
                    pct >= budget.warnPercent -> {
                        cards.add(
                            InsightCard(
                                id = "insight_budget_warn_${budget.categoryId}",
                                severity = InsightSeverity.WARNING,
                                title = "${budget.categoryName} perto do limite",
                                message = "${budget.categoryName} atingiu $pct% do limite mensal.",
                                categoryId = budget.categoryId,
                                amountCents = budget.spentCents,
                                percentage = pct,
                            ),
                        )
                    }
                }
            }

        // Linear month-end expense projection
        if (snapshot.daysElapsedInMonth >= 3 && snapshot.totalDaysInMonth > snapshot.daysElapsedInMonth && snapshot.totalExpenseCents > 0L) {
            val projectedExpenseCents = (snapshot.totalExpenseCents * snapshot.totalDaysInMonth.toLong()) / snapshot.daysElapsedInMonth.toLong()
            val projectedBalance = snapshot.totalIncomeCents - projectedExpenseCents
            val severity = if (snapshot.totalIncomeCents > 0L && projectedBalance < 0L) {
                InsightSeverity.WARNING
            } else {
                InsightSeverity.INFO
            }
            cards.add(
                InsightCard(
                    id = "insight_projection_${snapshot.yearMonth}",
                    severity = severity,
                    title = "Projeção de fechamento",
                    message = "No ritmo atual, as despesas podem fechar em ${PtBrNormalizer.formatMoneyCents(projectedExpenseCents)}.",
                    amountCents = projectedExpenseCents,
                ),
            )
        }

        // Category spend surges vs previous month (>= 20% and delta >= R$ 50,00)
        if (snapshot.previousMonthExpenseByCategory.isNotEmpty()) {
            val currentByCategory = snapshot.recentTransactions
                .filter { it.direction == TransactionDirection.EXPENSE }
                .groupBy { it.categoryId }
                .mapValues { (_, items) -> items.sumOf { it.amountCents } }

            for ((categoryId, previousCents) in snapshot.previousMonthExpenseByCategory) {
                val currentCents = currentByCategory[categoryId] ?: continue
                if (previousCents <= 0L) continue
                val delta = currentCents - previousCents
                val growthPct = ((delta * 100L) / previousCents).toInt()
                if (delta >= 5_000L && growthPct >= 20) {
                    val name = DefaultPfCategories.findById(categoryId)?.name
                        ?: snapshot.recentTransactions.firstOrNull { it.categoryId == categoryId }?.categoryName
                        ?: "Categoria"
                    cards.add(
                        InsightCard(
                            id = "insight_surge_$categoryId",
                            severity = InsightSeverity.INFO,
                            title = "$name acima da média anterior",
                            message = "$name está $growthPct% acima do mês anterior (${PtBrNormalizer.formatMoneyCents(delta)} a mais).",
                            categoryId = categoryId,
                            amountCents = delta,
                            percentage = growthPct,
                        ),
                    )
                }
            }
        }

        if (cards.isEmpty() && snapshot.netBalanceCents >= 0L) {
            cards.add(
                InsightCard(
                    id = "insight_healthy_${snapshot.yearMonth}",
                    severity = InsightSeverity.POSITIVE,
                    title = "Mês equilibrado",
                    message = "Nenhum limite atingiu o alerta e não há duplicatas abertas.",
                    amountCents = snapshot.netBalanceCents,
                ),
            )
        }

        return cards
    }

    override fun answerQuery(intent: LocalQueryIntent, snapshot: FinancialSnapshot): QueryAnswer {
        return when (intent) {
            is LocalQueryIntent.MonthBalance -> {
                val balance = snapshot.netBalanceCents
                val body = buildString {
                    append("Receitas: ${PtBrNormalizer.formatMoneyCents(snapshot.totalIncomeCents)}")
                    append(" · Despesas: ${PtBrNormalizer.formatMoneyCents(snapshot.totalExpenseCents)}")
                    if (snapshot.totalTransferCents > 0L) {
                        append(" · Transferências neutras: ${PtBrNormalizer.formatMoneyCents(snapshot.totalTransferCents)}")
                    }
                    append(".")
                }
                QueryAnswer(
                    title = "Saldo de ${PtBrNormalizer.formatYearMonthPtBr(snapshot.yearMonth)}",
                    headlineValueCents = balance,
                    bodyText = body,
                )
            }

            is LocalQueryIntent.TopExpenseCategories -> {
                val grouped = snapshot.recentTransactions
                    .filter { it.direction == TransactionDirection.EXPENSE }
                    .groupBy { it.categoryId }
                    .map { (catId, items) ->
                        val name = items.first().categoryName
                        Triple(catId, name, items.sumOf { it.amountCents })
                    }
                    .sortedByDescending { it.third }
                    .take(intent.limit.coerceAtLeast(1))

                if (grouped.isEmpty()) {
                    QueryAnswer(
                        title = "Maiores despesas",
                        headlineValueCents = 0L,
                        bodyText = "Não há despesas registradas neste período.",
                    )
                } else {
                    val top = grouped.first()
                    val summary = grouped.mapIndexed { idx, (_, name, cents) ->
                        "${idx + 1}. $name: ${PtBrNormalizer.formatMoneyCents(cents)}"
                    }.joinToString(" · ")
                    QueryAnswer(
                        title = "Maiores despesas em ${PtBrNormalizer.formatYearMonthPtBr(snapshot.yearMonth)}",
                        headlineValueCents = top.third,
                        bodyText = summary,
                        relatedTransactions = snapshot.recentTransactions
                            .filter { it.categoryId == top.first && it.direction == TransactionDirection.EXPENSE }
                            .sortedByDescending { it.amountCents }
                            .take(5),
                    )
                }
            }

            is LocalQueryIntent.BudgetStatus -> {
                val targets = if (intent.categoryId != null) {
                    snapshot.budgets.filter { it.categoryId == intent.categoryId }
                } else {
                    snapshot.budgets.sortedByDescending { it.usagePercent }
                }
                if (targets.isEmpty()) {
                    QueryAnswer(
                        title = "Limites do mês",
                        headlineValueCents = null,
                        bodyText = "Nenhum limite mensal configurado para este filtro.",
                    )
                } else {
                    val top = targets.first()
                    val lines = targets.take(4).joinToString(" · ") {
                        "${it.categoryName}: ${it.usagePercent}% (${PtBrNormalizer.formatMoneyCents(it.spentCents)} / ${PtBrNormalizer.formatMoneyCents(it.limitCents)})"
                    }
                    QueryAnswer(
                        title = "Limites de ${PtBrNormalizer.formatYearMonthPtBr(snapshot.yearMonth)}",
                        headlineValueCents = top.limitCents - top.spentCents,
                        bodyText = lines,
                    )
                }
            }

            is LocalQueryIntent.ExplainTransaction -> {
                val tx = snapshot.recentTransactions.firstOrNull { it.id == intent.transactionId }
                if (tx == null) {
                    QueryAnswer(
                        title = "Explicação da classificação",
                        headlineValueCents = null,
                        bodyText = "Lançamento não encontrado no recorte atual.",
                    )
                } else {
                    val reason = tx.explanation?.reasonText
                        ?: "Classificação sem trilha de regra registrada."
                    QueryAnswer(
                        title = "Por que foi classificado em ${tx.categoryName}?",
                        headlineValueCents = tx.amountCents,
                        bodyText = reason,
                        relatedTransactions = listOf(tx),
                    )
                }
            }

            is LocalQueryIntent.CompareWithPreviousMonth -> {
                val previousTotal = snapshot.previousMonthExpenseByCategory.values.sum()
                val diff = snapshot.totalExpenseCents - previousTotal
                val body = when {
                    previousTotal <= 0L -> "Sem base de despesas do mês anterior para comparação."
                    diff > 0L -> {
                        val pct = ((diff * 100L) / previousTotal).toInt()
                        "Despesas $pct% acima do mês anterior (anterior: ${PtBrNormalizer.formatMoneyCents(previousTotal)})."
                    }
                    diff < 0L -> {
                        val pct = ((kotlin.math.abs(diff) * 100L) / previousTotal).toInt()
                        "Despesas $pct% abaixo do mês anterior (anterior: ${PtBrNormalizer.formatMoneyCents(previousTotal)})."
                    }
                    else -> "Despesas no mesmo patamar do mês anterior (${PtBrNormalizer.formatMoneyCents(previousTotal)})."
                }
                QueryAnswer(
                    title = "Comparativo com o mês anterior",
                    headlineValueCents = if (previousTotal > 0L) diff else null,
                    bodyText = body,
                )
            }

            is LocalQueryIntent.OpenDuplicatesSummary -> {
                val count = snapshot.openDuplicatesCount
                QueryAnswer(
                    title = "Duplicatas pendentes",
                    headlineValueCents = null,
                    bodyText = when (count) {
                        0 -> "Nenhuma duplicata aguardando revisão."
                        1 -> "1 par de lançamentos parece igual. Revise antes de consolidar."
                        else -> "$count lançamentos parecem iguais. Revise antes de consolidar."
                    },
                )
            }

            is LocalQueryIntent.AverageCategorySpend -> {
                val items = snapshot.recentTransactions
                    .filter { it.categoryId == intent.categoryId && it.direction == TransactionDirection.EXPENSE }
                if (items.isEmpty()) {
                    val name = DefaultPfCategories.findById(intent.categoryId)?.name ?: "Categoria"
                    QueryAnswer(
                        title = "Média em $name",
                        headlineValueCents = 0L,
                        bodyText = "Sem lançamentos de despesa nesta categoria no período.",
                    )
                } else {
                    val total = items.sumOf { it.amountCents }
                    val avg = total / items.size.toLong()
                    val name = items.first().categoryName
                    QueryAnswer(
                        title = "Ticket médio em $name",
                        headlineValueCents = avg,
                        bodyText = "${items.size} lançamentos somando ${PtBrNormalizer.formatMoneyCents(total)}.",
                        relatedTransactions = items.sortedByDescending { it.amountCents }.take(5),
                    )
                }
            }
        }
    }
}
