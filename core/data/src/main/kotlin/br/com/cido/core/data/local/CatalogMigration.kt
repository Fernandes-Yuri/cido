package br.com.cido.core.data.local

import androidx.sqlite.db.SupportSQLiteDatabase

internal fun migrateCatalog(db: SupportSQLiteDatabase) {
    db.execSQL("ALTER TABLE shopping_sessions ADD COLUMN subtotal_cents INTEGER")
    db.execSQL("ALTER TABLE shopping_sessions ADD COLUMN total_discount_cents INTEGER NOT NULL DEFAULT 0")
    db.execSQL("ALTER TABLE shopping_sessions ADD COLUMN paid_total_cents INTEGER")
    db.execSQL("ALTER TABLE shopping_sessions ADD COLUMN reconciliation_status TEXT NOT NULL DEFAULT 'NONE'")
    db.execSQL("ALTER TABLE shopping_sessions ADD COLUMN reconciled_at INTEGER")
    db.execSQL("ALTER TABLE shopping_sessions ADD COLUMN receipt_access_key TEXT")
    db.execSQL("ALTER TABLE shopping_session_items ADD COLUMN product_id TEXT")
    db.execSQL("ALTER TABLE shopping_session_items ADD COLUMN origin TEXT NOT NULL DEFAULT 'SHELF_OCR'")
    db.execSQL("ALTER TABLE shopping_session_items ADD COLUMN name_confidence TEXT NOT NULL DEFAULT 'HIGH'")
    db.execSQL("ALTER TABLE shopping_session_items ADD COLUMN program_name TEXT")
    db.execSQL("ALTER TABLE shopping_session_items ADD COLUMN receipt_gross_unit_cents INTEGER")
    db.execSQL("ALTER TABLE shopping_session_items ADD COLUMN receipt_discount_cents INTEGER")
    db.execSQL("ALTER TABLE shopping_session_items ADD COLUMN reconciliation_state TEXT NOT NULL DEFAULT 'UNCHECKED'")
    db.execSQL("ALTER TABLE local_profile ADD COLUMN seen_tutorials_json TEXT NOT NULL DEFAULT '[]'")
    db.execSQL("""
        CREATE TABLE catalog_products (
            id TEXT NOT NULL,
            canonical_key TEXT NOT NULL,
            display_title TEXT NOT NULL,
            brand_display TEXT,
            brand_norm TEXT,
            mass_mg INTEGER,
            volume_micro_l INTEGER,
            pack_count INTEGER,
            dosage_mcg INTEGER,
            dosage_unit TEXT,
            is_per_kg INTEGER NOT NULL,
            needs_name_review INTEGER NOT NULL,
            confirmed_by_user INTEGER NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            PRIMARY KEY(id)
        )
    """.trimIndent())
    db.execSQL("CREATE UNIQUE INDEX idx_catalog_key ON catalog_products(canonical_key)")
    db.execSQL("""
        CREATE TABLE product_price_observations (
            id TEXT NOT NULL,
            product_id TEXT NOT NULL,
            session_id TEXT,
            session_item_id TEXT,
            store_raw TEXT,
            store_norm TEXT,
            pricing_tier TEXT NOT NULL,
            program_name TEXT,
            min_qty_milli INTEGER NOT NULL DEFAULT 1000,
            unit_price_cents INTEGER NOT NULL,
            is_per_kg INTEGER NOT NULL,
            was_purchased INTEGER NOT NULL,
            source TEXT NOT NULL,
            observed_at INTEGER NOT NULL,
            PRIMARY KEY(id),
            FOREIGN KEY(product_id) REFERENCES catalog_products(id) ON DELETE NO ACTION,
            FOREIGN KEY(session_id) REFERENCES shopping_sessions(id) ON DELETE CASCADE,
            FOREIGN KEY(session_item_id) REFERENCES shopping_session_items(id) ON DELETE CASCADE
        )
    """.trimIndent())
    db.execSQL("CREATE INDEX idx_price_product ON product_price_observations(product_id, pricing_tier, observed_at DESC)")
    db.execSQL("CREATE INDEX idx_price_store ON product_price_observations(store_norm, product_id, pricing_tier, observed_at DESC)")
    db.execSQL("CREATE INDEX idx_price_session ON product_price_observations(session_id)")
    db.execSQL("CREATE INDEX idx_price_item ON product_price_observations(session_item_id)")
}
