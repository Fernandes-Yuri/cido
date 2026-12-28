package br.com.cido.core.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "accounts",
    indices = [
        Index(value = ["name"], name = "idx_accounts_name"),
        Index(value = ["parent_account_id"], name = "idx_accounts_parent"),
        Index(value = ["bank_id", "last_four"], name = "idx_accounts_bank_last_four"),
    ],
)
data class AccountEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "account_type")
    val accountType: String,
    @ColumnInfo(name = "currency", defaultValue = "'BRL'")
    val currency: String = "BRL",
    @ColumnInfo(name = "is_archived", defaultValue = "0")
    val isArchived: Boolean = false,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
    @ColumnInfo(name = "bank_id")
    val bankId: String? = null,
    @ColumnInfo(name = "bank_code")
    val bankCode: String? = null,
    @ColumnInfo(name = "external_account_ref")
    val externalAccountRef: String? = null,
    @ColumnInfo(name = "last_four")
    val lastFour: String? = null,
    @ColumnInfo(name = "parent_account_id")
    val parentAccountId: String? = null,
    @ColumnInfo(name = "closing_day")
    val closingDay: Int? = null,
    @ColumnInfo(name = "due_day")
    val dueDay: Int? = null,
    @ColumnInfo(name = "closing_day_goes_to_next_invoice", defaultValue = "1")
    val closingDayGoesToNextInvoice: Boolean = true,
)

@Entity(
    tableName = "categories",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["parent_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["parent_id", "kind", "sort_order"], name = "idx_categories_parent_kind_sort"),
    ],
)
data class CategoryEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "parent_id")
    val parentId: String? = null,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "kind")
    val kind: String,
    @ColumnInfo(name = "icon_key")
    val iconKey: String,
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int,
    @ColumnInfo(name = "is_system", defaultValue = "0")
    val isSystem: Boolean = false,
    @ColumnInfo(name = "is_archived", defaultValue = "0")
    val isArchived: Boolean = false,
)

@Entity(
    tableName = "budgets",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["category_id", "year_month"], unique = true, name = "idx_budgets_category_month"),
    ],
)
data class BudgetEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "category_id")
    val categoryId: String,
    @ColumnInfo(name = "year_month")
    val yearMonth: String,
    @ColumnInfo(name = "limit_cents")
    val limitCents: Long,
    @ColumnInfo(name = "warn_percent", defaultValue = "80")
    val warnPercent: Int = 80,
    @ColumnInfo(name = "alert_percent", defaultValue = "100")
    val alertPercent: Int = 100,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "goals",
    indices = [
        Index(value = ["status"], name = "idx_goals_status"),
    ],
)
data class GoalEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "target_cents")
    val targetCents: Long,
    @ColumnInfo(name = "current_cents", defaultValue = "0")
    val currentCents: Long = 0L,
    @ColumnInfo(name = "target_date_iso")
    val targetDateIso: String? = null,
    @ColumnInfo(name = "status", defaultValue = "'ACTIVE'")
    val status: String = "ACTIVE",
    @ColumnInfo(name = "notes")
    val notes: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["subcategory_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["merged_into_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["account_id"], name = "idx_transactions_account"),
        Index(value = ["subcategory_id"], name = "idx_transactions_subcategory"),
        Index(value = ["merged_into_id"], name = "idx_transactions_merged_into"),
        Index(value = ["occurred_at_epoch_ms"], orders = [Index.Order.DESC], name = "idx_transactions_occurred_desc"),
        Index(value = ["status", "occurred_at_epoch_ms"], orders = [Index.Order.ASC, Index.Order.DESC], name = "idx_transactions_status_occurred_desc"),
        Index(value = ["category_id", "occurred_at_epoch_ms"], name = "idx_transactions_category_occurred"),
        Index(value = ["amount_cents", "direction", "occurred_at_epoch_ms"], name = "idx_transactions_amount_dir_occurred"),
        Index(value = ["dedupe_fingerprint"], name = "idx_transactions_dedupe_fp"),
        Index(value = ["tax_deductible_kind", "occurred_at_epoch_ms"], name = "idx_transactions_tax_deductible"),
    ],
)
data class TransactionEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "account_id")
    val accountId: String,
    @ColumnInfo(name = "category_id")
    val categoryId: String,
    @ColumnInfo(name = "subcategory_id")
    val subcategoryId: String? = null,
    @ColumnInfo(name = "amount_cents")
    val amountCents: Long,
    @ColumnInfo(name = "direction")
    val direction: String,
    @ColumnInfo(name = "status", defaultValue = "'CONFIRMED'")
    val status: String = "CONFIRMED",
    @ColumnInfo(name = "occurred_at_epoch_ms")
    val occurredAtEpochMs: Long,
    @ColumnInfo(name = "zone_offset_minutes")
    val zoneOffsetMinutes: Int,
    @ColumnInfo(name = "counterparty_raw")
    val counterpartyRaw: String,
    @ColumnInfo(name = "counterparty_norm")
    val counterpartyNorm: String,
    @ColumnInfo(name = "notes")
    val notes: String? = null,
    @ColumnInfo(name = "dedupe_fingerprint")
    val dedupeFingerprint: String,
    @ColumnInfo(name = "explanation_json")
    val explanationJson: String? = null,
    @ColumnInfo(name = "merged_into_id")
    val mergedIntoId: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
    @ColumnInfo(name = "tax_deductible_kind")
    val taxDeductibleKind: String? = null,
    @ColumnInfo(name = "provider_tax_id")
    val providerTaxId: String? = null,
    @ColumnInfo(name = "tax_beneficiary_name")
    val taxBeneficiaryName: String? = null,
)

