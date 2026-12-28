package br.com.cido.core.domain.rules

import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.ClassificationInput
import br.com.cido.core.domain.model.ClassificationResult
import br.com.cido.core.domain.model.FinancialSnapshot
import br.com.cido.core.domain.model.InsightCard
import br.com.cido.core.domain.model.LocalQueryIntent
import br.com.cido.core.domain.model.MerchantRule
import br.com.cido.core.domain.model.QueryAnswer
import br.com.cido.core.domain.model.RuleExplanation
import br.com.cido.core.domain.model.RuleMatchType
import br.com.cido.core.domain.model.RuleSource
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.normalize.PtBrNormalizer

/**
 * Lightweight, zero-dependency, R8-safe Horn-clause (`head :- body`) rule engine implementing
 * [RuleEngine] (ADR-0003 addendum, Issue #27).
 *
 * ### Evaluation vs `2p-kt` (tuProlog-Kotlin)
 * Embedding `2p-kt` on Android adds ~4 MB+ of APK/DEX footprint plus JVM reflection/KT-runtime
 * overhead that complicates R8 full-mode shrinking, without offering tangible advantages for PF
 * classification rules. This pure-Kotlin Horn-clause engine preserves Prolog-style declarative
 * semantics (`classify(Cat, Sub) :- direction(Dir), contains(Term), amount_at_least(Cents).`)
 * with deterministic backward-chaining proof traces, zero extra dependencies, and 100% parity
 * with [DeclarativeKotlinRuleEngine].
 */
sealed interface RuleFact {
    data class DirectionFact(val direction: TransactionDirection) : RuleFact
    data class TextFact(val normalizedTarget: String, val counterpartyNorm: String) : RuleFact
    data class AmountFact(val amountCents: Long) : RuleFact
}

sealed interface BodyPredicate {
    fun evaluate(facts: HornFacts, regexCache: MutableMap<String, Regex?>): String?

    data class HasDirection(val expected: TransactionDirection) : BodyPredicate {
        override fun evaluate(facts: HornFacts, regexCache: MutableMap<String, Regex?>): String? =
            if (facts.direction.direction == expected) "direction(${expected.name})" else null
    }

    data class MatchesExact(val pattern: String) : BodyPredicate {
        override fun evaluate(facts: HornFacts, regexCache: MutableMap<String, Regex?>): String? {
            val norm = PtBrNormalizer.normalizeCounterparty(pattern)
            if (norm.isBlank()) return null
            return if (facts.text.counterpartyNorm == norm) norm else null
        }
    }

    data class ContainsTerm(val pattern: String) : BodyPredicate {
        override fun evaluate(facts: HornFacts, regexCache: MutableMap<String, Regex?>): String? {
            val norm = PtBrNormalizer.normalizeCounterparty(pattern)
            if (norm.isBlank()) return null
            return if (facts.text.normalizedTarget.contains(norm)) norm else null
        }
    }

    data class MatchesRegex(val pattern: String) : BodyPredicate {
        override fun evaluate(facts: HornFacts, regexCache: MutableMap<String, Regex?>): String? {
            if (pattern.isBlank()) return null
            val regex = regexCache.getOrPut(pattern) {
                runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
            } ?: return null
            return regex.find(facts.text.normalizedTarget)?.value
        }
    }

    data class AmountAtLeast(val minCents: Long) : BodyPredicate {
        override fun evaluate(facts: HornFacts, regexCache: MutableMap<String, Regex?>): String? =
            if (facts.amount.amountCents >= minCents) "amount>=${minCents}" else null
    }

    data class AmountAtMost(val maxCents: Long) : BodyPredicate {
        override fun evaluate(facts: HornFacts, regexCache: MutableMap<String, Regex?>): String? =
            if (facts.amount.amountCents <= maxCents) "amount<=${maxCents}" else null
    }
}

data class HornFacts(
    val direction: RuleFact.DirectionFact,
    val text: RuleFact.TextFact,
    val amount: RuleFact.AmountFact,
)

data class HornClause(
    val id: String,
    val categoryId: String,
    val subcategoryId: String? = null,
    val body: List<BodyPredicate>,
    val source: RuleSource,
    val priority: Int = 0,
    val hitCount: Int = 0,
    val matchKind: RuleMatchType = RuleMatchType.CONTAINS,
    val reasonLabel: String? = null,
    val patternLength: Int = 0,
) {
    /**
     * Proves the clause against [facts] by satisfying every predicate in [body] (conjunction).
     * Returns the primary matched token if proven, or `null` if any predicate fails.
     */
    fun prove(facts: HornFacts, regexCache: MutableMap<String, Regex?>): String? {
        if (body.isEmpty()) return null
        var matchedTextToken: String? = null
        for (predicate in body) {
            val witness = predicate.evaluate(facts, regexCache) ?: return null
            if (predicate is BodyPredicate.MatchesExact ||
                predicate is BodyPredicate.ContainsTerm ||
                predicate is BodyPredicate.MatchesRegex
            ) {
                matchedTextToken = witness
            }
        }
        return matchedTextToken ?: "clause($id)"
    }
}

