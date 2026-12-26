package br.com.cido.core.domain.assistant

import br.com.cido.core.domain.catalog.DefaultPfCategories

enum class AssistantToolName(val wireName: String, val isWriteProposal: Boolean) {
    GET_MONTH_OVERVIEW("get_month_overview", false),
    GET_CATEGORY_SPEND("get_category_spend", false),
    COMPARE_MONTHS("compare_months", false),
    GET_BUDGET_STATUS("get_budget_status", false),
    GET_FREE_BALANCE("get_free_balance", false),
    GET_TAX_SUMMARY("get_tax_summary", false),
    PROPOSE_TRANSACTION("propose_transaction", true),
    PROPOSE_BUDGET("propose_budget", true),
    PROPOSE_GOAL("propose_goal", true),
    ;

    companion object {
        val READ_ONLY_SET: Set<AssistantToolName> = entries.filterNot { it.isWriteProposal }.toSet()
        fun fromWireName(raw: String): AssistantToolName? = entries.firstOrNull { it.wireName == raw }
    }
}

data class OutboundConsentState(
    val integrationEnabled: Boolean = false,
    val userConsentedToSendSummaries: Boolean = false,
    val allowedTools: Set<AssistantToolName> = AssistantToolName.READ_ONLY_SET,
) {
    fun permitsOutbound(tool: AssistantToolName): Boolean =
        integrationEnabled && userConsentedToSendSummaries && tool in allowedTools
}

sealed interface ToolExecutionResult {
    data class Allowed(val tool: AssistantToolName, val payloadSummary: String) : ToolExecutionResult
    data class BlockedNoConsent(val tool: AssistantToolName, val reason: String) : ToolExecutionResult
    data class BlockedDisallowedTool(val rawName: String) : ToolExecutionResult
}

/**
 * Strictly allowlisted structured representation of an outbound query summary.
 * Contains ONLY closed enum codes, ISO periods, integer cents (`Long`), and integer counts (`Int`).
 * Never contains raw user questions, counterparty names, personal names, CPF/CNPJ, Pix keys,
 * medical details, bank account identifiers, or custom user-defined labels.
 */
data class AuthorizedOutboundQuerySummary(
    val intentCode: String,
    val targetPeriod: String,
    val categoryCode: String?,
    val taxKindCode: String?,
    val queryResultCents: Long,
    val queryResultCount: Int,
    val authorizedAggregates: List<String>,
) {
    fun toWireSummary(): String = buildString {
        appendLine("intent_code=$intentCode")
        appendLine("target_period=$targetPeriod")
        if (categoryCode != null) appendLine("category_code=$categoryCode")
        if (taxKindCode != null) appendLine("tax_kind_code=$taxKindCode")
        appendLine("query_result_cents=$queryResultCents")
        appendLine("query_result_count=$queryResultCount")
        if (authorizedAggregates.isNotEmpty()) {
            appendLine("aggregates:")
            authorizedAggregates.forEach { appendLine(it) }
        }
    }.trimEnd()
}

/**
 * Strict security boundary between the assistant (local or optional BYOK AI) and financial data.
 * Exposes exclusively whitelisted summary operations; never permits direct SQL, raw DB access,
 * or free-text user content outbound.
 */