@Entity(
    tableName = "transaction_sources",
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["transaction_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["transaction_id"], name = "idx_tx_sources_transaction"),
        Index(value = ["payload_hash"], name = "idx_tx_sources_payload_hash"),
    ],
)
data class TransactionSourceEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "transaction_id")
    val transactionId: String,
    @ColumnInfo(name = "source_type")
    val sourceType: String,
    @ColumnInfo(name = "external_id")
    val externalId: String? = null,
    @ColumnInfo(name = "payload_hash")
    val payloadHash: String,
    @ColumnInfo(name = "confidence_milli", defaultValue = "1000")
    val confidenceMilli: Int = 1_000,
    @ColumnInfo(name = "raw_metadata_json")
    val rawMetadataJson: String? = null,
    @ColumnInfo(name = "ingested_at")
    val ingestedAt: Long,
)

@Entity(
    tableName = "duplicate_candidates",
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["primary_tx_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["candidate_tx_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["primary_tx_id", "candidate_tx_id"], unique = true, name = "idx_dup_pair_unique"),
        Index(value = ["candidate_tx_id"], name = "idx_dup_candidate_tx"),
        Index(value = ["status"], name = "idx_dup_status"),
    ],
)
data class DuplicateCandidateEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "primary_tx_id")
    val primaryTxId: String,
    @ColumnInfo(name = "candidate_tx_id")
    val candidateTxId: String,
    @ColumnInfo(name = "score_milli")
    val scoreMilli: Int,
    @ColumnInfo(name = "reason_code")
    val reasonCode: String,
    @ColumnInfo(name = "status", defaultValue = "'OPEN'")
    val status: String = "OPEN",
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "resolved_at")
    val resolvedAt: Long? = null,
)

@Entity(
    tableName = "shopping_sessions",
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["transaction_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["transaction_id"], name = "idx_shopping_sessions_tx"),
        Index(value = ["status", "started_at"], orders = [Index.Order.ASC, Index.Order.DESC], name = "idx_shopping_sessions_status_started"),
    ],
)
data class ShoppingSessionEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "transaction_id")
    val transactionId: String? = null,
    @ColumnInfo(name = "store_name")
    val storeName: String? = null,
    @ColumnInfo(name = "status", defaultValue = "'OPEN'")
    val status: String = "OPEN",
    @ColumnInfo(name = "total_cents", defaultValue = "0")
    val totalCents: Long = 0L,
    @ColumnInfo(name = "started_at")
    val startedAt: Long,
    @ColumnInfo(name = "finished_at")
    val finishedAt: Long? = null,
    @ColumnInfo(name = "subtotal_cents")
    val subtotalCents: Long? = null,
    @ColumnInfo(name = "total_discount_cents", defaultValue = "0")
    val totalDiscountCents: Long = 0,
    @ColumnInfo(name = "paid_total_cents")
    val paidTotalCents: Long? = null,
    @ColumnInfo(name = "reconciliation_status", defaultValue = "'NONE'")
    val reconciliationStatus: String = "NONE",
    @ColumnInfo(name = "reconciled_at")
    val reconciledAt: Long? = null,
    @ColumnInfo(name = "receipt_access_key")
    val receiptAccessKey: String? = null,
    @ColumnInfo(name = "budget_cents")
    val budgetCents: Long? = null,
    @ColumnInfo(name = "planned_items_json", defaultValue = "'[]'")
    val plannedItemsJson: String = "[]",
)