class HornClauseRuleEngine(
    private val customClauses: List<HornClause> = emptyList(),
    private val defaultSystemRules: List<MerchantRule> = DefaultSystemRules.ALL,
    private val analyticsDelegate: DeclarativeKotlinRuleEngine = DeclarativeKotlinRuleEngine(defaultSystemRules),
) : RuleEngine {

    private val regexCache = HashMap<String, Regex?>()

    override fun classify(input: ClassificationInput, context: RuleContext): ClassificationResult {
        // 1. Manual override takes absolute precedence.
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
        val cpNorm = input.counterpartyNorm.ifBlank { PtBrNormalizer.normalizeCounterparty(input.counterpartyRaw) }
        val facts = HornFacts(
            direction = RuleFact.DirectionFact(input.direction),
            text = RuleFact.TextFact(normalizedTarget = normalizedTarget, counterpartyNorm = cpNorm),
            amount = RuleFact.AmountFact(amountCents = input.amountCents),
        )

        val combinedRules = if (context.rules.any { it.source == RuleSource.SYSTEM }) {
            context.rules
        } else {
            context.rules + defaultSystemRules
        }
        val allClauses = customClauses + combinedRules.filter { it.isEnabled }.map(::toHornClause)

        // 2. USER clauses
        proveFirst(
            clauses = allClauses.filter { it.source == RuleSource.USER }
                .sortedWith(
                    compareByDescending<HornClause> { it.priority }
                        .thenByDescending { it.hitCount }
                        .thenByDescending { it.patternLength }
                        .thenByDescending { it.body.size },
                ),
            facts = facts,
        )?.let { return it }

        // 3. LEARNED clauses
        proveFirst(
            clauses = allClauses.filter { it.source == RuleSource.LEARNED }
                .sortedWith(
                    compareByDescending<HornClause> { it.hitCount }
                        .thenByDescending { it.priority }
                        .thenByDescending { it.patternLength }
                        .thenByDescending { it.body.size },
                ),
            facts = facts,
        )?.let { return it }

        // 4. SYSTEM clauses
        proveFirst(
            clauses = allClauses.filter { it.source == RuleSource.SYSTEM }
                .sortedWith(
                    compareByDescending<HornClause> { it.priority }
                        .thenByDescending { it.patternLength }
                        .thenByDescending { it.body.size },
                ),
            facts = facts,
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

    override fun evaluateInsights(snapshot: FinancialSnapshot): List<InsightCard> =
        analyticsDelegate.evaluateInsights(snapshot)

    override fun answerQuery(intent: LocalQueryIntent, snapshot: FinancialSnapshot): QueryAnswer =
        analyticsDelegate.answerQuery(intent, snapshot)

    private fun proveFirst(clauses: List<HornClause>, facts: HornFacts): ClassificationResult? {
        if (facts.text.normalizedTarget.isBlank() && facts.text.counterpartyNorm.isBlank()) return null
        for (clause in clauses) {
            val matchedToken = clause.prove(facts, regexCache) ?: continue
            val confidence = when (clause.source) {
                RuleSource.USER -> if (clause.matchKind == RuleMatchType.EXACT_NORM) 1_000 else 950
                RuleSource.LEARNED -> (800 + (clause.hitCount.coerceAtMost(10) * 15)).coerceAtMost(950)
                RuleSource.SYSTEM -> if (clause.matchKind == RuleMatchType.EXACT_NORM) 900 else 800
                RuleSource.MANUAL_OVERRIDE -> 1_000
                RuleSource.FALLBACK -> 0
            }
            val reasonText = when (clause.source) {
                RuleSource.USER -> "Regra criada por você: \"$matchedToken\"."
                RuleSource.LEARNED -> "Aprendida a partir de ${clause.hitCount} lançamentos semelhantes (\"$matchedToken\")."
                RuleSource.SYSTEM -> {
                    val label = clause.reasonLabel ?: "Regra padrão PF"
                    "$label (termo reconhecido: \"$matchedToken\")."
                }
                RuleSource.MANUAL_OVERRIDE -> "Categoria definida manualmente."
                RuleSource.FALLBACK -> "Classificação padrão."
            }
            return ClassificationResult(
                categoryId = clause.categoryId,
                subcategoryId = clause.subcategoryId,
                confidenceMilli = confidence,
                explanation = RuleExplanation(
                    ruleId = clause.id,
                    source = clause.source,
                    matchedToken = matchedToken,
                    reasonText = reasonText,
                ),
            )
        }
        return null
    }

    private fun buildSearchText(input: ClassificationInput): String {
        val cp = input.counterpartyNorm.ifBlank { PtBrNormalizer.normalizeCounterparty(input.counterpartyRaw) }
        val notes = input.notes?.let(PtBrNormalizer::normalizeCounterparty).orEmpty()
        return listOf(cp, notes).filter { it.isNotBlank() }.joinToString(" ")
    }

    companion object {
        fun toHornClause(rule: MerchantRule): HornClause {
            val body = buildList {
                rule.applicableDirection?.let { add(BodyPredicate.HasDirection(it)) }
                val textPredicate = when (rule.matchType) {
                    RuleMatchType.EXACT_NORM -> BodyPredicate.MatchesExact(rule.pattern)
                    RuleMatchType.CONTAINS -> BodyPredicate.ContainsTerm(rule.pattern)
                    RuleMatchType.REGEX -> BodyPredicate.MatchesRegex(rule.pattern)
                }
                add(textPredicate)
            }
            return HornClause(
                id = rule.id,
                categoryId = rule.categoryId,
                subcategoryId = rule.subcategoryId,
                body = body,
                source = rule.source,
                priority = rule.priority,
                hitCount = rule.hitCount,
                matchKind = rule.matchType,
                reasonLabel = rule.reasonLabel,
                patternLength = rule.pattern.length,
            )
        }
    }
}
