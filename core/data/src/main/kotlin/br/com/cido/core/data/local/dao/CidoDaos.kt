package br.com.cido.core.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.BackupHistoryEntity
import br.com.cido.core.data.local.entity.BudgetEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.DuplicateCandidateEntity
import br.com.cido.core.data.local.entity.GoalEntity
import br.com.cido.core.data.local.entity.ImportProfileEntity
import br.com.cido.core.data.local.entity.InstallmentEntryEntity
import br.com.cido.core.data.local.entity.InstallmentPlanEntity
import br.com.cido.core.data.local.entity.MerchantRuleEntity
import br.com.cido.core.data.local.entity.NotificationAllowlistEntity
import br.com.cido.core.data.local.entity.ProductAliasEntity
import br.com.cido.core.data.local.entity.RecurringBillEntity
import br.com.cido.core.data.local.entity.RecurringOccurrenceEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.local.entity.TaxYearProfileEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.data.local.entity.TransactionSourceEntity
import kotlinx.coroutines.flow.Flow

data class CategoryTotalRow(
    val category_id: String,
    val total_cents: Long,
)

data class ExtratoCountsRow(
    val total_all: Int,
    val total_review: Int,
    val total_income: Int,
    val total_expense: Int,
)

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE is_archived = 0 ORDER BY name ASC")
    fun observeActive(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY is_archived ASC, name ASC")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY is_archived ASC, name ASC")
    suspend fun listAll(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE is_archived = 0 ORDER BY name ASC")
    suspend fun listActive(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(account: AccountEntity): Long

    @Upsert
    suspend fun upsert(account: AccountEntity)

    @Query("UPDATE accounts SET is_archived = :archived, updated_at = :updatedAt WHERE id = :id")
    suspend fun setArchived(id: String, archived: Boolean, updatedAt: Long)
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories WHERE is_archived = 0 ORDER BY sort_order ASC, name ASC")
    fun observeActive(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY is_archived ASC, sort_order ASC, name ASC")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY sort_order ASC, name ASC")
    suspend fun listAll(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CategoryEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(categories: List<CategoryEntity>)

    @Upsert
    suspend fun upsert(category: CategoryEntity)

    @Query("UPDATE categories SET is_archived = 1 WHERE id = :id")
    suspend fun archive(id: String)

    @Query("UPDATE categories SET is_archived = :archived WHERE id = :id")
    suspend fun setArchived(id: String, archived: Boolean)
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets WHERE year_month = :yearMonth ORDER BY category_id ASC")
    fun observeByMonth(yearMonth: String): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets WHERE year_month = :yearMonth")
    suspend fun listByMonth(yearMonth: String): List<BudgetEntity>

    @Query("SELECT * FROM budgets WHERE category_id = :categoryId AND year_month = :yearMonth LIMIT 1")
    suspend fun get(categoryId: String, yearMonth: String): BudgetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(budget: BudgetEntity)

    @Query("DELETE FROM budgets WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface GoalDao {
    @Query("SELECT * FROM goals WHERE status = 'ACTIVE' ORDER BY created_at DESC")
    fun observeActive(): Flow<List<GoalEntity>>

    @Query("SELECT * FROM goals WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): GoalEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(goal: GoalEntity)

    @Query("UPDATE goals SET current_cents = :newCurrentCents, status = :status, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateProgress(id: String, newCurrentCents: Long, status: String, updatedAt: Long)

    @Query("UPDATE goals SET name = :name, target_cents = :targetCents, status = :status, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateDetails(id: String, name: String, targetCents: Long, status: String, updatedAt: Long)

    @Query("DELETE FROM goals WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface TransactionDao {
    @Query("""
        SELECT t.* FROM transactions t
        WHERE t.account_id = :accountId AND t.amount_cents = :amount AND t.direction = :direction
          AND t.status IN ('CONFIRMED', 'PENDING_REVIEW')
          AND t.occurred_at_epoch_ms BETWEEN :start AND :end
          AND (:excludeId IS NULL OR t.id != :excludeId)
          AND NOT EXISTS (SELECT 1 FROM shopping_sessions p WHERE p.transaction_id = t.id AND p.status = 'COMPLETED')
          AND EXISTS (SELECT 1 FROM transaction_sources s WHERE s.transaction_id = t.id AND s.source_type IN ('NOTIFICATION', 'OFX', 'CSV'))
        ORDER BY t.occurred_at_epoch_ms DESC LIMIT 20
    """)
    suspend fun paymentCandidates(accountId: String, amount: Long, direction: String, start: Long, end: Long, excludeId: String?): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE status != 'MERGED' ORDER BY occurred_at_epoch_ms DESC LIMIT :limit")
    fun observeRecent(limit: Int = 50): Flow<List<TransactionEntity>>

    @Query(
        "SELECT * FROM transactions " +
            "WHERE status != 'MERGED' " +
            "AND occurred_at_epoch_ms BETWEEN :startEpochMs AND :endEpochMs " +
            "ORDER BY occurred_at_epoch_ms DESC",
    )
    fun observeNonMergedInPeriod(startEpochMs: Long, endEpochMs: Long): Flow<List<TransactionEntity>>

    @Query(
        "SELECT * FROM transactions " +
            "WHERE status != 'MERGED' " +
            "AND occurred_at_epoch_ms BETWEEN :startEpochMs AND :endEpochMs " +
            "ORDER BY occurred_at_epoch_ms DESC",
    )
    suspend fun listNonMergedInPeriod(startEpochMs: Long, endEpochMs: Long): List<TransactionEntity>

    @Query(
        "SELECT COALESCE(SUM(amount_cents), 0) FROM transactions " +
            "WHERE status = 'CONFIRMED' " +
            "AND direction = 'EXPENSE' " +
            "AND tax_deductible_kind IN ('HEALTH', 'EDUCATION', 'PGBL', 'ALIMONY_JUDICIAL') " +
            "AND occurred_at_epoch_ms BETWEEN :startEpochMs AND :endEpochMs",
    )
    fun observeDeductibleExpenseSumInPeriod(startEpochMs: Long, endEpochMs: Long): Flow<Long>

    @Query(
        "SELECT COUNT(*) FROM transactions " +
            "WHERE status != 'MERGED' " +
            "AND (:accountId IS NULL OR account_id = :accountId)",
    )
    fun observeNonMergedCount(accountId: String? = null): Flow<Int>

    @Query("SELECT * FROM transactions WHERE id IN (:ids)")
    suspend fun listByIds(ids: List<String>): List<TransactionEntity>

    @Query(
        "SELECT * FROM transactions " +
            "WHERE status != 'MERGED' " +
            "AND (:accountId IS NULL OR account_id = :accountId) " +
            "AND (:statusFilter IS NULL OR status = :statusFilter) " +
            "AND (:directionFilter IS NULL OR direction = :directionFilter) " +
            "AND (:likeQuery = '' OR counterparty_norm LIKE :likeQuery OR LOWER(counterparty_raw) LIKE :likeQuery OR LOWER(COALESCE(notes, '')) LIKE :likeQuery OR (:hasCategoryMatch = 1 AND category_id IN (:matchingCategoryIds))) " +
            "ORDER BY occurred_at_epoch_ms DESC " +
            "LIMIT :limit",
    )
    fun observeExtratoFeed(
        accountId: String?,
        statusFilter: String?,
        directionFilter: String?,
        likeQuery: String,
        hasCategoryMatch: Int,
        matchingCategoryIds: List<String>,
        limit: Int,
    ): Flow<List<TransactionEntity>>

    @Query(
        "SELECT " +
            "COUNT(*) AS total_all, " +
            "COALESCE(SUM(CASE WHEN status = 'PENDING_REVIEW' THEN 1 ELSE 0 END), 0) AS total_review, " +
            "COALESCE(SUM(CASE WHEN direction = 'INCOME' THEN 1 ELSE 0 END), 0) AS total_income, " +
            "COALESCE(SUM(CASE WHEN direction = 'EXPENSE' THEN 1 ELSE 0 END), 0) AS total_expense " +
            "FROM transactions " +
            "WHERE status != 'MERGED' " +
            "AND (:accountId IS NULL OR account_id = :accountId) " +
            "AND (:likeQuery = '' OR counterparty_norm LIKE :likeQuery OR LOWER(counterparty_raw) LIKE :likeQuery OR LOWER(COALESCE(notes, '')) LIKE :likeQuery OR (:hasCategoryMatch = 1 AND category_id IN (:matchingCategoryIds)))",
    )
    fun observeExtratoCounts(
        accountId: String?,
        likeQuery: String,
        hasCategoryMatch: Int,
        matchingCategoryIds: List<String>,
    ): Flow<ExtratoCountsRow>

    @Query(
        "SELECT * FROM transactions " +
            "WHERE status IN ('CONFIRMED', 'PENDING_REVIEW') " +
            "AND occurred_at_epoch_ms BETWEEN :startEpochMs AND :endEpochMs " +
            "ORDER BY occurred_at_epoch_ms DESC",
    )
    suspend fun listInPeriod(startEpochMs: Long, endEpochMs: Long): List<TransactionEntity>

    @Upsert
    suspend fun upsertAll(transactions: List<TransactionEntity>)

    @Query("SELECT * FROM transactions WHERE status = :status ORDER BY occurred_at_epoch_ms DESC")
    fun observeByStatus(status: String): Flow<List<TransactionEntity>>

    @Query(
        "SELECT * FROM transactions " +
            "WHERE status NOT IN ('MERGED', 'IGNORED') " +
            "AND amount_cents = :amountCents " +
            "AND direction = :direction " +
            "AND occurred_at_epoch_ms BETWEEN :minEpochMs AND :maxEpochMs",
    )
    suspend fun listProbableDuplicateCandidates(
        amountCents: Long,
        direction: String,
        minEpochMs: Long,
        maxEpochMs: Long,
    ): List<TransactionEntity>

    @Query("SELECT * FROM transactions ORDER BY occurred_at_epoch_ms DESC")
    suspend fun listAll(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): TransactionEntity?

    @Query(
        "SELECT COALESCE(SUM(amount_cents), 0) FROM transactions " +
            "WHERE direction = :direction AND status = 'CONFIRMED' " +
            "AND occurred_at_epoch_ms BETWEEN :startEpochMs AND :endEpochMs",
    )
    suspend fun sumByDirectionInPeriod(direction: String, startEpochMs: Long, endEpochMs: Long): Long

    @Query(
        "SELECT category_id, COALESCE(SUM(amount_cents), 0) AS total_cents FROM transactions " +
            "WHERE direction = 'EXPENSE' AND status = 'CONFIRMED' " +
            "AND occurred_at_epoch_ms BETWEEN :startEpochMs AND :endEpochMs " +
            "GROUP BY category_id",
    )
    suspend fun sumExpenseByCategoryInPeriod(startEpochMs: Long, endEpochMs: Long): List<CategoryTotalRow>

    @Upsert
    suspend fun upsert(transaction: TransactionEntity)

    @Query("UPDATE transactions SET status = :status, merged_into_id = :mergedIntoId, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateStatusAndMerge(id: String, status: String, mergedIntoId: String?, updatedAt: Long)

    @Query("UPDATE transactions SET category_id = :categoryId, subcategory_id = :subcategoryId, explanation_json = :explanationJson, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateCategory(
        id: String,
        categoryId: String,
        subcategoryId: String?,
        explanationJson: String?,
        updatedAt: Long,
    )

    @Query(
        "UPDATE transactions SET " +
            "account_id = :accountId, " +
            "amount_cents = :amountCents, " +
            "direction = :direction, " +
            "occurred_at_epoch_ms = :occurredAtEpochMs, " +
            "counterparty_raw = :counterpartyRaw, " +
            "counterparty_norm = :counterpartyNorm, " +
            "category_id = :categoryId, " +
            "subcategory_id = :subcategoryId, " +
            "notes = :notes, " +
            "explanation_json = :explanationJson, " +
            "tax_deductible_kind = CASE WHEN :direction = 'EXPENSE' THEN :taxDeductibleKind ELSE NULL END, " +
            "provider_tax_id = :providerTaxId, " +
            "tax_beneficiary_name = CASE WHEN :direction = 'EXPENSE' AND :taxDeductibleKind IS NOT NULL THEN :taxBeneficiaryName ELSE NULL END, " +
            "updated_at = :updatedAt " +
            "WHERE id = :id",
    )
    suspend fun updateDetails(
        id: String,
        accountId: String,
        amountCents: Long,
        direction: String,
        occurredAtEpochMs: Long,
        counterpartyRaw: String,
        counterpartyNorm: String,
        categoryId: String,
        subcategoryId: String?,
        notes: String?,
        explanationJson: String?,
        updatedAt: Long,
        taxDeductibleKind: String? = null,
        providerTaxId: String? = null,
        taxBeneficiaryName: String? = null,
    )

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: String)
}

data class ImportDuplicateSource(
    val accountId: String,
    val sourceType: String,
    val externalId: String?,
    val payloadHash: String,
)

@Dao
interface TransactionSourceDao {
    @Query("""
        SELECT t.account_id AS accountId, s.source_type AS sourceType,
            s.external_id AS externalId, s.payload_hash AS payloadHash
        FROM transaction_sources s INNER JOIN transactions t ON t.id = s.transaction_id
        WHERE (s.source_type = :sourceType AND s.external_id IN (:externalIds))
           OR (t.account_id IN (:accountIds) AND s.payload_hash IN (:payloadHashes))
    """)
    suspend fun importDuplicateSources(sourceType: String, externalIds: List<String>, accountIds: List<String>, payloadHashes: List<String>): List<ImportDuplicateSource>

    @Query("SELECT * FROM transaction_sources WHERE transaction_id = :transactionId ORDER BY ingested_at ASC")
    suspend fun listForTransaction(transactionId: String): List<TransactionSourceEntity>

    @Query("SELECT * FROM transaction_sources ORDER BY ingested_at DESC")
    suspend fun listAll(): List<TransactionSourceEntity>

    @Query("SELECT * FROM transaction_sources WHERE source_type = :sourceType AND external_id = :externalId LIMIT 1")
    suspend fun findByExternalId(sourceType: String, externalId: String): TransactionSourceEntity?

    @Query("SELECT * FROM transaction_sources WHERE transaction_id IN (:transactionIds)")
    suspend fun listForTransactions(transactionIds: List<String>): List<TransactionSourceEntity>

    @Query(
        "SELECT s.transaction_id FROM transaction_sources s " +
            "INNER JOIN transactions t ON t.id = s.transaction_id " +
            "WHERE s.payload_hash = :payloadHash AND t.account_id = :accountId " +
            "LIMIT 1",
    )
    suspend fun findTransactionIdByAccountAndPayloadHash(accountId: String, payloadHash: String): String?

    @Query("SELECT * FROM transaction_sources WHERE payload_hash = :payloadHash")
    suspend fun listByPayloadHash(payloadHash: String): List<TransactionSourceEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(source: TransactionSourceEntity)

    @Query("UPDATE transaction_sources SET transaction_id = :targetTransactionId WHERE transaction_id = :fromTransactionId")
    suspend fun reassignTransaction(fromTransactionId: String, targetTransactionId: String)
}

@Dao
interface DuplicateCandidateDao {
    @Query("""
        UPDATE duplicate_candidates SET status = 'MERGED', resolved_at = :now
        WHERE status = 'OPEN' AND ((primary_tx_id = :first AND candidate_tx_id = :second)
            OR (primary_tx_id = :second AND candidate_tx_id = :first))
    """)
    suspend fun resolveForPair(first: String, second: String, now: Long)

    @Query("SELECT * FROM duplicate_candidates WHERE status = 'OPEN' ORDER BY score_milli DESC, created_at DESC")
    fun observeOpen(): Flow<List<DuplicateCandidateEntity>>

    @Query("SELECT * FROM duplicate_candidates WHERE status = 'OPEN' ORDER BY score_milli DESC")
    suspend fun listOpen(): List<DuplicateCandidateEntity>

    @Query("SELECT * FROM duplicate_candidates WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DuplicateCandidateEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(candidate: DuplicateCandidateEntity): Long

    @Query("UPDATE duplicate_candidates SET status = :status, resolved_at = :resolvedAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, resolvedAt: Long)
}

data class ShoppingHistoryRow(
    val itemId: String,
    val sessionId: String,
    val storeName: String?,
    val label: String,
    val brandRaw: String?,
    val brandNorm: String?,
    val canonicalProductKey: String,
    val dosageMcg: Long?,
    val dosageUnit: String?,
    val massMg: Long?,
    val volumeMicroL: Long?,
    val packCount: Int?,
    val isPerKg: Boolean,
    val unitPriceCents: Long,
    val createdAt: Long,
    val pricingTier: String,
    val minQtyMilli: Long,
    val wasPurchased: Boolean,
)

@Dao
interface ShoppingSessionDao {
    @Query("SELECT * FROM shopping_session_items WHERE id = :id LIMIT 1")
    suspend fun getItemById(id: String): ShoppingSessionItemEntity?

    @Query("SELECT * FROM shopping_sessions WHERE status = 'CANCELLED' ORDER BY finished_at DESC LIMIT 1")
    fun lastCancelled(): Flow<ShoppingSessionEntity?>

    @Query("SELECT * FROM shopping_sessions WHERE status = 'OPEN' LIMIT 1")
    suspend fun current(): ShoppingSessionEntity?

    @Query("SELECT * FROM product_price_observations WHERE session_item_id = :id")
    suspend fun offersFor(id: String): List<br.com.cido.core.data.local.entity.ProductPriceObservationEntity>


    @Query("""
        SELECT * FROM shopping_sessions WHERE transaction_id IS NOT NULL AND status = 'COMPLETED'
        ORDER BY finished_at DESC LIMIT 30
    """)
    suspend fun recentPurchases(): List<ShoppingSessionEntity>

    @Query("SELECT id FROM shopping_sessions WHERE receipt_access_key = :key LIMIT 1")
    suspend fun sessionForReceipt(key: String): String?

    @Query("UPDATE product_price_observations SET product_id = :product WHERE session_item_id = :item")
    suspend fun reassignPrices(item: String, product: String)

    @Query("""
        UPDATE shopping_session_items SET reconciliation_state = 'UNCHECKED',
            receipt_gross_unit_cents = NULL, receipt_discount_cents = NULL WHERE session_id = :session
    """)
    suspend fun resetReconciliation(session: String)


    @Query("SELECT * FROM shopping_sessions WHERE transaction_id = :tx AND status = 'COMPLETED' LIMIT 1")
    suspend fun completedFor(tx: String): ShoppingSessionEntity?

    @Query("UPDATE transactions SET amount_cents = :amount, updated_at = :now WHERE id = :tx")
    suspend fun setAmount(tx: String, amount: Long, now: Long): Int

    @Query("DELETE FROM product_price_observations WHERE session_item_id = :item AND was_purchased = 1")
    suspend fun removePurchased(item: String)

    @Query("SELECT * FROM shopping_sessions WHERE status = 'OPEN' ORDER BY started_at DESC LIMIT 1")
    fun observeCurrentOpen(): Flow<ShoppingSessionEntity?>

    @Query("SELECT * FROM shopping_sessions WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ShoppingSessionEntity?

    @Query("SELECT * FROM shopping_session_items WHERE session_id = :sessionId ORDER BY created_at ASC")
    fun observeItems(sessionId: String): Flow<List<ShoppingSessionItemEntity>>

    @Query("SELECT * FROM shopping_session_items WHERE session_id = :sessionId ORDER BY created_at ASC")
    suspend fun listItems(sessionId: String): List<ShoppingSessionItemEntity>

    @Query(
        """
        SELECT
            i.id AS itemId,
            i.session_id AS sessionId,
            s.store_name AS storeName,
            i.label AS label,
            i.brand_raw AS brandRaw,
            i.brand_norm AS brandNorm,
            i.canonical_product_key AS canonicalProductKey,
            i.dosage_mcg AS dosageMcg,
            i.dosage_unit AS dosageUnit,
            i.mass_mg AS massMg,
            i.volume_micro_l AS volumeMicroL,
            i.pack_count AS packCount,
            coalesce(o.is_per_kg, i.is_per_kg) AS isPerKg,
            coalesce(o.unit_price_cents, i.unit_price_cents) AS unitPriceCents,
            coalesce(o.pricing_tier, CASE WHEN i.price_kind IN ('WHOLESALE','CLUB','STORE_CARD')
                THEN i.price_kind ELSE 'RETAIL' END) AS pricingTier,
            coalesce(o.min_qty_milli, i.min_qty_milli) AS minQtyMilli,
            coalesce(o.was_purchased, 1) AS wasPurchased,
            i.created_at AS createdAt
        FROM shopping_session_items i
        LEFT JOIN product_price_observations o ON o.session_item_id = i.id
        INNER JOIN shopping_sessions s ON s.id = i.session_id
        WHERE s.status = 'COMPLETED'
        ORDER BY i.created_at DESC
        LIMIT :limit
        """,
    )
    suspend fun getCompletedHistoryItems(limit: Int = 1000): List<ShoppingHistoryRow>

    @Query(
        """
        SELECT
            i.id AS itemId,
            i.session_id AS sessionId,
            s.store_name AS storeName,
            i.label AS label,
            i.brand_raw AS brandRaw,
            i.brand_norm AS brandNorm,
            i.canonical_product_key AS canonicalProductKey,
            i.dosage_mcg AS dosageMcg,
            i.dosage_unit AS dosageUnit,
            i.mass_mg AS massMg,
            i.volume_micro_l AS volumeMicroL,
            i.pack_count AS packCount,
            coalesce(o.is_per_kg, i.is_per_kg) AS isPerKg,
            coalesce(o.unit_price_cents, i.unit_price_cents) AS unitPriceCents,
            coalesce(o.pricing_tier, CASE WHEN i.price_kind IN ('WHOLESALE','CLUB','STORE_CARD')
                THEN i.price_kind ELSE 'RETAIL' END) AS pricingTier,
            coalesce(o.min_qty_milli, i.min_qty_milli) AS minQtyMilli,
            coalesce(o.was_purchased, 1) AS wasPurchased,
            i.created_at AS createdAt
        FROM shopping_session_items i
        LEFT JOIN product_price_observations o ON o.session_item_id = i.id
        INNER JOIN shopping_sessions s ON s.id = i.session_id
        WHERE s.status = 'COMPLETED' AND i.created_at >= :sinceEpochMs
        ORDER BY i.created_at DESC
        """,
    )
    suspend fun listCompletedHistoryItemsSince(sinceEpochMs: Long = 0L): List<ShoppingHistoryRow>

    @Query("SELECT DISTINCT brand_norm FROM shopping_session_items WHERE brand_norm IS NOT NULL AND brand_norm != ''")
    suspend fun getDistinctBrands(): List<String>

    @Upsert
    suspend fun upsertSession(session: ShoppingSessionEntity)

    @Upsert
    suspend fun upsertItem(item: ShoppingSessionItemEntity)

    @Query("UPDATE shopping_sessions SET total_cents = :totalCents WHERE id = :id")
    suspend fun updateTotal(id: String, totalCents: Long)

    @Query("UPDATE shopping_sessions SET store_name = :storeName WHERE id = :id")
    suspend fun updateStoreName(id: String, storeName: String?)

    @Query("DELETE FROM shopping_session_items WHERE id = :itemId")
    suspend fun deleteItem(itemId: String)

    @Query("UPDATE shopping_sessions SET transaction_id = :newTransactionId WHERE transaction_id = :oldTransactionId")
    suspend fun reassignTransaction(oldTransactionId: String, newTransactionId: String)

    @Query("UPDATE shopping_sessions SET total_cents = :totalCents, status = :status, transaction_id = :transactionId, finished_at = :finishedAt WHERE id = :id")
    suspend fun finalizeSession(id: String, totalCents: Long, status: String, transactionId: String?, finishedAt: Long?)
}

@Dao
interface ProductAliasDao {
    @Query("SELECT * FROM product_aliases ORDER BY created_at DESC")
    fun observeAll(): Flow<List<ProductAliasEntity>>

    @Query("SELECT * FROM product_aliases ORDER BY created_at DESC")
    suspend fun getAll(): List<ProductAliasEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ProductAliasEntity)

    @Query("DELETE FROM product_aliases WHERE (source_key = :sourceKey AND target_key = :targetKey) OR (source_key = :targetKey AND target_key = :sourceKey)")
    suspend fun deleteByPair(sourceKey: String, targetKey: String)
}

@Dao
interface MerchantRuleDao {
    @Query("SELECT * FROM merchant_rules WHERE is_enabled = 1 ORDER BY priority DESC, hit_count DESC")
    suspend fun listEnabled(): List<MerchantRuleEntity>

    @Query("SELECT * FROM merchant_rules ORDER BY source ASC, priority DESC")
    fun observeAll(): Flow<List<MerchantRuleEntity>>

    @Query("SELECT * FROM merchant_rules WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): MerchantRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: MerchantRuleEntity)

    @Query("UPDATE merchant_rules SET hit_count = hit_count + 1, updated_at = :updatedAt WHERE id = :id")
    suspend fun incrementHitCount(id: String, updatedAt: Long)

    @Query("UPDATE merchant_rules SET is_enabled = :enabled, updated_at = :updatedAt WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean, updatedAt: Long)

    @Query("DELETE FROM merchant_rules WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ImportProfileDao {
    @Query("SELECT * FROM import_profiles WHERE file_type = :fileType ORDER BY last_used_at DESC, name ASC")
    suspend fun listByFileType(fileType: String): List<ImportProfileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: ImportProfileEntity)
}

@Dao
interface NotificationAllowlistDao {
    @Query("SELECT * FROM notification_allowlist ORDER BY app_label ASC")
    fun observeAll(): Flow<List<NotificationAllowlistEntity>>

    @Query("SELECT * FROM notification_allowlist WHERE is_enabled = 1")
    suspend fun listEnabled(): List<NotificationAllowlistEntity>

    @Query("SELECT * FROM notification_allowlist WHERE package_name = :packageName LIMIT 1")
    suspend fun getByPackage(packageName: String): NotificationAllowlistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: NotificationAllowlistEntity)

    @Query("UPDATE notification_allowlist SET accepted_count = accepted_count + 1, updated_at = :updatedAt WHERE package_name = :packageName")
    suspend fun incrementAccepted(packageName: String, updatedAt: Long)

    @Query("UPDATE notification_allowlist SET review_count = review_count + 1, updated_at = :updatedAt WHERE package_name = :packageName")
    suspend fun incrementReview(packageName: String, updatedAt: Long)
}

@Dao
interface BackupHistoryDao {
    @Query("SELECT * FROM backup_history ORDER BY created_at DESC LIMIT :limit")
    fun observeRecent(limit: Int = 20): Flow<List<BackupHistoryEntity>>

    @Query("SELECT * FROM backup_history ORDER BY created_at DESC LIMIT 1")
    suspend fun getLatest(): BackupHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: BackupHistoryEntity)
}

@Dao
interface InstallmentDao {
    @Query("SELECT * FROM installment_plans ORDER BY created_at DESC")
    fun observeAllPlans(): Flow<List<InstallmentPlanEntity>>

    @Query("SELECT * FROM installment_plans ORDER BY created_at DESC")
    suspend fun listAllPlans(): List<InstallmentPlanEntity>

    @Query("SELECT * FROM installment_plans WHERE id = :id LIMIT 1")
    suspend fun getPlanById(id: String): InstallmentPlanEntity?

    @Query("SELECT * FROM installment_entries ORDER BY invoice_year_month ASC, installment_number ASC")
    fun observeAllEntries(): Flow<List<InstallmentEntryEntity>>

    @Query("SELECT * FROM installment_entries WHERE plan_id = :planId ORDER BY installment_number ASC")
    suspend fun listEntriesForPlan(planId: String): List<InstallmentEntryEntity>

    @Query("SELECT * FROM installment_entries WHERE account_id = :accountId AND invoice_year_month = :invoiceYearMonth ORDER BY installment_number ASC")
    suspend fun listEntriesForInvoice(accountId: String, invoiceYearMonth: String): List<InstallmentEntryEntity>

    @Query("SELECT * FROM installment_entries WHERE id = :id LIMIT 1")
    suspend fun getEntryById(id: String): InstallmentEntryEntity?

    @Upsert
    suspend fun upsertPlan(plan: InstallmentPlanEntity)

    @Upsert
    suspend fun upsertEntries(entries: List<InstallmentEntryEntity>)

    @Upsert
    suspend fun upsertEntry(entry: InstallmentEntryEntity)

    @Query("UPDATE installment_plans SET status = :status, updated_at = :updatedAt WHERE id = :id")
    suspend fun updatePlanStatus(id: String, status: String, updatedAt: Long)

    @Query(
        "UPDATE installment_entries SET amount_cents = :newAmountCents, updated_at = :updatedAt " +
            "WHERE plan_id = :planId AND status = 'OPEN'",
    )
    suspend fun updateOpenEntriesAmount(planId: String, newAmountCents: Long, updatedAt: Long)

    @Query(
        "UPDATE installment_entries SET status = 'CANCELED', updated_at = :updatedAt " +
            "WHERE plan_id = :planId AND status = 'OPEN'",
    )
    suspend fun cancelOpenEntriesForPlan(planId: String, updatedAt: Long)
}

@Dao
interface RecurringDao {
    @Query("SELECT * FROM recurring_bills ORDER BY status ASC, due_day ASC, name ASC")
    fun observeAllBills(): Flow<List<RecurringBillEntity>>

    @Query("SELECT * FROM recurring_bills ORDER BY due_day ASC, name ASC")
    suspend fun listAllBills(): List<RecurringBillEntity>

    @Query("SELECT * FROM recurring_bills WHERE status = 'ACTIVE'")
    suspend fun listActiveBills(): List<RecurringBillEntity>

    @Query("SELECT * FROM recurring_bills WHERE id = :id LIMIT 1")
    suspend fun getBillById(id: String): RecurringBillEntity?

    @Query("SELECT * FROM recurring_occurrences WHERE year_month = :yearMonth ORDER BY due_date_iso ASC")
    fun observeOccurrencesForMonth(yearMonth: String): Flow<List<RecurringOccurrenceEntity>>

    @Query("SELECT * FROM recurring_occurrences ORDER BY due_date_iso ASC")
    fun observeAllOccurrences(): Flow<List<RecurringOccurrenceEntity>>

    @Query("SELECT * FROM recurring_occurrences WHERE status = 'PENDING' ORDER BY due_date_iso ASC")
    suspend fun listPendingOccurrences(): List<RecurringOccurrenceEntity>

    @Query("SELECT * FROM recurring_occurrences WHERE bill_id = :billId ORDER BY due_date_iso ASC")
    suspend fun listOccurrencesForBill(billId: String): List<RecurringOccurrenceEntity>

    @Query("SELECT * FROM recurring_occurrences WHERE id = :id LIMIT 1")
    suspend fun getOccurrenceById(id: String): RecurringOccurrenceEntity?

    @Upsert
    suspend fun upsertBill(bill: RecurringBillEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOccurrenceIgnore(occurrence: RecurringOccurrenceEntity): Long

    @Upsert
    suspend fun upsertOccurrence(occurrence: RecurringOccurrenceEntity)

    @Query("UPDATE recurring_bills SET status = :status, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateBillStatus(id: String, status: String, updatedAt: Long)

    @Query(
        "UPDATE recurring_occurrences SET status = 'CANCELED', updated_at = :updatedAt " +
            "WHERE bill_id = :billId AND status = 'PENDING'",
    )
    suspend fun cancelPendingOccurrencesForBill(billId: String, updatedAt: Long)

    @Query(
        "UPDATE recurring_occurrences SET expected_amount_cents = :newAmountCents, updated_at = :updatedAt " +
            "WHERE bill_id = :billId AND status = 'PENDING'",
    )
    suspend fun updatePendingOccurrencesAmount(billId: String, newAmountCents: Long, updatedAt: Long)
}

@Dao
interface TaxYearProfileDao {
    @Query("SELECT * FROM tax_year_profiles WHERE tax_year = :taxYear LIMIT 1")
    fun observe(taxYear: Int): Flow<TaxYearProfileEntity?>

    @Query("SELECT * FROM tax_year_profiles WHERE tax_year = :taxYear LIMIT 1")
    suspend fun get(taxYear: Int): TaxYearProfileEntity?

    @Query("SELECT * FROM tax_year_profiles ORDER BY tax_year DESC")
    suspend fun listAll(): List<TaxYearProfileEntity>

    @Upsert
    suspend fun upsert(profile: TaxYearProfileEntity)
}