@Entity(
    tableName = "shopping_session_items",
    foreignKeys = [
        ForeignKey(
            entity = ShoppingSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["session_id"], name = "idx_shopping_items_session"),
        Index(
            value = ["canonical_product_key", "created_at"],
            orders = [Index.Order.ASC, Index.Order.DESC],
            name = "idx_shopping_items_canonical_created",
        ),
    ],
)
data class ShoppingSessionItemEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "session_id")
    val sessionId: String,
    @ColumnInfo(name = "label")
    val label: String,
    @ColumnInfo(name = "unit_price_cents")
    val unitPriceCents: Long,
    @ColumnInfo(name = "quantity_milli")
    val quantityMilli: Long,
    @ColumnInfo(name = "line_total_cents")
    val lineTotalCents: Long,
    @ColumnInfo(name = "price_kind")
    val priceKind: String,
    @ColumnInfo(name = "min_qty_milli", defaultValue = "1000")
    val minQtyMilli: Long = 1_000L,
    @ColumnInfo(name = "ocr_candidates_json")
    val ocrCandidatesJson: String? = null,
    @ColumnInfo(name = "brand_raw")
    val brandRaw: String? = null,
    @ColumnInfo(name = "brand_norm")
    val brandNorm: String? = null,
    @ColumnInfo(name = "canonical_product_key", defaultValue = "''")
    val canonicalProductKey: String = "",
    @ColumnInfo(name = "dosage_mcg")
    val dosageMcg: Long? = null,
    @ColumnInfo(name = "dosage_unit")
    val dosageUnit: String? = null,
    @ColumnInfo(name = "mass_mg")
    val massMg: Long? = null,
    @ColumnInfo(name = "volume_micro_l")
    val volumeMicroL: Long? = null,
    @ColumnInfo(name = "pack_count")
    val packCount: Int? = null,
    @ColumnInfo(name = "is_per_kg", defaultValue = "0")
    val isPerKg: Boolean = false,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "product_id")
    val productId: String? = null,
    @ColumnInfo(name = "origin", defaultValue = "'SHELF_OCR'")
    val origin: String = "SHELF_OCR",
    @ColumnInfo(name = "name_confidence", defaultValue = "'HIGH'")
    val nameConfidence: String = "HIGH",
    @ColumnInfo(name = "program_name")
    val programName: String? = null,
    @ColumnInfo(name = "receipt_gross_unit_cents")
    val receiptGrossUnitCents: Long? = null,
    @ColumnInfo(name = "receipt_discount_cents")
    val receiptDiscountCents: Long? = null,
    @ColumnInfo(name = "reconciliation_state", defaultValue = "'UNCHECKED'")
    val reconciliationState: String = "UNCHECKED",
    @ColumnInfo(name = "ean_gtin")
    val eanGtin: String? = null,
    @ColumnInfo(name = "store_internal_code")
    val storeInternalCode: String? = null,
    @ColumnInfo(name = "receipt_item_number")
    val receiptItemNumber: Int? = null,
)

@Entity(
    tableName = "product_aliases",
    indices = [
        Index(
            value = ["source_key", "target_key"],
            unique = true,
            name = "idx_product_aliases_pair_unique",
        ),
    ],
)
data class ProductAliasEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "source_key")
    val sourceKey: String,
    @ColumnInfo(name = "target_key")
    val targetKey: String,
    @ColumnInfo(name = "relation")
    val relation: String,
    @ColumnInfo(name = "known_brand_norm")
    val knownBrandNorm: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
)

