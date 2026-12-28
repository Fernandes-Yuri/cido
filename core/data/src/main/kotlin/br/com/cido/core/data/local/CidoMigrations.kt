package br.com.cido.core.data.local

import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Explicit Room migrations for [CidoDatabase]. Destructive fallbacks are forbidden.
 */
object CidoMigrations {
    const val PARTIAL_UNIQUE_TX_SOURCE_EXTERNAL_ID_SQL =
        "CREATE UNIQUE INDEX IF NOT EXISTS `idx_tx_sources_source_external_unique` " +
            "ON `transaction_sources` (`source_type`, `external_id`) " +
            "WHERE `external_id` IS NOT NULL"

    const val PARTIAL_UNIQUE_CATALOG_EAN_GTIN_SQL =
        "CREATE UNIQUE INDEX IF NOT EXISTS `idx_catalog_products_ean_gtin_unique` " +
            "ON `catalog_products` (`ean_gtin`) " +
            "WHERE `ean_gtin` IS NOT NULL"

    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `accounts` (" +
                    "`id` TEXT NOT NULL, " +
                    "`name` TEXT NOT NULL, " +
                    "`account_type` TEXT NOT NULL, " +
                    "`currency` TEXT NOT NULL DEFAULT 'BRL', " +
                    "`is_archived` INTEGER NOT NULL DEFAULT 0, " +
                    "`created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`))",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_accounts_name` ON `accounts` (`name`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `categories` (" +
                    "`id` TEXT NOT NULL, " +
                    "`parent_id` TEXT, " +
                    "`name` TEXT NOT NULL, " +
                    "`kind` TEXT NOT NULL, " +
                    "`icon_key` TEXT NOT NULL, " +
                    "`sort_order` INTEGER NOT NULL, " +
                    "`is_system` INTEGER NOT NULL DEFAULT 0, " +
                    "`is_archived` INTEGER NOT NULL DEFAULT 0, " +
                    "PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`parent_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_categories_parent_kind_sort` ON `categories` (`parent_id`, `kind`, `sort_order`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `budgets` (" +
                    "`id` TEXT NOT NULL, " +
                    "`category_id` TEXT NOT NULL, " +
                    "`year_month` TEXT NOT NULL, " +
                    "`limit_cents` INTEGER NOT NULL, " +
                    "`warn_percent` INTEGER NOT NULL DEFAULT 80, " +
                    "`alert_percent` INTEGER NOT NULL DEFAULT 100, " +
                    "`updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `idx_budgets_category_month` ON `budgets` (`category_id`, `year_month`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `goals` (" +
                    "`id` TEXT NOT NULL, " +
                    "`name` TEXT NOT NULL, " +
                    "`target_cents` INTEGER NOT NULL, " +
                    "`current_cents` INTEGER NOT NULL DEFAULT 0, " +
                    "`target_date_iso` TEXT, " +
                    "`status` TEXT NOT NULL DEFAULT 'ACTIVE', " +
                    "`notes` TEXT, " +
                    "`created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`))",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_goals_status` ON `goals` (`status`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `transactions` (" +
                    "`id` TEXT NOT NULL, " +
                    "`account_id` TEXT NOT NULL, " +
                    "`category_id` TEXT NOT NULL, " +
                    "`subcategory_id` TEXT, " +
                    "`amount_cents` INTEGER NOT NULL, " +
                    "`direction` TEXT NOT NULL, " +
                    "`status` TEXT NOT NULL DEFAULT 'CONFIRMED', " +
                    "`occurred_at_epoch_ms` INTEGER NOT NULL, " +
                    "`zone_offset_minutes` INTEGER NOT NULL, " +
                    "`counterparty_raw` TEXT NOT NULL, " +
                    "`counterparty_norm` TEXT NOT NULL, " +
                    "`notes` TEXT, " +
                    "`dedupe_fingerprint` TEXT NOT NULL, " +
                    "`explanation_json` TEXT, " +
                    "`merged_into_id` TEXT, " +
                    "`created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , " +
                    "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , " +
                    "FOREIGN KEY(`subcategory_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL , " +
                    "FOREIGN KEY(`merged_into_id`) REFERENCES `transactions`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_transactions_account` ON `transactions` (`account_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_transactions_subcategory` ON `transactions` (`subcategory_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_transactions_merged_into` ON `transactions` (`merged_into_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_transactions_occurred_desc` ON `transactions` (`occurred_at_epoch_ms` DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_transactions_status_occurred_desc` ON `transactions` (`status` ASC, `occurred_at_epoch_ms` DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_transactions_category_occurred` ON `transactions` (`category_id`, `occurred_at_epoch_ms`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_transactions_amount_dir_occurred` ON `transactions` (`amount_cents`, `direction`, `occurred_at_epoch_ms`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_transactions_dedupe_fp` ON `transactions` (`dedupe_fingerprint`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `transaction_sources` (" +
                    "`id` TEXT NOT NULL, " +
                    "`transaction_id` TEXT NOT NULL, " +
                    "`source_type` TEXT NOT NULL, " +
                    "`external_id` TEXT, " +
                    "`payload_hash` TEXT NOT NULL, " +
                    "`confidence_milli` INTEGER NOT NULL DEFAULT 1000, " +
                    "`raw_metadata_json` TEXT, " +
                    "`ingested_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`transaction_id`) REFERENCES `transactions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_tx_sources_transaction` ON `transaction_sources` (`transaction_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_tx_sources_payload_hash` ON `transaction_sources` (`payload_hash`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `duplicate_candidates` (" +
                    "`id` TEXT NOT NULL, " +
                    "`primary_tx_id` TEXT NOT NULL, " +
                    "`candidate_tx_id` TEXT NOT NULL, " +
                    "`score_milli` INTEGER NOT NULL, " +
                    "`reason_code` TEXT NOT NULL, " +
                    "`status` TEXT NOT NULL DEFAULT 'OPEN', " +
                    "`created_at` INTEGER NOT NULL, " +
                    "`resolved_at` INTEGER, " +
                    "PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`primary_tx_id`) REFERENCES `transactions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                    "FOREIGN KEY(`candidate_tx_id`) REFERENCES `transactions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `idx_dup_pair_unique` ON `duplicate_candidates` (`primary_tx_id`, `candidate_tx_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_dup_candidate_tx` ON `duplicate_candidates` (`candidate_tx_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_dup_status` ON `duplicate_candidates` (`status`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `shopping_sessions` (" +
                    "`id` TEXT NOT NULL, " +
                    "`transaction_id` TEXT, " +
                    "`store_name` TEXT, " +
                    "`status` TEXT NOT NULL DEFAULT 'OPEN', " +
                    "`total_cents` INTEGER NOT NULL DEFAULT 0, " +
                    "`started_at` INTEGER NOT NULL, " +
                    "`finished_at` INTEGER, " +
                    "PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`transaction_id`) REFERENCES `transactions`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_shopping_sessions_tx` ON `shopping_sessions` (`transaction_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_shopping_sessions_status_started` ON `shopping_sessions` (`status` ASC, `started_at` DESC)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `shopping_session_items` (" +
                    "`id` TEXT NOT NULL, " +
                    "`session_id` TEXT NOT NULL, " +
                    "`label` TEXT NOT NULL, " +
                    "`unit_price_cents` INTEGER NOT NULL, " +
                    "`quantity_milli` INTEGER NOT NULL, " +
                    "`line_total_cents` INTEGER NOT NULL, " +
                    "`price_kind` TEXT NOT NULL, " +
                    "`min_qty_milli` INTEGER NOT NULL DEFAULT 1000, " +
                    "`ocr_candidates_json` TEXT, " +
                    "`created_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`session_id`) REFERENCES `shopping_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_shopping_items_session` ON `shopping_session_items` (`session_id`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `merchant_rules` (" +
                    "`id` TEXT NOT NULL, " +
                    "`pattern` TEXT NOT NULL, " +
                    "`match_type` TEXT NOT NULL, " +
                    "`category_id` TEXT NOT NULL, " +
                    "`subcategory_id` TEXT, " +
                    "`source` TEXT NOT NULL, " +
                    "`priority` INTEGER NOT NULL DEFAULT 0, " +
                    "`hit_count` INTEGER NOT NULL DEFAULT 0, " +
                    "`is_enabled` INTEGER NOT NULL DEFAULT 1, " +
                    "`updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                    "FOREIGN KEY(`subcategory_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_merchant_rules_category` ON `merchant_rules` (`category_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_merchant_rules_subcategory` ON `merchant_rules` (`subcategory_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_merchant_rules_lookup` ON `merchant_rules` (`is_enabled` ASC, `source` ASC, `priority` DESC)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `import_profiles` (" +
                    "`id` TEXT NOT NULL, " +
                    "`name` TEXT NOT NULL, " +
                    "`file_type` TEXT NOT NULL, " +
                    "`column_mapping_json` TEXT NOT NULL, " +
                    "`date_format` TEXT NOT NULL, " +
                    "`decimal_separator` TEXT NOT NULL, " +
                    "`delimiter` TEXT NOT NULL, " +
                    "`last_used_at` INTEGER, " +
                    "PRIMARY KEY(`id`))",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_import_profiles_file_type` ON `import_profiles` (`file_type`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `notification_allowlist` (" +
                    "`package_name` TEXT NOT NULL, " +
                    "`app_label` TEXT NOT NULL, " +
                    "`is_enabled` INTEGER NOT NULL DEFAULT 1, " +
                    "`accepted_count` INTEGER NOT NULL DEFAULT 0, " +
                    "`review_count` INTEGER NOT NULL DEFAULT 0, " +
                    "`updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`package_name`))",
            )

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `backup_history` (" +
                    "`id` TEXT NOT NULL, " +
                    "`operation` TEXT NOT NULL, " +
                    "`destination` TEXT NOT NULL, " +
                    "`file_name` TEXT NOT NULL, " +
                    "`sha256_hex` TEXT NOT NULL, " +
                    "`schema_version` INTEGER NOT NULL, " +
                    "`app_version` TEXT NOT NULL, " +
                    "`byte_size` INTEGER NOT NULL, " +
                    "`created_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`))",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_backup_history_created_desc` ON `backup_history` (`created_at` DESC)")
        }
    }

    val MIGRATION_2_3: Migration = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // Issue #23: drop partial unique index created outside Room @Index so schema validation succeeds.
            db.execSQL("DROP INDEX IF EXISTS `idx_tx_sources_source_external_unique`")

            db.execSQL(
                "ALTER TABLE `local_profile` ADD COLUMN `price_comparison_window` TEXT NOT NULL DEFAULT 'LAST_PURCHASE'",
            )

            db.execSQL("ALTER TABLE `shopping_session_items` ADD COLUMN `brand_raw` TEXT")
            db.execSQL("ALTER TABLE `shopping_session_items` ADD COLUMN `brand_norm` TEXT")
            db.execSQL("ALTER TABLE `shopping_session_items` ADD COLUMN `canonical_product_key` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `shopping_session_items` ADD COLUMN `dosage_mcg` INTEGER")
            db.execSQL("ALTER TABLE `shopping_session_items` ADD COLUMN `dosage_unit` TEXT")
            db.execSQL("ALTER TABLE `shopping_session_items` ADD COLUMN `mass_mg` INTEGER")
            db.execSQL("ALTER TABLE `shopping_session_items` ADD COLUMN `volume_micro_l` INTEGER")
            db.execSQL("ALTER TABLE `shopping_session_items` ADD COLUMN `pack_count` INTEGER")
            db.execSQL("ALTER TABLE `shopping_session_items` ADD COLUMN `is_per_kg` INTEGER NOT NULL DEFAULT 0")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `idx_shopping_items_canonical_created` " +
                    "ON `shopping_session_items` (`canonical_product_key` ASC, `created_at` DESC)",
            )

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `product_aliases` (" +
                    "`id` TEXT NOT NULL, " +
                    "`source_key` TEXT NOT NULL, " +
                    "`target_key` TEXT NOT NULL, " +
                    "`relation` TEXT NOT NULL, " +
                    "`known_brand_norm` TEXT, " +
                    "`created_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`))",
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `idx_product_aliases_pair_unique` " +
                    "ON `product_aliases` (`source_key`, `target_key`)",
            )
        }
    }

    val MIGRATION_3_4: Migration = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP INDEX IF EXISTS `idx_tx_sources_source_external_unique`")

            db.execSQL("ALTER TABLE `accounts` ADD COLUMN `bank_id` TEXT")
            db.execSQL("ALTER TABLE `accounts` ADD COLUMN `bank_code` TEXT")
            db.execSQL("ALTER TABLE `accounts` ADD COLUMN `external_account_ref` TEXT")
            db.execSQL("ALTER TABLE `accounts` ADD COLUMN `last_four` TEXT")
            db.execSQL("ALTER TABLE `accounts` ADD COLUMN `parent_account_id` TEXT")

            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_accounts_parent` ON `accounts` (`parent_account_id`)")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `idx_accounts_bank_last_four` " +
                    "ON `accounts` (`bank_id`, `last_four`)",
            )
        }
    }

    val MIGRATION_4_5: Migration = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP INDEX IF EXISTS `idx_tx_sources_source_external_unique`")

            db.execSQL("ALTER TABLE `accounts` ADD COLUMN `closing_day` INTEGER")
            db.execSQL("ALTER TABLE `accounts` ADD COLUMN `due_day` INTEGER")
            db.execSQL("ALTER TABLE `accounts` ADD COLUMN `closing_day_goes_to_next_invoice` INTEGER NOT NULL DEFAULT 1")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `installment_plans` (" +
                    "`id` TEXT NOT NULL, " +
                    "`account_id` TEXT NOT NULL, " +
                    "`category_id` TEXT NOT NULL, " +
                    "`description` TEXT NOT NULL, " +
                    "`total_amount_cents` INTEGER NOT NULL, " +
                    "`total_installments` INTEGER NOT NULL, " +
                    "`starting_installment` INTEGER NOT NULL DEFAULT 1, " +
                    "`purchase_date_iso` TEXT NOT NULL, " +
                    "`status` TEXT NOT NULL DEFAULT 'ACTIVE', " +
                    "`notes` TEXT, " +
                    "`created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , " +
                    "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_installment_plans_account` ON `installment_plans` (`account_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_installment_plans_category` ON `installment_plans` (`category_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_installment_plans_status` ON `installment_plans` (`status`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `installment_entries` (" +
                    "`id` TEXT NOT NULL, " +
                    "`plan_id` TEXT NOT NULL, " +
                    "`account_id` TEXT NOT NULL, " +
                    "`installment_number` INTEGER NOT NULL, " +
                    "`total_installments` INTEGER NOT NULL, " +
                    "`amount_cents` INTEGER NOT NULL, " +
                    "`invoice_year_month` TEXT NOT NULL, " +
                    "`closing_date_iso` TEXT NOT NULL, " +
                    "`due_date_iso` TEXT NOT NULL, " +
                    "`status` TEXT NOT NULL DEFAULT 'OPEN', " +
                    "`reconciled_transaction_id` TEXT, " +
                    "`paid_at_epoch_ms` INTEGER, " +
                    "`updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`plan_id`) REFERENCES `installment_plans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                    "FOREIGN KEY(`account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , " +
                    "FOREIGN KEY(`reconciled_transaction_id`) REFERENCES `transactions`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `idx_installment_entry_plan_number` " +
                    "ON `installment_entries` (`plan_id`, `installment_number`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `idx_installment_entry_account_month` " +
                    "ON `installment_entries` (`account_id`, `invoice_year_month`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `idx_installment_entry_reconciled_tx` " +
                    "ON `installment_entries` (`reconciled_transaction_id`)",
            )
        }
    }

    val MIGRATION_5_6: Migration = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP INDEX IF EXISTS `idx_tx_sources_source_external_unique`")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `recurring_bills` (" +
                    "`id` TEXT NOT NULL, " +
                    "`name` TEXT NOT NULL, " +
                    "`account_id` TEXT NOT NULL, " +
                    "`category_id` TEXT NOT NULL, " +
                    "`amount_cents` INTEGER NOT NULL, " +
                    "`frequency` TEXT NOT NULL, " +
                    "`due_day` INTEGER NOT NULL, " +
                    "`start_date_iso` TEXT NOT NULL, " +
                    "`end_date_iso` TEXT, " +
                    "`status` TEXT NOT NULL DEFAULT 'ACTIVE', " +
                    "`reminder_days_before` INTEGER, " +
                    "`notes` TEXT, " +
                    "`created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , " +
                    "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_recurring_bills_account` ON `recurring_bills` (`account_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_recurring_bills_category` ON `recurring_bills` (`category_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_recurring_bills_status` ON `recurring_bills` (`status`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `recurring_occurrences` (" +
                    "`id` TEXT NOT NULL, " +
                    "`bill_id` TEXT NOT NULL, " +
                    "`period_key` TEXT NOT NULL, " +
                    "`due_date_iso` TEXT NOT NULL, " +
                    "`year_month` TEXT NOT NULL, " +
                    "`expected_amount_cents` INTEGER NOT NULL, " +
                    "`status` TEXT NOT NULL DEFAULT 'PENDING', " +
                    "`reconciled_transaction_id` TEXT, " +
                    "`paid_at_epoch_ms` INTEGER, " +
                    "`updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`bill_id`) REFERENCES `recurring_bills`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                    "FOREIGN KEY(`reconciled_transaction_id`) REFERENCES `transactions`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `idx_recurring_occurrence_bill_period` " +
                    "ON `recurring_occurrences` (`bill_id`, `period_key`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `idx_recurring_occurrence_year_month` " +
                    "ON `recurring_occurrences` (`year_month`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `idx_recurring_occurrence_due_date` " +
                    "ON `recurring_occurrences` (`due_date_iso`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `idx_recurring_occurrence_reconciled_tx` " +
                    "ON `recurring_occurrences` (`reconciled_transaction_id`)",
            )
        }
    }

    val MIGRATION_6_7 = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP INDEX IF EXISTS idx_tx_sources_source_external_unique")
            db.execSQL("ALTER TABLE local_profile ADD COLUMN surface_atmosphere TEXT NOT NULL DEFAULT 'EDITORIAL_LIGHT'")
            db.execSQL("ALTER TABLE local_profile ADD COLUMN custom_accent_argb INTEGER")
            db.execSQL("ALTER TABLE local_profile ADD COLUMN card_style TEXT NOT NULL DEFAULT 'SOFT_ELEVATED'")
            db.execSQL("ALTER TABLE local_profile ADD COLUMN ui_density TEXT NOT NULL DEFAULT 'COMFORTABLE'")
            db.execSQL("ALTER TABLE local_profile ADD COLUMN app_icon_variant TEXT NOT NULL DEFAULT 'SLATE_INDIGO'")
            db.execSQL("ALTER TABLE local_profile ADD COLUMN dashboard_layout_json TEXT")
            db.execSQL("ALTER TABLE local_profile ADD COLUMN experience_mode TEXT NOT NULL DEFAULT 'ESSENTIAL'")
            db.execSQL("UPDATE local_profile SET surface_atmosphere = 'SLATE_DARK' WHERE theme_mode = 'DARK'")
        }
    }

    val MIGRATION_7_8: Migration = object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP INDEX IF EXISTS `idx_tx_sources_source_external_unique`")

            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `tax_deductible_kind` TEXT")
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `provider_tax_id` TEXT")
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `tax_beneficiary_name` TEXT")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `idx_transactions_tax_deductible` " +
                    "ON `transactions` (`tax_deductible_kind`, `occurred_at_epoch_ms`)",
            )

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `tax_year_profiles` (" +
                    "`tax_year` INTEGER NOT NULL, " +
                    "`taxable_income_cents` INTEGER NOT NULL DEFAULT 0, " +
                    "`use_recorded_income` INTEGER NOT NULL DEFAULT 1, " +
                    "`withheld_tax_cents` INTEGER NOT NULL DEFAULT 0, " +
                    "`dependents_count` INTEGER NOT NULL DEFAULT 0, " +
                    "`dependents_names_json` TEXT, " +
                    "`inss_official_contribution_cents` INTEGER NOT NULL DEFAULT 0, " +
                    "`updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`tax_year`))",
            )
        }
    }

    val MIGRATION_8_9: Migration = object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) = migrateCatalog(db)
    }

    val MIGRATION_9_10 = object : Migration(9, 10) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP INDEX IF EXISTS idx_tx_sources_source_external_unique")
            db.execSQL("ALTER TABLE shopping_sessions ADD COLUMN budget_cents INTEGER")
            db.execSQL("ALTER TABLE shopping_sessions ADD COLUMN planned_items_json TEXT NOT NULL DEFAULT '[]'")
            db.execSQL("ALTER TABLE local_profile ADD COLUMN market_preferences_json TEXT NOT NULL DEFAULT '{}'")
        }
    }

    val MIGRATION_10_11 = object : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // Partial unique indices are managed by CidoDatabasePartialIndexCallback on open/create
            // so Room MigrationTestHelper validates strictly against exported 11.json.
            db.execSQL("DROP INDEX IF EXISTS `idx_tx_sources_source_external_unique`")
            db.execSQL("DROP INDEX IF EXISTS `idx_catalog_products_ean_gtin_unique`")
            db.execSQL("ALTER TABLE `catalog_products` ADD COLUMN `ean_gtin` TEXT")
            db.execSQL("ALTER TABLE `shopping_session_items` ADD COLUMN `ean_gtin` TEXT")
            db.execSQL("ALTER TABLE `shopping_session_items` ADD COLUMN `store_internal_code` TEXT")
            db.execSQL("ALTER TABLE `shopping_session_items` ADD COLUMN `receipt_item_number` INTEGER")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `store_product_codes` (" +
                    "`id` TEXT NOT NULL, " +
                    "`store_norm` TEXT NOT NULL, " +
                    "`internal_code` TEXT NOT NULL, " +
                    "`product_id` TEXT NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`product_id`) REFERENCES `catalog_products`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `idx_store_product_codes_unique` " +
                    "ON `store_product_codes` (`store_norm`, `internal_code`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `idx_store_product_codes_product` " +
                    "ON `store_product_codes` (`product_id`)",
            )
        }
    }

    val ALL: Array<Migration> = arrayOf(
        MIGRATION_1_2,
        MIGRATION_2_3,
        MIGRATION_3_4,
        MIGRATION_4_5,
        MIGRATION_5_6,
        MIGRATION_6_7,
        MIGRATION_7_8,
        MIGRATION_8_9,
        MIGRATION_9_10,
        MIGRATION_10_11,
    )
}

/**
 * Ensures SQLite partial unique indices not representable directly via Room `@Index` exist on
 * both fresh creates and subsequent opens.
 */
object CidoDatabasePartialIndexCallback : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        super.onCreate(db)
        db.execSQL(CidoMigrations.PARTIAL_UNIQUE_TX_SOURCE_EXTERNAL_ID_SQL)
        db.execSQL(CidoMigrations.PARTIAL_UNIQUE_CATALOG_EAN_GTIN_SQL)
    }

    override fun onOpen(db: SupportSQLiteDatabase) {
        super.onOpen(db)
        db.execSQL(CidoMigrations.PARTIAL_UNIQUE_TX_SOURCE_EXTERNAL_ID_SQL)
        db.execSQL(CidoMigrations.PARTIAL_UNIQUE_CATALOG_EAN_GTIN_SQL)
    }
}
