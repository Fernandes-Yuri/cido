package br.com.cido.core.domain.assistant

import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.tax.TaxDeductibleKind
import java.time.YearMonth

sealed interface AssistantParseResult {
    data class Resolved(
        val intent: AssistantIntentKind,
        val yearMonth: YearMonth,
        val categoryId: String? = null,
        val categoryName: String? = null,
        val merchantTerm: String? = null,
        val taxKind: TaxDeductibleKind? = null,
        val taxYear: Int? = null,
    ) : AssistantParseResult

    data class Ambiguous(
        val rawTerm: String,
        val categoryId: String,
        val categoryName: String,
        val merchantTerm: String,
        val merchantExamples: List<String>,
        val yearMonth: YearMonth,
    ) : AssistantParseResult

    data object OutOfScope : AssistantParseResult
}

/**
 * Deterministic PT-BR NLU parser for the local financial assistant.
 * Handles direct queries, relative dates, follow-up ellipses ("E no mês passado?"),
 * explicit corrections ("Não, quis dizer farmácia"), and category-vs-merchant disambiguation.
 */
object PtBrAssistantNlu {
    private val MONTH_NAMES = mapOf(
        "janeiro" to 1, "jan" to 1,
        "fevereiro" to 2, "fev" to 2,
        "marco" to 3, "mar" to 3,
        "abril" to 4, "abr" to 4,
        "maio" to 5, "mai" to 5,
        "junho" to 6, "jun" to 6,
        "julho" to 7, "jul" to 7,
        "agosto" to 8, "ago" to 8,
        "setembro" to 9, "set" to 9,
        "outubro" to 10, "out" to 10,
        "novembro" to 11, "nov" to 11,
        "dezembro" to 12, "dez" to 12,
    )

    private val YEAR_REGEX = Regex("\\b(20\\d{2})\\b")
    private val STOP_MERCHANT_TERMS = setOf(
        "este", "esse", "mes", "ano", "passado", "anterior", "hoje", "ontem", "agora",
        "quanto", "gastei", "paguei", "comprei", "no", "na", "em", "de", "do", "da", "dos", "das",
    )
    private val MERCHANT_PREPOSITION_REGEX = Regex(
        "(?:gastei|paguei|comprei|foi|despesa|despesas)\\s+(?:no|na|em|com)\\s+([a-z0-9 ._-]{3,32})",
    )

    fun relevantQueryYearsAndMonths(
        rawQuery: String,
        referenceMonth: YearMonth,
        context: AssistantConversationContext,
    ): Pair<Set<YearMonth>, Set<Int>> {
        val norm = PtBrNormalizer.stripAccents(rawQuery).lowercase().trim()
        val months = linkedSetOf(referenceMonth, referenceMonth.minusMonths(1))
        val years = linkedSetOf<Int>()

        context.lastYearMonth?.let { months.add(it) }
        context.lastTaxYear?.let { years.add(it) }

        val parsedMonth = parseYearMonth(norm, referenceMonth)
        if (parsedMonth != null) {
            months.add(parsedMonth)
            months.add(parsedMonth.minusMonths(1))
        }

        val parsedYear = YEAR_REGEX.find(norm)?.groupValues?.get(1)?.toIntOrNull()
        val isTaxQuery = containsAny(norm, "irpf", "imposto de renda", "deducao", "deducoes", "dedutivel", "dedutiveis") ||
            context.lastIntent == AssistantIntentKind.TAX_DEDUCTIONS
        if (isTaxQuery) {
            years.add(parsedYear ?: context.lastTaxYear ?: referenceMonth.year)
        } else if (parsedYear != null && parsedMonth == null) {
            years.add(parsedYear)
        }

        return months to years
    }