@Entity(
    tableName = "merchant_rules",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["subcategory_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["category_id"], name = "idx_merchant_rules_category"),
        Index(value = ["subcategory_id"], name = "idx_merchant_rules_subcategory"),
        Index(value = ["is_enabled", "source", "priority"], orders = [Index.Order.ASC, Index.Order.ASC, Index.Order.DESC], name = "idx_merchant_rules_lookup"),
    ],
)
data class MerchantRuleEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "pattern")
    val pattern: String,
    @ColumnInfo(name = "match_type")
    val matchType: String,
    @ColumnInfo(name = "category_id")
    val categoryId: String,
    @ColumnInfo(name = "subcategory_id")
    val subcategoryId: String? = null,
    @ColumnInfo(name = "source")
    val source: String,
    @ColumnInfo(name = "priority", defaultValue = "0")
    val priority: Int = 0,
    @ColumnInfo(name = "hit_count", defaultValue = "0")
    val hitCount: Int = 0,
    @ColumnInfo(name = "is_enabled", defaultValue = "1")
    val isEnabled: Boolean = true,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "import_profiles",
    indices = [
        Index(value = ["file_type"], name = "idx_import_profiles_file_type"),
    ],
)
data class ImportProfileEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "file_type")
    val fileType: String,
    @ColumnInfo(name = "column_mapping_json")
    val columnMappingJson: String,
    @ColumnInfo(name = "date_format")
    val dateFormat: String,
    @ColumnInfo(name = "decimal_separator")
    val decimalSeparator: String,
    @ColumnInfo(name = "delimiter")
    val delimiter: String,
    @ColumnInfo(name = "last_used_at")
    val lastUsedAt: Long? = null,
)

@Entity(tableName = "notification_allowlist")
data class NotificationAllowlistEntity(
    @PrimaryKey
    @ColumnInfo(name = "package_name")
    val packageName: String,
    @ColumnInfo(name = "app_label")
    val appLabel: String,
    @ColumnInfo(name = "is_enabled", defaultValue = "1")
    val isEnabled: Boolean = true,
    @ColumnInfo(name = "accepted_count", defaultValue = "0")
    val acceptedCount: Int = 0,
    @ColumnInfo(name = "review_count", defaultValue = "0")
    val reviewCount: Int = 0,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "backup_history",
    indices = [
        Index(value = ["created_at"], orders = [Index.Order.DESC], name = "idx_backup_history_created_desc"),
    ],
)
data class BackupHistoryEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "operation")
    val operation: String,
    @ColumnInfo(name = "destination")
    val destination: String,
    @ColumnInfo(name = "file_name")
    val fileName: String,
    @ColumnInfo(name = "sha256_hex")
    val sha256Hex: String,
    @ColumnInfo(name = "schema_version")
    val schemaVersion: Int,
    @ColumnInfo(name = "app_version")
    val appVersion: String,
    @ColumnInfo(name = "byte_size")
    val byteSize: Long,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
)

