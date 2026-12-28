package br.com.cido.core.domain.model

import br.com.cido.core.domain.account.PaymentModality
import java.util.UUID
import kotlinx.serialization.Serializable

/**
 * Pure UUIDv4 helpers for locally generated primary keys.
 */
object EntityId {
    private val UUID_V4_REGEX = Regex(
        "^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$",
        RegexOption.IGNORE_CASE,
    )

    fun newUuidV4(): String = UUID.randomUUID().toString()

    fun isValidUuidV4(value: String): Boolean = UUID_V4_REGEX.matches(value)
}

enum class AccountType {
    CHECKING,
    CREDIT,
    CASH,
    WALLET,
}

enum class CategoryKind {
    EXPENSE,
    INCOME,
    TRANSFER,
}

enum class TransactionDirection {
    EXPENSE,
    INCOME,
    TRANSFER,
}

enum class TransactionStatus {
    CONFIRMED,
    PENDING_REVIEW,
    MERGED,
    IGNORED,
}

enum class SourceType {
    MANUAL,
    OCR_SESSION,
    RECEIPT_OCR,
    NOTIFICATION,
    OFX,
    CSV,
}

enum class DuplicateStatus {
    OPEN,
    MERGED,
    KEPT_BOTH,
    IGNORED,
}

enum class DuplicateReasonCode {
    EXACT_EXTERNAL_ID,
    EXACT_PAYLOAD_HASH,
    PROBABLE_COUNTERPARTY_WINDOW,
    PROBABLE_OCR_BANK_PAIR,
}

enum class RuleSource {
    MANUAL_OVERRIDE,
    USER,
    LEARNED,
    SYSTEM,
    FALLBACK,
}

enum class RuleMatchType {
    EXACT_NORM,
    CONTAINS,
    REGEX,
}

enum class PricingTier { RETAIL, WHOLESALE, CLUB, STORE_CARD }

enum class PriceKind {
    STORE_CARD,
    REGULAR,
    CLUB,
    WHOLESALE,
    PER_KG,
    STRIKETHROUGH_OLD,
}

enum class ShoppingSessionStatus {
    OPEN,
    COMPLETED,
    CANCELLED,
}

enum class GoalStatus {
    ACTIVE,
    COMPLETED,
    ARCHIVED,
}

enum class BackupOperation {
    EXPORT,
    RESTORE,
}

enum class BackupDestination {
    LOCAL_SAF,
    GDRIVE_APPDATA,
}

/**
 * Normalized bounding box (`[0.0, 1.0]`) for OCR geometry only — never used for money or quantities.
 */
data class NormalizedBounds(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
) {
    init {
        require(right >= left) { "right ($right) must be >= left ($left)" }
        require(bottom >= top) { "bottom ($bottom) must be >= top ($top)" }
    }

    val centerX: Double get() = (left + right) / 2.0
    val centerY: Double get() = (top + bottom) / 2.0
    val width: Double get() = right - left
    val height: Double get() = bottom - top
}

data class OcrTextBlock(
    val text: String,
    val bounds: NormalizedBounds,
)

data class OcrPriceCandidate(
    val priceCents: Long,
    val priceKind: PriceKind,
    val rawText: String,
    val minQuantityMilli: Long = ExactMoneyMath.MILLI_SCALE,
    val contextSnippet: String = "",
    val confidenceMilli: Int = 1_000,
    val bounds: NormalizedBounds? = null,
    val packUnits: Long? = null,
    val programName: String? = null,
) {
    val pricingTier: PricingTier
        get() = when (priceKind) {
            PriceKind.CLUB -> PricingTier.CLUB
            PriceKind.STORE_CARD -> PricingTier.STORE_CARD
            PriceKind.WHOLESALE -> PricingTier.WHOLESALE
            else -> PricingTier.RETAIL
        }


    init {
        require(priceCents > 0L) { "priceCents must be positive" }
        require(minQuantityMilli > 0L) { "minQuantityMilli must be positive" }
        require(confidenceMilli in 0..1_000) { "confidenceMilli must be in 0..1000" }
    }
}

data class OcrPriceParseResult(
    val candidates: List<OcrPriceCandidate>,
    val suggestedCandidate: OcrPriceCandidate?,
    val requiresUserSelection: Boolean,
)

data class CategorySeed(
    val id: String,
    val parentId: String?,
    val name: String,
    val kind: CategoryKind,
    val iconKey: String,
    val sortOrder: Int,
    val isSystem: Boolean = true,
)

data class MerchantRule(
    val id: String,
    val pattern: String,
    val matchType: RuleMatchType,
    val categoryId: String,
    val subcategoryId: String? = null,
    val source: RuleSource,
    val priority: Int = 0,
    val hitCount: Int = 0,
    val isEnabled: Boolean = true,
    val applicableDirection: TransactionDirection? = null,
    val reasonLabel: String? = null,
)

@Serializable
data class RuleExplanation(
    val ruleId: String? = null,
    val source: RuleSource = RuleSource.FALLBACK,
    val matchedToken: String? = null,
    val reasonText: String,
)