    fun parse(
        rawQuery: String,
        universe: AssistantDataUniverse,
        context: AssistantConversationContext,
    ): AssistantParseResult {
        val norm = PtBrNormalizer.stripAccents(rawQuery).lowercase().trim()
        if (norm.isEmpty()) return AssistantParseResult.OutOfScope

        // Direct disambiguation replies ("Categoria X" vs "Estabelecimento X")
        if (context.pendingClarificationTerm != null) {
            val targetMonth = parseYearMonth(norm, universe.referenceMonth) ?: context.lastYearMonth ?: universe.referenceMonth
            val cat = matchCategory(context.pendingClarificationTerm, universe.categories)
            if (norm.contains("categoria") && cat != null) {
                return AssistantParseResult.Resolved(
                    intent = AssistantIntentKind.CATEGORY_SPEND,
                    yearMonth = targetMonth,
                    categoryId = cat.id,
                    categoryName = cat.name,
                )
            }
            if (norm.contains("estabelecimento") || norm.contains("loja") || norm.contains("lugar")) {
                return AssistantParseResult.Resolved(
                    intent = AssistantIntentKind.MERCHANT_SPEND,
                    yearMonth = targetMonth,
                    merchantTerm = context.pendingClarificationTerm,
                )
            }
        }

        val parsedMonth = parseYearMonth(norm, universe.referenceMonth)
        val parsedYear = YEAR_REGEX.find(norm)?.groupValues?.get(1)?.toIntOrNull()
        val effectiveMonth = parsedMonth ?: context.lastYearMonth.takeIf { isFollowUp(norm) } ?: universe.referenceMonth

        // Explicit tax / IRPF intent
        if (containsAny(norm, "irpf", "imposto de renda", "deducao", "deducoes", "dedutivel", "dedutiveis")) {
            val kind = when {
                containsAny(norm, "saude", "medico", "clinica", "dentista", "hospital") -> TaxDeductibleKind.HEALTH
                containsAny(norm, "educacao", "escola", "faculdade", "curso") -> TaxDeductibleKind.EDUCATION
                norm.contains("pgbl") || norm.contains("previdencia") -> TaxDeductibleKind.PGBL
                norm.contains("pensao") -> TaxDeductibleKind.ALIMONY_JUDICIAL
                else -> null
            }
            return AssistantParseResult.Resolved(
                intent = AssistantIntentKind.TAX_DEDUCTIONS,
                yearMonth = effectiveMonth,
                taxKind = kind,
                taxYear = parsedYear ?: context.lastTaxYear ?: universe.referenceMonth.year,
            )
        }

        if (containsAny(norm, "saldo livre", "livre real", "sobra real", "quanto sobra")) {
            return AssistantParseResult.Resolved(AssistantIntentKind.FREE_BALANCE, effectiveMonth)
        }
        if (containsAny(norm, "limite", "limites", "orcamento", "teto")) {
            return AssistantParseResult.Resolved(AssistantIntentKind.BUDGET_STATUS, effectiveMonth)
        }
        if (containsAny(norm, "meta", "metas", "reserva")) {
            return AssistantParseResult.Resolved(AssistantIntentKind.GOALS_SUMMARY, effectiveMonth)
        }
        if (containsAny(norm, "compar", "versus", "vs ")) {
            return AssistantParseResult.Resolved(AssistantIntentKind.COMPARE_PREVIOUS_MONTH, effectiveMonth)
        }
        if (containsAny(norm, "maiores gastos", "onde mais gastei", "top categoria", "principais gastos")) {
            return AssistantParseResult.Resolved(AssistantIntentKind.TOP_CATEGORIES, effectiveMonth)
        }
        if (containsAny(norm, "quanto entrou", "receita", "receitas", "ganhei", "entradas")) {
            return AssistantParseResult.Resolved(AssistantIntentKind.INCOME_SUMMARY, effectiveMonth)
        }
        if (containsAny(norm, "qual meu saldo", "saldo do mes", "meu saldo", "resumo do mes", "visao geral", "panorama", "resumo", "saldo")) {
            return AssistantParseResult.Resolved(AssistantIntentKind.MONTH_BALANCE, effectiveMonth)
        }

        // Category or merchant matching (including corrections like "quis dizer farmácia")
        val isCorrection = containsAny(norm, "quis dizer", "na verdade", "nao,", "e em ", "e no ", "e na ")
        val matchedCat = matchCategory(norm, universe.categories)
        if (matchedCat != null) {
            val catTermNorm = matchedCat.normName
            val distinctMerchants = UnifiedFinancialQueryService.findDistinctMerchantsMatching(
                universe = universe,
                termNorm = catTermNorm,
                excludedCategoryNameNorm = catTermNorm,
            )
            // Disambiguate when the user's keyword matches both a category/subcategory and distinct
            // merchants that differ in name from the category itself.
            val explicitCategoryWord = norm.contains("categoria")
            if (!explicitCategoryWord && distinctMerchants.isNotEmpty() && !isCorrection) {
                return AssistantParseResult.Ambiguous(
                    rawTerm = matchedCat.name,
                    categoryId = matchedCat.id,
                    categoryName = matchedCat.name,
                    merchantTerm = catTermNorm,
                    merchantExamples = distinctMerchants,
                    yearMonth = effectiveMonth,
                )
            }
            return AssistantParseResult.Resolved(
                intent = AssistantIntentKind.CATEGORY_SPEND,
                yearMonth = effectiveMonth,
                categoryId = matchedCat.id,
                categoryName = matchedCat.name,
            )
        }

        // Follow-up period switch ("E no mês passado?", "E em novembro?")
        if (parsedMonth != null && context.lastIntent != null && isFollowUp(norm)) {
            return AssistantParseResult.Resolved(
                intent = context.lastIntent,
                yearMonth = parsedMonth,
                categoryId = context.lastCategoryId,
                categoryName = context.lastCategoryName,
                merchantTerm = context.lastMerchantTerm,
                taxKind = context.lastTaxKind,
                taxYear = parsedYear ?: context.lastTaxYear ?: parsedMonth.year,
            )
        }

        // Merchant spend query by explicit wording
        val merchantCandidate = extractMerchantTerm(norm)
        if (merchantCandidate != null) {
            return AssistantParseResult.Resolved(
                intent = AssistantIntentKind.MERCHANT_SPEND,
                yearMonth = effectiveMonth,
                merchantTerm = merchantCandidate,
            )
        }

        if (containsAny(norm, "quanto gastei", "total de gastos", "despesas", "gastos")) {
            return AssistantParseResult.Resolved(AssistantIntentKind.EXPENSE_SUMMARY, effectiveMonth)
        }

        return AssistantParseResult.OutOfScope
    }