@Entity(
    tableName = "installment_plans",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["account_id"], name = "idx_installment_plans_account"),
        Index(value = ["category_id"], name = "idx_installment_plans_category"),
        Index(value = ["status"], name = "idx_installment_plans_status"),
    ],
)
data class InstallmentPlanEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "account_id")
    val accountId: String,
    @ColumnInfo(name = "category_id")
    val categoryId: String,
    @ColumnInfo(name = "description")
    val description: String,
    @ColumnInfo(name = "total_amount_cents")
    val totalAmountCents: Long,
    @ColumnInfo(name = "total_installments")
    val totalInstallments: Int,
    @ColumnInfo(name = "starting_installment", defaultValue = "1")
    val startingInstallment: Int = 1,
    @ColumnInfo(name = "purchase_date_iso")
    val purchaseDateIso: String,
    @ColumnInfo(name = "status", defaultValue = "'ACTIVE'")
    val status: String = "ACTIVE",
    @ColumnInfo(name = "notes")
    val notes: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "installment_entries",
    foreignKeys = [
        ForeignKey(
            entity = InstallmentPlanEntity::class,
            parentColumns = ["id"],
            childColumns = ["plan_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["reconciled_transaction_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["plan_id", "installment_number"], unique = true, name = "idx_installment_entry_plan_number"),
        Index(value = ["account_id", "invoice_year_month"], name = "idx_installment_entry_account_month"),
        Index(value = ["reconciled_transaction_id"], name = "idx_installment_entry_reconciled_tx"),
    ],
)
data class InstallmentEntryEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "plan_id")
    val planId: String,
    @ColumnInfo(name = "account_id")
    val accountId: String,
    @ColumnInfo(name = "installment_number")
    val installmentNumber: Int,
    @ColumnInfo(name = "total_installments")
    val totalInstallments: Int,
    @ColumnInfo(name = "amount_cents")
    val amountCents: Long,
    @ColumnInfo(name = "invoice_year_month")
    val invoiceYearMonth: String,
    @ColumnInfo(name = "closing_date_iso")
    val closingDateIso: String,
    @ColumnInfo(name = "due_date_iso")
    val dueDateIso: String,
    @ColumnInfo(name = "status", defaultValue = "'OPEN'")
    val status: String = "OPEN",
    @ColumnInfo(name = "reconciled_transaction_id")
    val reconciledTransactionId: String? = null,
    @ColumnInfo(name = "paid_at_epoch_ms")
    val paidAtEpochMs: Long? = null,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "recurring_bills",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["account_id"], name = "idx_recurring_bills_account"),
        Index(value = ["category_id"], name = "idx_recurring_bills_category"),
        Index(value = ["status"], name = "idx_recurring_bills_status"),
    ],
)
data class RecurringBillEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "account_id")
    val accountId: String,
    @ColumnInfo(name = "category_id")
    val categoryId: String,
    @ColumnInfo(name = "amount_cents")
    val amountCents: Long,
    @ColumnInfo(name = "frequency")
    val frequency: String,
    @ColumnInfo(name = "due_day")
    val dueDay: Int,
    @ColumnInfo(name = "start_date_iso")
    val startDateIso: String,
    @ColumnInfo(name = "end_date_iso")
    val endDateIso: String? = null,
    @ColumnInfo(name = "status", defaultValue = "'ACTIVE'")
    val status: String = "ACTIVE",
    @ColumnInfo(name = "reminder_days_before")
    val reminderDaysBefore: Int? = null,
    @ColumnInfo(name = "notes")
    val notes: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "recurring_occurrences",
    foreignKeys = [
        ForeignKey(
            entity = RecurringBillEntity::class,
            parentColumns = ["id"],
            childColumns = ["bill_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["reconciled_transaction_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["bill_id", "period_key"], unique = true, name = "idx_recurring_occurrence_bill_period"),
        Index(value = ["year_month"], name = "idx_recurring_occurrence_year_month"),
        Index(value = ["due_date_iso"], name = "idx_recurring_occurrence_due_date"),
        Index(value = ["reconciled_transaction_id"], name = "idx_recurring_occurrence_reconciled_tx"),
    ],
)
data class RecurringOccurrenceEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "bill_id")
    val billId: String,
    @ColumnInfo(name = "period_key")
    val periodKey: String,
    @ColumnInfo(name = "due_date_iso")
    val dueDateIso: String,
    @ColumnInfo(name = "year_month")
    val yearMonth: String,
    @ColumnInfo(name = "expected_amount_cents")
    val expectedAmountCents: Long,
    @ColumnInfo(name = "status", defaultValue = "'PENDING'")
    val status: String = "PENDING",
    @ColumnInfo(name = "reconciled_transaction_id")
    val reconciledTransactionId: String? = null,
    @ColumnInfo(name = "paid_at_epoch_ms")
    val paidAtEpochMs: Long? = null,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(tableName = "tax_year_profiles")
