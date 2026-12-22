package br.com.jotta.core.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "local_profile")
data class LocalProfileEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String = LOCAL_PROFILE_ID,
    @ColumnInfo(name = "device_uuid")
    val deviceUuid: String,
    @ColumnInfo(name = "display_name")
    val displayName: String? = null,
    @ColumnInfo(name = "theme_preset", defaultValue = "'SLATE_INDIGO'")
    val themePreset: String = "SLATE_INDIGO",
    @ColumnInfo(name = "theme_mode", defaultValue = "'SYSTEM'")
    val themeMode: String = "SYSTEM",
    @ColumnInfo(name = "dynamic_color_enabled", defaultValue = "0")
    val dynamicColorEnabled: Boolean = false,
    @ColumnInfo(name = "flag_secure_enabled", defaultValue = "1")
    val flagSecureEnabled: Boolean = true,
    @ColumnInfo(name = "biometric_lock_enabled", defaultValue = "0")
    val biometricLockEnabled: Boolean = false,
    @ColumnInfo(name = "biometric_grace_seconds", defaultValue = "60")
    val biometricGraceSeconds: Int = 60,
    @ColumnInfo(name = "ocr_price_preference", defaultValue = "'ASK'")
    val ocrPricePreference: String = "ASK",
    @ColumnInfo(name = "price_comparison_window", defaultValue = "'LAST_PURCHASE'")
    val priceComparisonWindow: String = "LAST_PURCHASE",
    @ColumnInfo(name = "hide_balances_default", defaultValue = "0")
    val hideBalancesDefault: Boolean = false,
    @ColumnInfo(name = "onboarding_completed_at")
    val onboardingCompletedAt: Long? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
) {
    companion object {
        const val LOCAL_PROFILE_ID = "local"
    }
}
