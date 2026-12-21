package br.com.jotta.core.data.local

import androidx.room.withTransaction
import br.com.jotta.core.data.local.entity.AccountEntity
import br.com.jotta.core.data.local.entity.CategoryEntity
import br.com.jotta.core.data.local.entity.LocalProfileEntity
import br.com.jotta.core.domain.catalog.DefaultPfCategories
import br.com.jotta.core.domain.model.AccountType
import br.com.jotta.core.domain.model.EntityId
import br.com.jotta.core.domain.model.OcrPricePreference
import br.com.jotta.core.domain.model.SecurityDefaults
import br.com.jotta.core.domain.model.ThemeMode
import br.com.jotta.core.domain.model.ThemePreset

/**
 * Idempotent initial seed for a freshly created or migrated [JotaDatabase].
 * Inserts the local profile, default checking account and canonical 2-level PF categories.
 */
object JotaInitialSeeder {
    const val DEFAULT_ACCOUNT_ID = "acc_default_checking"

    suspend fun seedIfNeeded(
        db: JotaDatabase,
        nowEpochMs: Long = System.currentTimeMillis(),
    ) {
        db.withTransaction {
            val existingProfile = db.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)
            if (existingProfile == null) {
                db.localProfileDao().upsert(
                    LocalProfileEntity(
                        id = LocalProfileEntity.LOCAL_PROFILE_ID,
                        deviceUuid = EntityId.newUuidV4(),
                        displayName = null,
                        themePreset = ThemePreset.SLATE_INDIGO.name,
                        themeMode = ThemeMode.SYSTEM.name,
                        dynamicColorEnabled = false,
                        flagSecureEnabled = true,
                        biometricLockEnabled = false,
                        biometricGraceSeconds = SecurityDefaults.DEFAULT_BIOMETRIC_GRACE_SECONDS,
                        ocrPricePreference = OcrPricePreference.ASK.name,
                        hideBalancesDefault = false,
                        onboardingCompletedAt = null,
                        createdAt = nowEpochMs,
                        updatedAt = nowEpochMs,
                    ),
                )
            }

            db.accountDao().insertIgnore(
                AccountEntity(
                    id = DEFAULT_ACCOUNT_ID,
                    name = "Conta Principal",
                    accountType = AccountType.CHECKING.name,
                    currency = "BRL",
                    isArchived = false,
                    createdAt = nowEpochMs,
                    updatedAt = nowEpochMs,
                ),
            )

            // Insert parents before children to satisfy self-referencing FK.
            val orderedCategories = (DefaultPfCategories.topLevel() +
                DefaultPfCategories.ALL.filter { it.parentId != null })
                .map { seed ->
                    CategoryEntity(
                        id = seed.id,
                        parentId = seed.parentId,
                        name = seed.name,
                        kind = seed.kind.name,
                        iconKey = seed.iconKey,
                        sortOrder = seed.sortOrder,
                        isSystem = seed.isSystem,
                        isArchived = false,
                    )
                }
            db.categoryDao().insertAllIgnore(orderedCategories)
        }
    }
}