data class ClassificationInput(
    val counterpartyRaw: String,
    val counterpartyNorm: String,
    val direction: TransactionDirection,
    val amountCents: Long,
    val manualCategoryId: String? = null,
    val manualSubcategoryId: String? = null,
    val notes: String? = null,
)

data class ClassificationResult(
    val categoryId: String,
    val subcategoryId: String?,
    val confidenceMilli: Int,
    val explanation: RuleExplanation,
) {
    init {
        require(confidenceMilli in 0..1_000) { "confidenceMilli must be in 0..1000" }
    }
}

data class ParsedDate(
    val epochMs: Long,
    val zoneOffsetMinutes: Int,
    val yearMonthIso: String,
)

data class ParsedNotificationResult(
    val amountCents: Long,
    val direction: TransactionDirection,
    val counterpartyRaw: String,
    val counterpartyNorm: String,
    val confidenceMilli: Int,
    val status: TransactionStatus,
    val matchedKeywords: List<String>,
    val paymentModality: PaymentModality = PaymentModality.UNKNOWN,
    val cardLastFour: String? = null,
    val bankId: String? = null,
) {
    init {
        require(amountCents > 0L) { "amountCents must be positive" }
        require(confidenceMilli in 0..1_000) { "confidenceMilli must be in 0..1000" }
    }
}

data class ParsedReceiptResult(
    val amountCents: Long,
    val direction: TransactionDirection,
    val occurredAtEpochMs: Long?,
    val zoneOffsetMinutes: Int = -180,
    val counterpartyRaw: String,
    val counterpartyNorm: String,
    val confidenceMilli: Int,
    val status: TransactionStatus,
    val matchedHints: List<String>,
    val rawTextSnippet: String,
    val providerTaxId: String? = null,
) {
    init {
        require(amountCents > 0L) { "amountCents must be positive" }
        require(confidenceMilli in 0..1_000) { "confidenceMilli must be in 0..1000" }
    }
}

data class ShoppingItemDraft(
    val label: String,
    val unitPriceCents: Long,
    val quantityMilli: Long,
    val priceKind: PriceKind,
    val minQuantityMilli: Long = ExactMoneyMath.MILLI_SCALE,
    val candidates: List<OcrPriceCandidate> = emptyList(),
) {
    val lineTotalCents: Long
        get() = ExactMoneyMath.lineTotalCents(unitPriceCents = unitPriceCents, quantityMilli = quantityMilli)
}

data class CategoryBudgetSnapshot(
    val categoryId: String,
    val categoryName: String,
    val yearMonth: String,
    val limitCents: Long,
    val spentCents: Long,
    val warnPercent: Int = 80,
    val alertPercent: Int = 100,
) {
    val usagePercent: Int
        get() = if (limitCents <= 0L) {
            0
        } else {
            ((spentCents * 100L) / limitCents).toInt()
        }
}

data class TransactionSummaryItem(
    val id: String,
    val amountCents: Long,
    val direction: TransactionDirection,
    val categoryId: String,
    val categoryName: String,
    val subcategoryId: String? = null,
    val occurredAtEpochMs: Long,
    val counterpartyRaw: String,
    val counterpartyNorm: String,
    val status: TransactionStatus = TransactionStatus.CONFIRMED,
    val explanation: RuleExplanation? = null,
)

data class FinancialSnapshot(
    val yearMonth: String,
    val totalIncomeCents: Long,
    val totalExpenseCents: Long,
    val totalTransferCents: Long = 0L,
    val daysElapsedInMonth: Int = 1,
    val totalDaysInMonth: Int = 30,
    val budgets: List<CategoryBudgetSnapshot> = emptyList(),
    val previousMonthExpenseByCategory: Map<String, Long> = emptyMap(),
    val openDuplicatesCount: Int = 0,
    val pendingReviewCount: Int = 0,
    val recentTransactions: List<TransactionSummaryItem> = emptyList(),
) {
    val netBalanceCents: Long
        get() = totalIncomeCents - totalExpenseCents
}

enum class InsightSeverity {
    INFO,
    POSITIVE,
    WARNING,
    ALERT,
}

data class InsightCard(
    val id: String,
    val severity: InsightSeverity,
    val title: String,
    val message: String,
    val categoryId: String? = null,
    val amountCents: Long? = null,
    val percentage: Int? = null,
)

sealed interface LocalQueryIntent {
    data class TopExpenseCategories(val limit: Int = 3) : LocalQueryIntent
    data object MonthBalance : LocalQueryIntent
    data class BudgetStatus(val categoryId: String? = null) : LocalQueryIntent
    data class ExplainTransaction(val transactionId: String) : LocalQueryIntent
    data object CompareWithPreviousMonth : LocalQueryIntent
    data object OpenDuplicatesSummary : LocalQueryIntent
    data class AverageCategorySpend(val categoryId: String) : LocalQueryIntent
}

data class QueryAnswer(
    val title: String,
    val headlineValueCents: Long?,
    val bodyText: String,
    val relatedTransactions: List<TransactionSummaryItem> = emptyList(),
    val footerNote: String = DEFAULT_FOOTER,
) {
    companion object {
        const val DEFAULT_FOOTER = "Calculado 100% offline no seu aparelho."
    }
}
