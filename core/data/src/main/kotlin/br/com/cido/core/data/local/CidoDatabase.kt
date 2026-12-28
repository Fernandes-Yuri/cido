package br.com.cido.core.data.local

import br.com.cido.core.data.local.dao.CatalogDao
import br.com.cido.core.data.local.entity.CatalogProductEntity
import br.com.cido.core.data.local.entity.ProductPriceObservationEntity
import br.com.cido.core.data.local.entity.StoreProductCodeEntity
import androidx.room.Database
import androidx.room.RoomDatabase
import br.com.cido.core.data.local.dao.AccountDao
import br.com.cido.core.data.local.dao.BackupHistoryDao
import br.com.cido.core.data.local.dao.BudgetDao
import br.com.cido.core.data.local.dao.CategoryDao
import br.com.cido.core.data.local.dao.DuplicateCandidateDao
import br.com.cido.core.data.local.dao.GoalDao
import br.com.cido.core.data.local.dao.ImportProfileDao
import br.com.cido.core.data.local.dao.InstallmentDao
import br.com.cido.core.data.local.dao.LocalProfileDao
import br.com.cido.core.data.local.dao.MerchantRuleDao
import br.com.cido.core.data.local.dao.NotificationAllowlistDao
import br.com.cido.core.data.local.dao.ProductAliasDao
import br.com.cido.core.data.local.dao.RecurringDao
import br.com.cido.core.data.local.dao.ShoppingSessionDao
import br.com.cido.core.data.local.dao.TaxYearProfileDao
import br.com.cido.core.data.local.dao.TransactionDao
import br.com.cido.core.data.local.dao.TransactionSourceDao
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.BackupHistoryEntity
import br.com.cido.core.data.local.entity.BudgetEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.DuplicateCandidateEntity
import br.com.cido.core.data.local.entity.GoalEntity
import br.com.cido.core.data.local.entity.ImportProfileEntity
import br.com.cido.core.data.local.entity.InstallmentEntryEntity
import br.com.cido.core.data.local.entity.InstallmentPlanEntity
import br.com.cido.core.data.local.entity.LocalProfileEntity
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

/**
 * Primary encrypted Room database for Cido.
 *
 * Schema export is mandatory from commit #1. Destructive migration fallbacks are strictly
 * prohibited; every future schema bump must ship with an explicit Migration, exported JSON
 * under core/data/schemas/, and a SQLCipher-backed MigrationTestHelper test.
 */
@Database(
    entities = [
        LocalProfileEntity::class,
        AccountEntity::class,
        CategoryEntity::class,
        BudgetEntity::class,
        GoalEntity::class,
        TransactionEntity::class,
        TransactionSourceEntity::class,
        DuplicateCandidateEntity::class,
        ShoppingSessionEntity::class,
        CatalogProductEntity::class,
        ProductPriceObservationEntity::class,
        StoreProductCodeEntity::class,
        ShoppingSessionItemEntity::class,
        ProductAliasEntity::class,
        MerchantRuleEntity::class,
        ImportProfileEntity::class,
        NotificationAllowlistEntity::class,
        BackupHistoryEntity::class,
        InstallmentPlanEntity::class,
        InstallmentEntryEntity::class,
        RecurringBillEntity::class,
        RecurringOccurrenceEntity::class,
        TaxYearProfileEntity::class,
    ],
    version = CidoDatabase.CURRENT_SCHEMA_VERSION,
    exportSchema = true,
)
abstract class CidoDatabase : RoomDatabase() {
    abstract fun localProfileDao(): LocalProfileDao
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun budgetDao(): BudgetDao
    abstract fun goalDao(): GoalDao
    abstract fun transactionDao(): TransactionDao
    abstract fun transactionSourceDao(): TransactionSourceDao
    abstract fun duplicateCandidateDao(): DuplicateCandidateDao
    abstract fun catalogDao(): CatalogDao
    abstract fun shoppingSessionDao(): ShoppingSessionDao
    abstract fun productAliasDao(): ProductAliasDao
    abstract fun merchantRuleDao(): MerchantRuleDao
    abstract fun importProfileDao(): ImportProfileDao
    abstract fun notificationAllowlistDao(): NotificationAllowlistDao
    abstract fun backupHistoryDao(): BackupHistoryDao
    abstract fun installmentDao(): InstallmentDao
    abstract fun recurringDao(): RecurringDao
    abstract fun taxYearProfileDao(): TaxYearProfileDao

    companion object {
        const val DATABASE_NAME = "cido.db"
        const val CURRENT_SCHEMA_VERSION = 11
    }
}