object AssistantToolGateway {
    fun executeReadTool(
        rawToolName: String,
        universe: AssistantDataUniverse,
        consent: OutboundConsentState,
        requireOutboundConsent: Boolean,
        categoryId: String? = null,
    ): ToolExecutionResult {
        val tool = AssistantToolName.fromWireName(rawToolName)
            ?: return ToolExecutionResult.BlockedDisallowedTool(rawToolName)
        if (tool.isWriteProposal) {
            return ToolExecutionResult.BlockedDisallowedTool(rawToolName)
        }
        if (requireOutboundConsent && !consent.permitsOutbound(tool)) {
            return ToolExecutionResult.BlockedNoConsent(
                tool = tool,
                reason = "Envio externo bloqueado: consentimento explícito ausente ou ferramenta não autorizada.",
            )
        }

        val summary = when (tool) {
            AssistantToolName.GET_MONTH_OVERVIEW -> {
                val b = UnifiedFinancialQueryService.monthBalance(universe, universe.referenceMonth)
                "mes=${b.yearMonth};receitas_centavos=${b.incomeCents};despesas_centavos=${b.expenseCents};saldo_centavos=${b.netBalanceCents}"
            }
            AssistantToolName.GET_FREE_BALANCE -> {
                val b = UnifiedFinancialQueryService.monthBalance(universe, universe.referenceMonth)
                "mes=${b.yearMonth};saldo_livre_centavos=${b.freeBalanceCents};contas_fixas_centavos=${universe.pendingRecurringCents};parcelas_centavos=${universe.pendingInstallmentsCents}"
            }
            AssistantToolName.GET_CATEGORY_SPEND -> {
                if (categoryId != null) {
                    val code = safeCategoryCode(categoryId)
                    val s = UnifiedFinancialQueryService.spendByCategoryOrSubcategory(universe, universe.referenceMonth, categoryId)
                    "categoria=$code;total_centavos=${s.totalCents};qtd=${s.transactionCount}"
                } else {
                    val topById = UnifiedFinancialQueryService.monthTransactions(universe, universe.referenceMonth)
                        .filter { it.direction == br.com.cido.core.domain.model.TransactionDirection.EXPENSE && it.amountCents > 0L }
                        .groupBy { it.categoryId }
                        .map { (id, rows) -> id to rows.sumOf { it.amountCents } }
                        .sortedByDescending { it.second }
                        .take(5)
                    if (topById.isEmpty()) {
                        "sem_despesas"
                    } else {
                        var customIdx = 0
                        topById.joinToString(";") { (id, cents) ->
                            val label = DefaultPfCategories.findById(id)?.id ?: run {
                                customIdx++
                                "categoria_personalizada_$customIdx"
                            }
                            "$label=$cents"
                        }
                    }
                }
            }
            AssistantToolName.COMPARE_MONTHS -> {
                val curr = UnifiedFinancialQueryService.monthBalance(universe, universe.referenceMonth)
                val prev = UnifiedFinancialQueryService.monthBalance(universe, universe.referenceMonth.minusMonths(1))
                "atual_despesas=${curr.expenseCents};anterior_despesas=${prev.expenseCents}"
            }
            AssistantToolName.GET_BUDGET_STATUS -> {
                if (universe.budgets.isEmpty()) {
                    "sem_limites"
                } else {
                    var customIdx = 0
                    universe.budgets.joinToString(";") { b ->
                        val label = DefaultPfCategories.findById(b.categoryId)?.id ?: run {
                            customIdx++
                            "categoria_personalizada_$customIdx"
                        }
                        "$label=${b.spentCents}/${b.limitCents}"
                    }
                }
            }
            AssistantToolName.GET_TAX_SUMMARY -> {
                val tax = UnifiedFinancialQueryService.annualDeductibles(universe, universe.referenceMonth.year)
                "ano=${universe.referenceMonth.year};deducoes_centavos=${tax.totalCents};qtd=${tax.transactionCount}"
            }
            else -> return ToolExecutionResult.BlockedDisallowedTool(rawToolName)
        }
        return ToolExecutionResult.Allowed(tool, summary)
    }

    fun buildMinimalAuthorizedContext(
        universe: AssistantDataUniverse,
        consent: OutboundConsentState,
    ): String? {
        if (!consent.integrationEnabled || !consent.userConsentedToSendSummaries) return null
        val allowedRead = consent.allowedTools.filterNot { it.isWriteProposal }
        if (allowedRead.isEmpty()) return null
        return allowedRead.mapNotNull { tool ->
            (executeReadTool(tool.wireName, universe, consent, requireOutboundConsent = true) as? ToolExecutionResult.Allowed)
                ?.let { "${tool.wireName}: ${it.payloadSummary}" }
        }.joinToString("\n").takeIf { it.isNotBlank() }
    }

