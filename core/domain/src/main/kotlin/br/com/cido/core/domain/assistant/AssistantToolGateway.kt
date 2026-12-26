package br.com.cido.core.domain.assistant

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
 * Strict security boundary between the assistant (local or optional BYOK AI) and financial data.
 * Exposes exclusively whitelisted summary operations; never permits direct SQL or raw DB access.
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
                    val s = UnifiedFinancialQueryService.spendByCategoryOrSubcategory(universe, universe.referenceMonth, categoryId)
                    "categoria=$categoryId;total_centavos=${s.totalCents};qtd=${s.transactionCount}"
                } else {
                    val top = UnifiedFinancialQueryService.topExpenseCategories(universe, universe.referenceMonth, limit = 5)
                    top.joinToString(";") { (name, cents) -> "$name=$cents" }.ifEmpty { "sem_despesas" }
                }
            }
            AssistantToolName.COMPARE_MONTHS -> {
                val curr = UnifiedFinancialQueryService.monthBalance(universe, universe.referenceMonth)
                val prev = UnifiedFinancialQueryService.monthBalance(universe, universe.referenceMonth.minusMonths(1))
                "atual_despesas=${curr.expenseCents};anterior_despesas=${prev.expenseCents}"
            }
            AssistantToolName.GET_BUDGET_STATUS -> {
                if (universe.budgets.isEmpty()) "sem_limites"
                else universe.budgets.joinToString(";") { "${it.categoryName}=${it.spentCents}/${it.limitCents}" }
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
}