    private fun isFollowUp(norm: String): Boolean =
        norm.startsWith("e ") ||
            norm.startsWith("e no") ||
            norm.startsWith("e na") ||
            norm.startsWith("e em") ||
            containsAny(norm, "mes passado", "mes anterior", "quis dizer", "no passado", "naquele mes")

    private fun parseYearMonth(norm: String, referenceMonth: YearMonth): YearMonth? {
        if (containsAny(norm, "mes passado", "mes anterior", "no passado")) {
            return referenceMonth.minusMonths(1)
        }
        if (containsAny(norm, "este mes", "esse mes", "mes atual", "neste mes")) {
            return referenceMonth
        }
        val explicitYear = YEAR_REGEX.find(norm)?.groupValues?.get(1)?.toIntOrNull()
        MONTH_NAMES.entries.firstOrNull { (name, _) ->
            Regex("\\b$name\\b").containsMatchIn(norm)
        }?.let { (_, monthNumber) ->
            val year = explicitYear ?: if (monthNumber > referenceMonth.monthValue) {
                referenceMonth.year - 1
            } else {
                referenceMonth.year
            }
            return YearMonth.of(year, monthNumber)
        }
        return null
    }

    private fun matchCategory(norm: String, categories: List<AssistantCategoryRef>): AssistantCategoryRef? {
        // Check longer/more specific names first (subcategories before parents)
        val sorted = categories.sortedByDescending { it.normName.length }
        return sorted.firstOrNull { cat ->
            val name = cat.normName
            name.length >= 3 && (
                Regex("\\b${Regex.escape(name)}\\b").containsMatchIn(norm) ||
                    (name.contains('/') && name.split('/').any { part ->
                        val p = part.trim()
                        p.length >= 4 && Regex("\\b${Regex.escape(p)}\\b").containsMatchIn(norm)
                    })
                )
        }
    }

    private fun extractMerchantTerm(norm: String): String? {
        val raw = MERCHANT_PREPOSITION_REGEX.find(norm)?.groupValues?.get(1) ?: return null
        val cleaned = raw.split(' ')
            .takeWhile { it !in STOP_MERCHANT_TERMS }
            .joinToString(" ")
            .trim(' ', '.', '-', '_')
        return cleaned.takeIf { it.length >= 3 }
    }

    private fun containsAny(norm: String, vararg terms: String): Boolean =
        terms.any { norm.contains(it) }
}
