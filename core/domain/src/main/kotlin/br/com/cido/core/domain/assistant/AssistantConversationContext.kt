package br.com.cido.core.domain.assistant

import br.com.cido.core.domain.tax.TaxDeductibleKind
import java.time.YearMonth

enum class AssistantIntentKind {
    MONTH_BALANCE,
    FREE_BALANCE,
    INCOME_SUMMARY,
    EXPENSE_SUMMARY,
    CATEGORY_SPEND,
    MERCHANT_SPEND,
    TOP_CATEGORIES,
    COMPARE_PREVIOUS_MONTH,
    BUDGET_STATUS,
    GOALS_SUMMARY,
    TAX_DEDUCTIONS,
}

/**
 * Short-lived conversational memory wiped whenever the app locks or the user resets the chat.
 */
data class AssistantConversationContext(
    val lastIntent: AssistantIntentKind? = null,
    val lastYearMonth: YearMonth? = null,
    val lastCategoryId: String? = null,
    val lastCategoryName: String? = null,
    val lastMerchantTerm: String? = null,
    val lastTaxKind: TaxDeductibleKind? = null,
    val lastTaxYear: Int? = null,
    val pendingClarificationTerm: String? = null,
) {
    fun cleared(): AssistantConversationContext = AssistantConversationContext()
}