    /**
     * Parses [userQuery] locally and returns an allowlisted numeric/code-only payload.
     * Returns `null` when consent is missing, the query is out-of-scope, or local disambiguation
     * is required — preventing any free-text or unrecognized query from leaving the device.
     */
    fun buildStructuredOutboundPayload(
        userQuery: String,
        universe: AssistantDataUniverse,
        context: AssistantConversationContext,
        consent: OutboundConsentState,
    ): AuthorizedOutboundQuerySummary? {
        if (!consent.integrationEnabled || !consent.userConsentedToSendSummaries) return null
        val allowedRead = consent.allowedTools.filterNot { it.isWriteProposal }
        if (allowedRead.isEmpty()) return null

        val parsed = PtBrAssistantNlu.parse(userQuery, universe, context)
        if (parsed !is AssistantParseResult.Resolved) return null

        val requiredTool = requiredToolForIntent(parsed.intent)
        if (!consent.permitsOutbound(requiredTool)) return null

        val (intentCode, targetPeriod, categoryCode, taxKindCode, resultCents, resultCount) = when (parsed.intent) {
            AssistantIntentKind.MONTH_BALANCE -> {
                val b = UnifiedFinancialQueryService.monthBalance(universe, parsed.yearMonth)
                PayloadFields("MONTH_BALANCE", parsed.yearMonth.toString(), null, null, b.netBalanceCents, b.transactionCount)
            }
            AssistantIntentKind.FREE_BALANCE -> {
                val b = UnifiedFinancialQueryService.monthBalance(universe, parsed.yearMonth)
                PayloadFields("FREE_BALANCE", parsed.yearMonth.toString(), null, null, b.freeBalanceCents, b.transactionCount)
            }
            AssistantIntentKind.INCOME_SUMMARY -> {
                val b = UnifiedFinancialQueryService.monthBalance(universe, parsed.yearMonth)
                PayloadFields("INCOME_SUMMARY", parsed.yearMonth.toString(), null, null, b.incomeCents, b.transactionCount)
            }
            AssistantIntentKind.EXPENSE_SUMMARY -> {
                val b = UnifiedFinancialQueryService.monthBalance(universe, parsed.yearMonth)
                PayloadFields("EXPENSE_SUMMARY", parsed.yearMonth.toString(), null, null, b.expenseCents, b.transactionCount)
            }
            AssistantIntentKind.CATEGORY_SPEND -> {
                val catId = parsed.categoryId ?: return null
                val s = UnifiedFinancialQueryService.spendByCategoryOrSubcategory(universe, parsed.yearMonth, catId)
                PayloadFields("CATEGORY_SPEND", parsed.yearMonth.toString(), safeCategoryCode(catId), null, s.totalCents, s.transactionCount)
            }
            AssistantIntentKind.MERCHANT_SPEND -> {
                // Strictly strip the merchant/person/clinic term: send only aggregated match totals.
                val term = parsed.merchantTerm ?: return null
                val s = UnifiedFinancialQueryService.spendByMerchantTerm(universe, parsed.yearMonth, term)
                PayloadFields("COUNTERPARTY_FILTERED_SPEND", parsed.yearMonth.toString(), null, null, s.totalCents, s.transactionCount)
            }
            AssistantIntentKind.TOP_CATEGORIES -> {
                val b = UnifiedFinancialQueryService.monthBalance(universe, parsed.yearMonth)
                PayloadFields("TOP_CATEGORIES", parsed.yearMonth.toString(), null, null, b.expenseCents, b.transactionCount)
            }
            AssistantIntentKind.COMPARE_PREVIOUS_MONTH -> {
                val curr = UnifiedFinancialQueryService.monthBalance(universe, parsed.yearMonth)
                val prev = UnifiedFinancialQueryService.monthBalance(universe, parsed.yearMonth.minusMonths(1))
                PayloadFields("COMPARE_PREVIOUS_MONTH", parsed.yearMonth.toString(), null, null, curr.expenseCents - prev.expenseCents, curr.transactionCount + prev.transactionCount)
            }
            AssistantIntentKind.BUDGET_STATUS -> {
                PayloadFields("BUDGET_STATUS", parsed.yearMonth.toString(), null, null, universe.budgets.sumOf { it.spentCents }, universe.budgets.size)
            }
            AssistantIntentKind.GOALS_SUMMARY -> {
                PayloadFields("GOALS_SUMMARY", parsed.yearMonth.toString(), null, null, universe.goals.sumOf { it.currentCents }, universe.goals.size)
            }
            AssistantIntentKind.TAX_DEDUCTIONS -> {
                val year = parsed.taxYear ?: parsed.yearMonth.year
                val s = UnifiedFinancialQueryService.annualDeductibles(universe, year, parsed.taxKind)
                PayloadFields("TAX_DEDUCTIONS", year.toString(), null, parsed.taxKind?.name ?: "ALL", s.totalCents, s.transactionCount)
            }
        }

        val aggregates = allowedRead.mapNotNull { tool ->
            (executeReadTool(tool.wireName, universe, consent, requireOutboundConsent = true) as? ToolExecutionResult.Allowed)
                ?.let { "${tool.wireName}: ${it.payloadSummary}" }
        }

        return AuthorizedOutboundQuerySummary(
            intentCode = intentCode,
            targetPeriod = targetPeriod,
            categoryCode = categoryCode,
            taxKindCode = taxKindCode,
            queryResultCents = resultCents,
            queryResultCount = resultCount,
            authorizedAggregates = aggregates,
        )
    }

    private fun requiredToolForIntent(intent: AssistantIntentKind): AssistantToolName = when (intent) {
        AssistantIntentKind.MONTH_BALANCE,
        AssistantIntentKind.INCOME_SUMMARY,
        AssistantIntentKind.EXPENSE_SUMMARY,
        AssistantIntentKind.GOALS_SUMMARY,
        -> AssistantToolName.GET_MONTH_OVERVIEW
        AssistantIntentKind.FREE_BALANCE -> AssistantToolName.GET_FREE_BALANCE
        AssistantIntentKind.CATEGORY_SPEND,
        AssistantIntentKind.MERCHANT_SPEND,
        AssistantIntentKind.TOP_CATEGORIES,
        -> AssistantToolName.GET_CATEGORY_SPEND
        AssistantIntentKind.COMPARE_PREVIOUS_MONTH -> AssistantToolName.COMPARE_MONTHS
        AssistantIntentKind.BUDGET_STATUS -> AssistantToolName.GET_BUDGET_STATUS
        AssistantIntentKind.TAX_DEDUCTIONS -> AssistantToolName.GET_TAX_SUMMARY
    }

    private fun safeCategoryCode(categoryId: String): String =
        DefaultPfCategories.findById(categoryId)?.id ?: "CUSTOM_CATEGORY"

    private data class PayloadFields(
        val intentCode: String,
        val targetPeriod: String,
        val categoryCode: String?,
        val taxKindCode: String?,
        val resultCents: Long,
        val resultCount: Int,
    )
}