data class TaxYearProfileEntity(
    @PrimaryKey
    @ColumnInfo(name = "tax_year")
    val taxYear: Int,
    @ColumnInfo(name = "taxable_income_cents", defaultValue = "0")
    val taxableIncomeCents: Long = 0L,
    @ColumnInfo(name = "use_recorded_income", defaultValue = "1")
    val useRecordedIncome: Boolean = true,
    @ColumnInfo(name = "withheld_tax_cents", defaultValue = "0")
    val withheldTaxCents: Long = 0L,
    @ColumnInfo(name = "dependents_count", defaultValue = "0")
    val dependentsCount: Int = 0,
    @ColumnInfo(name = "dependents_names_json")
    val dependentsNamesJson: String? = null,
    @ColumnInfo(name = "inss_official_contribution_cents", defaultValue = "0")
    val inssOfficialContributionCents: Long = 0L,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "catalog_products",
    indices = [
        Index(value = ["canonical_key"], name = "idx_catalog_key", unique = true),
    ],
)
data class CatalogProductEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "canonical_key")
    val canonicalKey: String,
    @ColumnInfo(name = "display_title")
    val displayTitle: String,
    @ColumnInfo(name = "brand_display")
    val brandDisplay: String? = null,
    @ColumnInfo(name = "brand_norm")
    val brandNorm: String? = null,
    @ColumnInfo(name = "mass_mg")
    val massMg: Long? = null,
    @ColumnInfo(name = "volume_micro_l")
    val volumeMicroL: Long? = null,
    @ColumnInfo(name = "pack_count")
    val packCount: Int? = null,
    @ColumnInfo(name = "dosage_mcg")
    val dosageMcg: Long? = null,
    @ColumnInfo(name = "dosage_unit")
    val dosageUnit: String? = null,
    @ColumnInfo(name = "is_per_kg")
    val isPerKg: Boolean,
    @ColumnInfo(name = "needs_name_review")
    val needsNameReview: Boolean,
    @ColumnInfo(name = "confirmed_by_user")
    val confirmedByUser: Boolean,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
    @ColumnInfo(name = "ean_gtin")
    val eanGtin: String? = null,
)

@Entity(
    tableName = "store_product_codes",
    foreignKeys = [
        ForeignKey(
            entity = CatalogProductEntity::class,
            parentColumns = ["id"],
            childColumns = ["product_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["store_norm", "internal_code"], unique = true, name = "idx_store_product_codes_unique"),
        Index(value = ["product_id"], name = "idx_store_product_codes_product"),
    ],
)
data class StoreProductCodeEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "store_norm")
    val storeNorm: String,
    @ColumnInfo(name = "internal_code")
    val internalCode: String,
    @ColumnInfo(name = "product_id")
    val productId: String,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "product_price_observations",
    foreignKeys = [
        ForeignKey(entity = CatalogProductEntity::class, parentColumns = ["id"], childColumns = ["product_id"], onDelete = ForeignKey.NO_ACTION),
        ForeignKey(entity = ShoppingSessionEntity::class, parentColumns = ["id"], childColumns = ["session_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = ShoppingSessionItemEntity::class, parentColumns = ["id"], childColumns = ["session_item_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [
        Index(value = ["product_id", "pricing_tier", "observed_at"], name = "idx_price_product", orders = [Index.Order.ASC, Index.Order.ASC, Index.Order.DESC]),
        Index(value = ["store_norm", "product_id", "pricing_tier", "observed_at"], name = "idx_price_store", orders = [Index.Order.ASC, Index.Order.ASC, Index.Order.ASC, Index.Order.DESC]),
        Index(value = ["session_id"], name = "idx_price_session"),
        Index(value = ["session_item_id"], name = "idx_price_item"),
    ],
)
data class ProductPriceObservationEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "product_id")
    val productId: String,
    @ColumnInfo(name = "session_id")
    val sessionId: String? = null,
    @ColumnInfo(name = "session_item_id")
    val sessionItemId: String? = null,
    @ColumnInfo(name = "store_raw")
    val storeRaw: String? = null,
    @ColumnInfo(name = "store_norm")
    val storeNorm: String? = null,
    @ColumnInfo(name = "pricing_tier")
    val pricingTier: String,
    @ColumnInfo(name = "program_name")
    val programName: String? = null,
    @ColumnInfo(name = "min_qty_milli", defaultValue = "1000")
    val minQtyMilli: Long = 1000,
    @ColumnInfo(name = "unit_price_cents")
    val unitPriceCents: Long,
    @ColumnInfo(name = "is_per_kg")
    val isPerKg: Boolean,
    @ColumnInfo(name = "was_purchased")
    val wasPurchased: Boolean,
    @ColumnInfo(name = "source")
    val source: String,
    @ColumnInfo(name = "observed_at")
    val observedAt: Long,
)
