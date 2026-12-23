package br.com.jotta.core.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import br.com.jotta.core.data.local.dao.AccountDao
import br.com.jotta.core.data.local.dao.BackupHistoryDao
import br.com.jotta.core.data.local.dao.BudgetDao
import br.com.jotta.core.data.local.dao.CategoryDao
import br.com.jotta.core.data.local.dao.DuplicateCandidateDao
import br.com.jotta.core.data.local.dao.GoalDao
import br.com.jotta.core.data.local.dao.ImportProfileDao
import br.com.jotta.core.data.local.dao.InstallmentDao
import br.com.jotta.core.data.local.dao.LocalProfileDao
import br.com.jotta.core.data.local.dao.MerchantRuleDao
import br.com.jotta.core.data.local.dao.NotificationAllowlistDao
import br.com.jotta.core.data.local.dao.ProductAliasDao
import br.com.jotta.core.data.local.dao.RecurringDao
import br.com.jotta.core.data.local.dao.ShoppingSessionDao
import br.com.jotta.core.data.local.dao.TransactionDao
import br.com.jotta.core.data.local.dao.TransactionSourceDao
import br.com.jotta.core.data.local.entity.AccountEntity
import br.com.jotta.core.data.local.entity.BackupHistoryEntity
import br.com.jotta.core.data.local.entity.BudgetEntity
import br.com.jotta.core.data.local.entity.CategoryEntity
import br.com.jotta.core.data.local.entity.DuplicateCandidateEntity
import br.com.jotta.core.data.local.entity.GoalEntity
import br.com.jotta.core.data.local.entity.ImportProfileEntity
import br.com.jotta.core.data.local.entity.InstallmentEntryEntity
import br.com.jotta.core.data.local.entity.InstallmentPlanEntity
import br.com.jotta.core.data.local.entity.LocalProfileEntity
import br.com.jotta.core.data.local.entity.MerchantRuleEntity
import br.com.jotta.core.data.local.entity.NotificationAllowlistEntity
import br.com.jotta.core.data.local.entity.ProductAliasEntity
import br.com.jotta.core.data.local.entity.RecurringBillEntity
import br.com.jotta.core.data.local.entity.RecurringOccurrenceEntity
import br.com.jotta.core.data.local.entity.ShoppingSessionEntity
import br.com.jotta.core.data.local.entity.ShoppingSessionItemEntity
import br.com.jotta.core.data.local.entity.TransactionEntity
import br.com.jotta.core.data.local.entity.TransactionSourceEntity

/**
 * Primary encrypted Room database for Jota.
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
    ],
    version = JotaDatabase.CURRENT_SCHEMA_VERSION,
    exportSchema = true,
)
abstract class JotaDatabase : RoomDatabase() {
    abstract fun localProfileDao(): LocalProfileDao
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun budgetDao(): BudgetDao
    abstract fun goalDao(): GoalDao
    abstract fun transactionDao(): TransactionDao
    abstract fun transactionSourceDao(): TransactionSourceDao
    abstract fun duplicateCandidateDao(): DuplicateCandidateDao
    abstract fun shoppingSessionDao(): ShoppingSessionDao
    abstract fun productAliasDao(): ProductAliasDao
    abstract fun merchantRuleDao(): MerchantRuleDao
    abstract fun importProfileDao(): ImportProfileDao
    abstract fun notificationAllowlistDao(): NotificationAllowlistDao
    abstract fun backupHistoryDao(): BackupHistoryDao
    abstract fun installmentDao(): InstallmentDao
    abstract fun recurringDao(): RecurringDao

    companion object {
        const val DATABASE_NAME = "jota.db"
        const val CURRENT_SCHEMA_VERSION = 6
    }
}
