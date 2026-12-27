package br.com.cido.core.data.local

import org.json.JSONArray
import org.json.JSONException
import androidx.sqlite.db.SupportSQLiteDatabase

internal fun migrateCatalog(db: SupportSQLiteDatabase) {
    // The open callback recreates this partial index after Room validates the schema.
    db.execSQL("DROP INDEX IF EXISTS idx_tx_sources_source_external_unique")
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
    backfillCatalog(db)
}

private data class LegacyOffer(val tier: String, val cents: Long, val minimum: Long, val perKg: Boolean)

private fun tier(kind: String): String = when (kind) {
    "WHOLESALE", "CLUB", "STORE_CARD" -> kind
    else -> "RETAIL"
}

private fun legacyOffers(selected: LegacyOffer, json: String?): Set<LegacyOffer> {
    val offers = linkedSetOf(selected)
    if (json.isNullOrBlank()) return offers
    val candidates = try {
        JSONArray(json)
    } catch (_: JSONException) {
        // Preserve the original payload and the selected price even on malformed v8 records.
        return offers
    }
    for (index in 0 until candidates.length()) {
        val row = candidates.optJSONObject(index) ?: continue
        val kind = row.optString("priceKind")
        if (kind !in setOf("REGULAR", "PER_KG", "WHOLESALE", "CLUB", "STORE_CARD")) continue
        val cents = row.opt("priceCents")?.toString()?.toLongOrNull() ?: continue
        val minimum = row.opt("minQtyMilli")?.toString()?.toLongOrNull() ?: 1000L
        if (cents > 0 && minimum > 0) {
            offers.add(LegacyOffer(tier(kind), cents, minimum, selected.perKg || kind == "PER_KG"))
        }
    }
    return offers
}

private fun backfillCatalog(db: SupportSQLiteDatabase) {
    // Pre-v3 items may have no key. Isolate them until the user confirms their identity.
    db.execSQL("""
        UPDATE shopping_session_items
        SET product_id = CASE WHEN trim(canonical_product_key) = '' THEN 'legacy:' || id
                              ELSE 'key:' || canonical_product_key END
    """.trimIndent())
    db.execSQL("""
        INSERT OR IGNORE INTO catalog_products
            (id, canonical_key, display_title, brand_display, brand_norm, mass_mg, volume_micro_l,
             pack_count, dosage_mcg, dosage_unit, is_per_kg, needs_name_review, confirmed_by_user,
             created_at, updated_at)
        SELECT product_id, CASE WHEN trim(canonical_product_key) = '' THEN product_id ELSE canonical_product_key END,
               label, brand_raw, brand_norm, mass_mg, volume_micro_l, pack_count, dosage_mcg, dosage_unit,
               is_per_kg, trim(canonical_product_key) = '', 0, created_at, created_at
        FROM shopping_session_items ORDER BY created_at DESC, id
    """.trimIndent())
    db.query("""
        SELECT i.id, i.product_id, i.session_id, s.store_name, s.status, i.created_at,
               i.price_kind, i.unit_price_cents, i.min_qty_milli, i.is_per_kg, i.ocr_candidates_json
        FROM shopping_session_items i JOIN shopping_sessions s ON s.id = i.session_id
    """.trimIndent()).use { cursor ->
        while (cursor.moveToNext()) {
            val item = cursor.getString(0)
            val store = cursor.getString(3)
            val normalized = store?.trim()?.lowercase()?.replace(Regex("\\s+"), " ")
            val kind = cursor.getString(6)
            val selected = LegacyOffer(
                tier(kind), cursor.getLong(7), cursor.getLong(8), cursor.getInt(9) != 0 || kind == "PER_KG",
            )
            val json = cursor.getString(10)
            legacyOffers(selected, json).forEachIndexed { index, offer ->
                db.execSQL("""
                    INSERT INTO product_price_observations
                        (id, product_id, session_id, session_item_id, store_raw, store_norm, pricing_tier,
                         min_qty_milli, unit_price_cents, is_per_kg, was_purchased, source, observed_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(), arrayOf(
                    "v8:$item:$index", cursor.getString(1), cursor.getString(2), item, store, normalized,
                    offer.tier, offer.minimum, offer.cents, if (offer.perKg) 1 else 0,
                    if (offer == selected && cursor.getString(4) == "COMPLETED") 1 else 0,
                    if (json.isNullOrBlank()) "MANUAL" else "SHELF_OCR", cursor.getLong(5),
                ))
            }
        }
    }
}
