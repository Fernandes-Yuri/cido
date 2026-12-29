package br.com.cido.core.data.local

import br.com.cido.core.data.repository.PurchaseEditor
import br.com.cido.core.data.repository.PurchaseEdit
import br.com.cido.core.domain.receipt.FullReceiptItemParser
import br.com.cido.core.data.catalog.BrEanSeedIndex
import br.com.cido.core.data.local.entity.CatalogProductEntity
import br.com.cido.core.data.local.entity.ProductPriceObservationEntity
import br.com.cido.core.data.local.entity.StoreProductCodeEntity
import android.database.sqlite.SQLiteConstraintException
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.BudgetEntity
import br.com.cido.core.data.local.entity.GoalEntity
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.data.local.entity.ProductAliasEntity
import br.com.cido.core.data.local.entity.RecurringBillEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.local.entity.TaxYearProfileEntity
import br.com.cido.core.data.local.entity.TransactionSourceEntity
import br.com.cido.core.data.repository.IngestResult
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.DuplicateStatus
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.recurring.RecurrenceSeriesStatus
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CidoDatabaseMigrationSmokeTest {
    private val testDbName = "cido-migration-v1-v2.db"
    private val testPassphrase = "synthetic-ci-passphrase-v1".toByteArray(StandardCharsets.UTF_8)

    init {
        CidoDatabaseFactory.ensureSqlCipherLoaded()
    }

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CidoDatabase::class.java,
        emptyList(),
        SupportOpenHelperFactory(testPassphrase.copyOf()),
    )

    @After
    fun cleanup() {
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(testDbName)
    }

    @Test
    fun allLegacySchemasMigrateToV11WithSqlCipher() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (version in 1..10) {
            val name = "cido-chain-$version-11.db"
            context.deleteDatabase(name)
            try {
                helper.createDatabase(name, version).close()
                helper.runMigrationsAndValidate(name, 11, true, *CidoMigrations.ALL).close()
            } finally {
                context.deleteDatabase(name)
            }
        }
    }

    @Test
    fun migrateV10ToV11WithSqlCipher_preservesDataAndEnforcesPartialEanAndStoreScopedCodes() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "cido-migration-v10-v11.db"
        context.deleteDatabase(name)
        val baseTime = 1_766_900_000_000L
        try {
            helper.createDatabase(name, 10).use { db ->
                db.execSQL(CidoMigrations.PARTIAL_UNIQUE_TX_SOURCE_EXTERNAL_ID_SQL)
                db.execSQL(
                    """
                    INSERT INTO catalog_products (
                        id, canonical_key, display_title, is_per_kg, needs_name_review,
                        confirmed_by_user, created_at, updated_at
                    ) VALUES ('prod_v10_1', 'arroz|m:5000000', 'Arroz 5kg', 0, 0, 1, $baseTime, $baseTime)
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO shopping_sessions (id, store_name, status, started_at)
                    VALUES ('sess_v10_1', 'Mercado Norte', 'COMPLETED', $baseTime)
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO shopping_session_items (
                        id, session_id, label, unit_price_cents, quantity_milli, line_total_cents,
                        price_kind, canonical_product_key, created_at, product_id
                    ) VALUES (
                        'item_v10_1', 'sess_v10_1', 'Arroz 5kg', 2790, 1000, 2790,
                        'REGULAR', 'arroz|m:5000000', $baseTime, 'prod_v10_1'
                    )
                    """.trimIndent(),
                )
            }

            helper.runMigrationsAndValidate(name, 11, true, CidoMigrations.MIGRATION_10_11).close()

            val db = CidoDatabaseFactory.open(context, testPassphrase.copyOf(), name)
            try {
                val preservedProduct = requireNotNull(db.catalogDao().product("arroz|m:5000000"))
                assertNull(preservedProduct.eanGtin)
                val preservedItem = db.shoppingSessionDao().listItems("sess_v10_1").single()
                assertNull(preservedItem.eanGtin)
                assertNull(preservedItem.storeInternalCode)
                assertNull(preservedItem.receiptItemNumber)

                // Multiple NULL ean_gtin rows are allowed by partial unique index.
                val bulkA = CatalogProductEntity(
                    id = "prod_bulk_a", canonicalKey = "banana prata|kg=1", displayTitle = "Banana Prata",
                    isPerKg = true, needsNameReview = false, confirmedByUser = true,
                    createdAt = baseTime, updatedAt = baseTime, eanGtin = null,
                )
                val bulkB = CatalogProductEntity(
                    id = "prod_bulk_b", canonicalKey = "maca gala|kg=1", displayTitle = "Maçã Gala",
                    isPerKg = true, needsNameReview = false, confirmedByUser = true,
                    createdAt = baseTime, updatedAt = baseTime, eanGtin = null,
                )
                db.catalogDao().save(bulkA)
                db.catalogDao().save(bulkB)
                assertEquals(3, db.catalogDao().countProducts())

                // Duplicate non-null ean_gtin must fail via partial unique index.
                db.catalogDao().save(preservedProduct.copy(eanGtin = "7891000100103"))
                assertEquals("prod_v10_1", db.catalogDao().findByEanGtin("7891000100103")?.id)
                var duplicateRejected = false
                try {
                    db.openHelper.writableDatabase.execSQL(
                        """
                        INSERT INTO catalog_products (
                            id, canonical_key, display_title, is_per_kg, needs_name_review,
                            confirmed_by_user, created_at, updated_at, ean_gtin
                        ) VALUES ('prod_dup_ean', 'outro|m:1000', 'Dup', 0, 0, 0, $baseTime, $baseTime, '7891000100103')
                        """.trimIndent(),
                    )
                } catch (_: SQLiteConstraintException) {
                    duplicateRejected = true
                }
                assertTrue("Expected partial unique index to reject duplicate non-null ean_gtin", duplicateRejected)

                // Same internal_code 4011 allowed across different stores, scoped cleanly.
                db.catalogDao().upsertStoreProductCode(
                    StoreProductCodeEntity("spc_norte", "mercado norte", "4011", bulkA.id, baseTime),
                )
                db.catalogDao().upsertStoreProductCode(
                    StoreProductCodeEntity("spc_sul", "mercado sul", "4011", bulkB.id, baseTime),
                )
                assertEquals(bulkA.id, db.catalogDao().findProductByStoreCode("mercado norte", "4011")?.id)
                assertEquals(bulkB.id, db.catalogDao().findProductByStoreCode("mercado sul", "4011")?.id)
                assertNull(db.catalogDao().findProductByStoreCode("mercado oeste", "4011"))

                // Deleting parent catalog_product cascades to store_product_codes.
                db.openHelper.writableDatabase.execSQL("DELETE FROM catalog_products WHERE id = 'prod_bulk_b'")
                assertNull(db.catalogDao().findStoreProductCode("mercado sul", "4011"))
                assertNotNull(db.catalogDao().findStoreProductCode("mercado norte", "4011"))
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun draftSurvivesCancelAndOnlyOneConfirmationCreatesAnExpense() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "cido-draft-v10.db"
        context.deleteDatabase(name)
        try {
            val db = CidoDatabaseFactory.open(context, testPassphrase.copyOf(), name)
            try {
                CidoInitialSeeder.seedIfNeeded(db)
                val editor = PurchaseEditor(db)
                val dao = db.shoppingSessionDao()
                dao.upsertSession(ShoppingSessionEntity(id = "draft", startedAt = 1L))
                editor.budget("draft", 2000L)
                val plan = """[{"name":"Azeitonas"}]"""
                editor.plan("draft", plan)
                val initial = ShoppingSessionItemEntity(
                    id = "a", sessionId = "draft", label = "Azeitonas de 300 g", unitPriceCents = 899L,
                    quantityMilli = 1000L, lineTotalCents = 899L, priceKind = "REGULAR", createdAt = 1L,
                )
                dao.upsertItem(initial)
                val edit = PurchaseEdit(initial.label, null, 2000L, 899L, "REGULAR", null, false)
                editor.editDraft(initial, edit)
                val removed = editor.remove(dao.listItems("draft").single())
                assertEquals(0L, dao.current()?.totalCents)
                assertTrue(dao.offersFor("a").isEmpty())
                editor.undo(removed)
                assertFalse(dao.offersFor("a").single().wasPurchased)
                dao.finalizeSession("draft", 1798L, "CANCELLED", null, 2L)
                val repo = CidoRepository(db)
                suspend fun finish() = repo.finalizeShoppingSession("draft", CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    DefaultPfCategories.ALIMENTACAO.id, null)
                assertNull(finish())
                editor.restore("draft")
                val restored = requireNotNull(dao.current())
                assertEquals(plan, restored.plannedItemsJson)
                assertEquals(2000L, restored.budgetCents)
                assertEquals(1798L, restored.totalCents)
                assertNull(restored.transactionId)
                val completedId = finish()
                assertNotNull(completedId)
                assertTrue(dao.offersFor("a").single().wasPurchased)
                assertEquals(completedId, finish())
                assertTrue(runCatching { editor.undo(removed) }.isFailure)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun copyOnUseEanSeed_keepsInitialDbEmpty_andHandlesSameEanShrinkflation() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "cido-copy-on-use-ean.db"
        context.deleteDatabase(name)
        val baseTime = 1_766_950_000_000L
        try {
            val db = CidoDatabaseFactory.open(context, testPassphrase.copyOf(), name)
            try {
                CidoInitialSeeder.seedIfNeeded(db, nowEpochMs = baseTime)
                val seedCatalog = BrEanSeedIndex.fromContextAssets(context)
                val repo = CidoRepository(db)

                // Looking up offline seed does NOT bloat SQLCipher catalog_products.
                assertEquals(0, db.catalogDao().countProducts())
                val seedHit = requireNotNull(seedCatalog.lookupByCode("7896005800027"))
                assertEquals("3 Corações", seedHit.brandDisplay)
                assertEquals(250_000L, seedHit.massMg)
                assertEquals(0, db.catalogDao().countProducts())

                // First real use materializes exactly 1 row (copy-on-use).
                val first = requireNotNull(
                    repo.resolveOrMaterializeByEan(
                        rawEanOrGtin = "7896005800027",
                        eanSeedCatalog = seedCatalog,
                        nowEpochMs = baseTime,
                    ),
                )
                assertEquals("7896005800027", first.eanGtin)
                assertEquals(250_000L, first.massMg)
                assertEquals(1, db.catalogDao().countProducts())

                // Same EAN with smaller observed physical measure (shrinkflation 250g -> 200g):
                // old 250g row keeps history with eanGtin detached; new 200g row owns eanGtin.
                val shrunk = requireNotNull(
                    repo.resolveOrMaterializeByEan(
                        rawEanOrGtin = "7896005800027",
                        eanSeedCatalog = seedCatalog,
                        observedLabel = "Café Torrado e Moído 200g",
                        nowEpochMs = baseTime + 1_000L,
                    ),
                )
                assertEquals(2, db.catalogDao().countProducts())
                assertEquals("7896005800027", shrunk.eanGtin)
                assertEquals(200_000L, shrunk.massMg)
                assertEquals(shrunk.id, db.catalogDao().findByEanGtin("7896005800027")?.id)
                val oldRow = requireNotNull(db.catalogDao().product(first.canonicalKey))
                assertNull(oldRow.eanGtin)
                assertEquals(250_000L, oldRow.massMg)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun storeInternalCodeLearning_translatesRepurchaseInSameStore_andBlocksScale20To29FromGlobalEan() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "cido-store-code-learning.db"
        context.deleteDatabase(name)
        val baseTime = 1_767_000_000_000L
        try {
            val db = CidoDatabaseFactory.open(context, testPassphrase.copyOf(), name)
            try {
                CidoInitialSeeder.seedIfNeeded(db, nowEpochMs = baseTime)
                val repo = CidoRepository(db)
                val editor = PurchaseEditor(db)
                val sessionDao = db.shoppingSessionDao()

                // 1. User creates open session at "Mercado Bairro" with estimated 1,000 kg Banana Prata.
                sessionDao.upsertSession(
                    ShoppingSessionEntity(
                        id = "s_bairro_1",
                        storeName = "Mercado Bairro",
                        status = "OPEN",
                        totalCents = 0L,
                        startedAt = baseTime,
                    ),
                )
                editor.addDraft(
                    "s_bairro_1",
                    PurchaseEdit(
                        title = "Banana Prata",
                        brand = null,
                        quantity = 1_000L,
                        price = 990L,
                        kind = "PER_KG",
                        program = null,
                        perKg = true,
                    ),
                )
                val txId = requireNotNull(
                    repo.finalizeShoppingSession(
                        sessionId = "s_bairro_1",
                        accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                        categoryId = DefaultPfCategories.ALIMENTACAO.id,
                        subcategoryId = null,
                        nowEpochMs = baseTime + 1_000L,
                    ),
                )
                val before = requireNotNull(editor.load(txId))

                // 2. Reconcile receipt with bulk Banana (internal code 4011, 1,140 kg) + scale 20..29 item.
                val scaleCode = "201234001490"
                val checkDigit = run {
                    var sum = 0
                    for (i in scaleCode.indices) {
                        val digit = scaleCode[i] - '0'
                        val posFromRight = scaleCode.length - i
                        sum += digit * if (posFromRight % 2 == 1) 3 else 1
                    }
                    (10 - (sum % 10)) % 10
                }
                val validScaleBarcode = "$scaleCode$checkDigit"
                val receipt1 = FullReceiptItemParser.parse(
                    """
                    MERCADO BAIRRO
                    001 4011 BAN PRATA 1,140 KG X 9,90 11,29
                    002 $validScaleBarcode QJO PRATO FAT 0,300 KG X 49,67 14,90
                    Valor a pagar R$ 26,19
                    """.trimIndent(),
                )
                editor.applyReceipt(before, receipt1, null)

                val after = requireNotNull(editor.load(txId))
                assertEquals(2_619L, db.transactionDao().getById(txId)?.amountCents)
                val bananaItem = after.items.first { it.label == "Banana Prata" }
                assertEquals(1_140L, bananaItem.quantityMilli)
                assertEquals(1_129L, bananaItem.lineTotalCents)
                assertNull(bananaItem.eanGtin)
                assertEquals("4011", bananaItem.storeInternalCode)
                assertEquals("MATCHED", bananaItem.reconciliationState)

                // Scale barcode 20..29 NEVER enters catalog_products.ean_gtin.
                val cheeseItem = after.items.first { it.storeInternalCode == "1234" }
                assertNull(cheeseItem.eanGtin)
                assertNull(db.catalogDao().findByEanGtin(validScaleBarcode))

                // 3. Repurchase at SAME store translates internal code 4011 automatically.
                val receipt2 = FullReceiptItemParser.parse(
                    """
                    MERCADO BAIRRO
                    001 4011 PROD HORTIFRUTI 1,000 KG X 9,90 9,90
                    Valor a pagar R$ 9,90
                    """.trimIndent(),
                )
                val (enrichedSameStore, learnedSame) = editor.enrichReceiptForStore("Mercado Bairro", receipt2)
                assertEquals("Banana Prata", enrichedSameStore.items.single().rawDescription)
                assertEquals(bananaItem.productId, learnedSame["4011"])

                // 4. Different store does NOT cross-contaminate internal code 4011.
                val (enrichedOtherStore, learnedOther) = editor.enrichReceiptForStore("Outro Mercado", receipt2)
                assertEquals("PROD HORTIFRUTI", enrichedOtherStore.items.single().rawDescription)
                assertTrue(learnedOther.isEmpty())
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migrateV8ToV9_preservesItemsAndDistinctPrices() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "cido-catalog-v9.db"
        val candidates = """[
            {"priceKind":"REGULAR","priceCents":800,"minQtyMilli":1000},
            {"priceKind":"WHOLESALE","priceCents":650,"minQtyMilli":3000},
            {"priceKind":"CLUB","priceCents":700},
            {"priceKind":"STRIKETHROUGH_OLD","priceCents":900}
        ]"""
        context.deleteDatabase(name)
        try {
            helper.createDatabase(name, 8).use { db ->
                db.execSQL(CidoMigrations.PARTIAL_UNIQUE_TX_SOURCE_EXTERNAL_ID_SQL)
                db.execSQL("""
                    INSERT INTO shopping_sessions(id, store_name, status, started_at)
                    VALUES ('s', ' Loja   A ', 'COMPLETED', 1)
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO shopping_session_items
                        (id, session_id, label, unit_price_cents, quantity_milli, line_total_cents,
                         price_kind, canonical_product_key, ocr_candidates_json, created_at)
                    VALUES ('a','s','Arroz',800,1000,800,'REGULAR','arroz',?,2),
                           ('b','s','Arroz',810,1000,810,'REGULAR','arroz','broken',3)
                """.trimIndent(), arrayOf(candidates))
            }
            helper.runMigrationsAndValidate(name, 9, true, CidoMigrations.MIGRATION_8_9).use { db ->
                db.query("""
                    SELECT count(*), sum(was_purchased), count(DISTINCT product_id), max(min_qty_milli)
                    FROM product_price_observations WHERE store_norm = 'loja a'
                """.trimIndent()).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(4, it.getInt(0))
                    assertEquals(2, it.getInt(1))
                    assertEquals(1, it.getInt(2))
                    assertEquals(3000L, it.getLong(3))
                }
                db.query("""
                    SELECT i.ocr_candidates_json, i.reconciliation_state FROM shopping_session_items i
                    JOIN catalog_products p ON p.id = i.product_id WHERE i.id = 'a'
                """.trimIndent()).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(candidates, it.getString(0))
                    assertEquals("UNCHECKED", it.getString(1))
                }
                db.execSQL("PRAGMA foreign_keys = ON")
                db.execSQL("DELETE FROM shopping_session_items WHERE id = 'a'")
                db.query("SELECT session_item_id FROM product_price_observations").use {
                    assertEquals(1, it.count)
                    assertTrue(it.moveToFirst())
                    assertEquals("b", it.getString(0))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migrateV1ToV2WithSqlCipher_preservesProfile_seedsIdempotently_andEnforcesIntegrity() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        helper.createDatabase(testDbName, 1).use { sqliteDb ->
            sqliteDb.execSQL(
                """
                INSERT INTO local_profile (
                    id, device_uuid, display_name, theme_preset, theme_mode,
                    dynamic_color_enabled, flag_secure_enabled, biometric_lock_enabled,
                    biometric_grace_seconds, ocr_price_preference, hide_balances_default,
                    onboarding_completed_at, created_at, updated_at
                ) VALUES (
                    'local', '00000000-0000-4000-8000-000000000001', 'Yuri', 'DEEP_EMERALD', 'DARK',
                    0, 1, 0,
                    60, 'ASK', 0,
                    NULL, 1766335000000, 1766335000000
                )
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(
            testDbName,
            2,
            true,
            CidoMigrations.MIGRATION_1_2,
        ).close()

        helper.runMigrationsAndValidate(
            testDbName,
            3,
            true,
            CidoMigrations.MIGRATION_2_3,
        ).close()

        helper.runMigrationsAndValidate(
            testDbName,
            4,
            true,
            CidoMigrations.MIGRATION_3_4,
        ).close()

        helper.runMigrationsAndValidate(
            testDbName,
            5,
            true,
            CidoMigrations.MIGRATION_4_5,
        ).close()

        helper.runMigrationsAndValidate(
            testDbName,
            6,
            true,
            CidoMigrations.MIGRATION_5_6,
        ).close()

        val dbFile = context.getDatabasePath(testDbName)
        val header = dbFile.inputStream().use { stream ->
            val buffer = ByteArray(16)
            stream.read(buffer)
            String(buffer, StandardCharsets.US_ASCII)
        }
        assertFalse(
            "Database file header must be encrypted by SQLCipher, not plaintext SQLite",
            header.startsWith("SQLite format 3"),
        )

        val db = CidoDatabaseFactory.open(
            context = context,
            passphrase = testPassphrase,
            databaseName = testDbName,
        )
        try {
            val profile = db.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)
            assertNotNull(profile)
            assertEquals("Yuri", profile?.displayName)
            assertEquals("DEEP_EMERALD", profile?.themePreset)
            assertEquals(true, profile?.flagSecureEnabled)
            assertEquals(60, profile?.biometricGraceSeconds)

            // Idempotent initial seed
            CidoInitialSeeder.seedIfNeeded(db, nowEpochMs = 1_766_335_000_000L)
            CidoInitialSeeder.seedIfNeeded(db, nowEpochMs = 1_766_335_100_000L)
            assertEquals(1, db.accountDao().listActive().size)
            assertEquals(DefaultPfCategories.ALL.size, db.categoryDao().listAll().size)

            val repo = CidoRepository(db)
            val baseTime = 1_766_335_000_000L

            // Create OCR shopping session and finalize into consolidated transaction
            val sessionId = EntityId.newUuidV4()
            db.shoppingSessionDao().upsertSession(
                ShoppingSessionEntity(
                    id = sessionId,
                    storeName = "Supermercado Exemplo",
                    startedAt = baseTime,
                ),
            )
            db.shoppingSessionDao().upsertItem(
                ShoppingSessionItemEntity(
                    id = EntityId.newUuidV4(),
                    sessionId = sessionId,
                    label = "Cafe 500g",
                    unitPriceCents = 1_890L,
                    quantityMilli = 2_000L,
                    lineTotalCents = 3_780L,
                    priceKind = "REGULAR",
                    createdAt = baseTime,
                ),
            )
            val ocrTxId = repo.finalizeShoppingSession(
                sessionId = sessionId,
                accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                categoryId = DefaultPfCategories.ALIMENTACAO.id,
                subcategoryId = DefaultPfCategories.ALIMENTACAO_MERCADO.id,
                nowEpochMs = baseTime,
            )
            assertNotNull(ocrTxId)

            // Partial unique index rejects duplicate non-null (OFX, FITID)
            val ofxInsert = repo.ingestTransaction(
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 3_780L,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = baseTime + 3_600_000L,
                    counterpartyRaw = "CBLC VAREJO MATRIZ",
                    sourceType = SourceType.OFX,
                    externalId = "FITID-ABC",
                    payloadHash = "hash-ofx-1",
                ),
                nowEpochMs = baseTime + 3_600_000L,
            )
            assertTrue(ofxInsert is IngestResult.Inserted)
            val insertedOfx = ofxInsert as IngestResult.Inserted
            assertEquals(1, insertedOfx.duplicateCandidatesCreated)

            var constraintRejected = false
            try {
                db.transactionSourceDao().insert(
                    TransactionSourceEntity(
                        id = EntityId.newUuidV4(),
                        transactionId = insertedOfx.transactionId,
                        sourceType = SourceType.OFX.name,
                        externalId = "FITID-ABC",
                        payloadHash = "hash-ofx-different",
                        ingestedAt = baseTime + 4_000_000L,
                    ),
                )
            } catch (e: RuntimeException) {
                constraintRejected = e is SQLiteConstraintException ||
                    e.javaClass.simpleName == "SQLiteConstraintException" ||
                    e.cause is SQLiteConstraintException ||
                    (e.message?.contains("UNIQUE constraint failed", ignoreCase = true) == true)
                if (!constraintRejected) throw e
            }
            assertTrue("Partial unique index must reject duplicate (OFX, FITID)", constraintRejected)

            // Multiple NULL external_id values are allowed
            db.transactionSourceDao().insert(
                TransactionSourceEntity(
                    id = EntityId.newUuidV4(),
                    transactionId = insertedOfx.transactionId,
                    sourceType = SourceType.CSV.name,
                    externalId = null,
                    payloadHash = "hash-csv-null-1",
                    ingestedAt = baseTime + 4_000_000L,
                ),
            )
            db.transactionSourceDao().insert(
                TransactionSourceEntity(
                    id = EntityId.newUuidV4(),
                    transactionId = insertedOfx.transactionId,
                    sourceType = SourceType.CSV.name,
                    externalId = null,
                    payloadHash = "hash-csv-null-2",
                    ingestedAt = baseTime + 4_000_000L,
                ),
            )

            // Atomic merge keeps banking tx canonical and preserves OCR provenance & session link
            val openDups = db.duplicateCandidateDao().listOpen()
            assertEquals(1, openDups.size)
            val merged = repo.mergeDuplicatePair(
                duplicateCandidateId = openDups.first().id,
                keepPrimary = false,
                nowEpochMs = baseTime + 5_000_000L,
            )
            assertTrue(merged)
            val absorbedOcr = db.transactionDao().getById(ocrTxId!!)
            assertEquals(TransactionStatus.MERGED.name, absorbedOcr?.status)
            assertEquals(insertedOfx.transactionId, absorbedOcr?.mergedIntoId)
            val canonicalSources = db.transactionSourceDao().listForTransaction(insertedOfx.transactionId)
            assertTrue(canonicalSources.any { it.sourceType == SourceType.OCR_SESSION.name })
            assertTrue(canonicalSources.any { it.sourceType == SourceType.OFX.name })
            val sessionAfterMerge = db.shoppingSessionDao().getById(sessionId)
            assertEquals(insertedOfx.transactionId, sessionAfterMerge?.transactionId)
            assertEquals(DuplicateStatus.MERGED.name, db.duplicateCandidateDao().getById(openDups.first().id)?.status)
        } finally {
            db.close()
        }
    }

    @Test
    fun migrateV2ToV3WithSqlCipher_dropsLegacyPartialIndex_preservesShoppingItems_andSupportsAliases() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val v2DbName = "cido-migration-v2-v3.db"
        context.deleteDatabase(v2DbName)
        val baseTime = 1_766_335_000_000L

        try {
            helper.createDatabase(v2DbName, 2).use { sqliteDb ->
                // Simulate production v1.0 DB containing the partial unique index (Issue #23).
                sqliteDb.execSQL(CidoMigrations.PARTIAL_UNIQUE_TX_SOURCE_EXTERNAL_ID_SQL)
                sqliteDb.execSQL(
                    """
                    INSERT INTO local_profile (
                        id, device_uuid, display_name, theme_preset, theme_mode,
                        dynamic_color_enabled, flag_secure_enabled, biometric_lock_enabled,
                        biometric_grace_seconds, ocr_price_preference, hide_balances_default,
                        onboarding_completed_at, created_at, updated_at
                    ) VALUES (
                        'local', '00000000-0000-4000-8000-000000000002', 'Usuario v2', 'SLATE_INDIGO', 'DARK',
                        0, 1, 0,
                        60, 'ASK', 0,
                        $baseTime, $baseTime, $baseTime
                    )
                    """.trimIndent(),
                )
                sqliteDb.execSQL(
                    """
                    INSERT INTO shopping_sessions (id, transaction_id, store_name, status, total_cents, started_at, finished_at)
                    VALUES ('sess-v2-1', NULL, 'Mercado Legado', 'COMPLETED', 2490, $baseTime, $baseTime)
                    """.trimIndent(),
                )
                sqliteDb.execSQL(
                    """
                    INSERT INTO shopping_session_items (
                        id, session_id, label, unit_price_cents, quantity_milli,
                        line_total_cents, price_kind, min_qty_milli, ocr_candidates_json, created_at
                    ) VALUES (
                        'item-v2-1', 'sess-v2-1', 'Arroz Branco Tipo 1 Camil 5kg', 2490, 1000,
                        2490, 'REGULAR', 1000, NULL, $baseTime
                    )
                    """.trimIndent(),
                )
            }

            helper.runMigrationsAndValidate(
                v2DbName,
                3,
                true,
                CidoMigrations.MIGRATION_2_3,
            ).close()

            helper.runMigrationsAndValidate(
                v2DbName,
                4,
                true,
                CidoMigrations.MIGRATION_3_4,
            ).close()

            helper.runMigrationsAndValidate(
                v2DbName,
                5,
                true,
                CidoMigrations.MIGRATION_4_5,
            ).close()

            helper.runMigrationsAndValidate(
                v2DbName,
                6,
                true,
                CidoMigrations.MIGRATION_5_6,
            ).close()

            val db = CidoDatabaseFactory.open(
                context = context,
                passphrase = testPassphrase.copyOf(),
                databaseName = v2DbName,
            )
            try {
                val profile = db.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)
                assertEquals("Usuario v2", profile?.displayName)
                assertEquals("LAST_PURCHASE", profile?.priceComparisonWindow)

                // Existing v2 shopping items are preserved with expected defaults.
                val legacyItems = db.shoppingSessionDao().listItems("sess-v2-1")
                assertEquals(1, legacyItems.size)
                assertEquals("Arroz Branco Tipo 1 Camil 5kg", legacyItems.first().label)
                assertEquals("", legacyItems.first().canonicalProductKey)
                assertEquals(false, legacyItems.first().isPerKg)

                // Insert new structured v3 shopping session item & query completed history + distinct brands.
                val v3SessionId = EntityId.newUuidV4()
                db.shoppingSessionDao().upsertSession(
                    ShoppingSessionEntity(
                        id = v3SessionId,
                        storeName = "Atacadão Sintético",
                        status = "COMPLETED",
                        totalCents = 2_690L,
                        startedAt = baseTime + 86_400_000L,
                        finishedAt = baseTime + 86_400_000L,
                    ),
                )
                db.shoppingSessionDao().upsertItem(
                    ShoppingSessionItemEntity(
                        id = EntityId.newUuidV4(),
                        sessionId = v3SessionId,
                        label = "Arroz Branco Tipo 1 Tio João 5kg",
                        unitPriceCents = 2_690L,
                        quantityMilli = 1_000L,
                        lineTotalCents = 2_690L,
                        priceKind = "REGULAR",
                        brandRaw = "Tio Joao",
                        brandNorm = "tio joao",
                        canonicalProductKey = "arroz branco tipo_1|m=5000000",
                        massMg = 5_000_000L,
                        createdAt = baseTime + 86_400_000L,
                    ),
                )

                val history = db.shoppingSessionDao().getCompletedHistoryItems(limit = 20)
                assertEquals(2, history.size)
                assertEquals("Atacadão Sintético", history.first().storeName)
                assertEquals(5_000_000L, history.first().massMg)
                val brands = db.shoppingSessionDao().getDistinctBrands()
                assertTrue("tio joao" in brands)

                // Partial unique index must still be active after normal Room open callback.
                CidoInitialSeeder.seedIfNeeded(db, nowEpochMs = baseTime)
                val repo = CidoRepository(db)
                val first = repo.ingestTransaction(
                    IngestTransactionRequest(
                        accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                        amountCents = 2_690L,
                        direction = TransactionDirection.EXPENSE,
                        occurredAtEpochMs = baseTime + 86_400_000L,
                        counterpartyRaw = "Atacadão Sintético",
                        sourceType = SourceType.OFX,
                        externalId = "FITID-V3-DUP",
                        payloadHash = "hash-v3-1",
                    ),
                    nowEpochMs = baseTime + 86_400_000L,
                )
                assertTrue(first is IngestResult.Inserted)
                var rejected = false
                try {
                    db.transactionSourceDao().insert(
                        TransactionSourceEntity(
                            id = EntityId.newUuidV4(),
                            transactionId = (first as IngestResult.Inserted).transactionId,
                            sourceType = SourceType.OFX.name,
                            externalId = "FITID-V3-DUP",
                            payloadHash = "hash-v3-2",
                            ingestedAt = baseTime + 90_000_000L,
                        ),
                    )
                } catch (e: RuntimeException) {
                    rejected = e is SQLiteConstraintException ||
                        e.cause is SQLiteConstraintException ||
                        (e.message?.contains("UNIQUE constraint failed", ignoreCase = true) == true)
                }
                assertTrue("Partial unique index must be active after MIGRATION_2_3 open", rejected)

                // ProductAliasDao round-trip.
                val alias = ProductAliasEntity(
                    id = EntityId.newUuidV4(),
                    sourceKey = "key_a|m=5000000",
                    targetKey = "key_b|m=5000000",
                    relation = "SAME_PRODUCT",
                    knownBrandNorm = "regional sul",
                    createdAt = baseTime + 86_400_000L,
                )
                db.productAliasDao().upsert(alias)
                assertEquals(1, db.productAliasDao().getAll().size)
                assertEquals("SAME_PRODUCT", db.productAliasDao().getAll().first().relation)
                db.productAliasDao().deleteByPair("key_b|m=5000000", "key_a|m=5000000")
                assertEquals(0, db.productAliasDao().getAll().size)

                // CRUD round-trip for transactions, budgets, and goals (#51).
                val txId = (first as IngestResult.Inserted).transactionId
                db.transactionDao().updateDetails(
                    id = txId,
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 3_490L,
                    direction = TransactionDirection.EXPENSE.name,
                    occurredAtEpochMs = baseTime + 172_800_000L,
                    counterpartyRaw = "Mercado Editado",
                    counterpartyNorm = "mercado editado",
                    categoryId = DefaultPfCategories.ALIMENTACAO.id,
                    subcategoryId = null,
                    notes = "Nota editada",
                    explanationJson = null,
                    updatedAt = baseTime + 172_800_000L,
                )
                val updatedTx = db.transactionDao().getById(txId)
                assertEquals(3_490L, updatedTx?.amountCents)
                assertEquals("Mercado Editado", updatedTx?.counterpartyRaw)
                assertEquals("Nota editada", updatedTx?.notes)
                db.transactionDao().deleteById(txId)
                assertNull(db.transactionDao().getById(txId))
                assertTrue(db.transactionSourceDao().listForTransaction(txId).isEmpty())

                val budgetId = EntityId.newUuidV4()
                db.budgetDao().upsert(
                    BudgetEntity(
                        id = budgetId,
                        categoryId = DefaultPfCategories.ALIMENTACAO.id,
                        yearMonth = "2026-12",
                        limitCents = 100_000L,
                        updatedAt = baseTime,
                    ),
                )
                assertEquals(1, db.budgetDao().listByMonth("2026-12").size)
                db.budgetDao().deleteById(budgetId)
                assertTrue(db.budgetDao().listByMonth("2026-12").isEmpty())

                val goalId = EntityId.newUuidV4()
                db.goalDao().upsert(
                    GoalEntity(
                        id = goalId,
                        name = "Reserva Inicial",
                        targetCents = 500_000L,
                        currentCents = 50_000L,
                        status = "ACTIVE",
                        createdAt = baseTime,
                        updatedAt = baseTime,
                    ),
                )
                db.goalDao().updateDetails(
                    id = goalId,
                    name = "Reserva Atualizada",
                    targetCents = 800_000L,
                    status = "ACTIVE",
                    updatedAt = baseTime + 1_000L,
                )
                val updatedGoal = db.goalDao().getById(goalId)
                assertEquals("Reserva Atualizada", updatedGoal?.name)
                assertEquals(800_000L, updatedGoal?.targetCents)
                db.goalDao().deleteById(goalId)
                assertNull(db.goalDao().getById(goalId))
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(v2DbName)
        }
    }

    @Test
    fun shoppingSessionUpdates_doNotCascadeDeleteItems_withForeignKeysEnabled() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "cido-shopping-cascade-test.db"
        try {
            val db = CidoDatabaseFactory.open(
                context = context,
                passphrase = testPassphrase.copyOf(),
                databaseName = dbName,
            )
            try {
                val baseTime = 1_766_336_000_000L
                CidoInitialSeeder.seedIfNeeded(db, nowEpochMs = baseTime)
                val dao = db.shoppingSessionDao()
                val sessionId = EntityId.newUuidV4()

                dao.upsertSession(
                    ShoppingSessionEntity(
                        id = sessionId,
                        storeName = null,
                        status = "OPEN",
                        totalCents = 0L,
                        startedAt = baseTime,
                    ),
                )

                val item1Id = EntityId.newUuidV4()
                val item2Id = EntityId.newUuidV4()
                dao.upsertItem(
                    ShoppingSessionItemEntity(
                        id = item1Id,
                        sessionId = sessionId,
                        label = "Arroz Branco 5kg",
                        unitPriceCents = 2_790L,
                        quantityMilli = 1_000L,
                        lineTotalCents = 2_790L,
                        priceKind = "REGULAR",
                        createdAt = baseTime,
                    ),
                )
                val repo = CidoRepository(db)
                val product = CatalogProductEntity(
                    id = "p", canonicalKey = "arroz", displayTitle = "Arroz", isPerKg = false,
                    needsNameReview = false, confirmedByUser = false, createdAt = baseTime, updatedAt = baseTime,
                )
                val retail = ProductPriceObservationEntity(
                    id = "$item1Id:selected", productId = product.id, sessionId = sessionId, sessionItemId = item1Id,
                    storeNorm = "loja", pricingTier = "RETAIL", unitPriceCents = 2790L, isPerKg = false,
                    wasPurchased = false, source = "SHELF_OCR", observedAt = baseTime,
                )
                repo.saveCatalogPrices(product, listOf(retail, retail.copy(
                    id = "club", pricingTier = "CLUB", unitPriceCents = 2500L,
                )))
                repo.confirmProduct("arr", product)
                assertEquals("Arroz", CidoRepository(db).learnedProduct("arr")?.displayTitle)
                assertTrue(CidoRepository(db).learnedProduct("arroz")!!.confirmedByUser)
                db.catalogDao().markPurchased(sessionId)
                assertTrue(repo.priceHistory("p", "RETAIL", 0L).single().wasPurchased)
                assertFalse(repo.priceHistory("p", "CLUB", 0L, "loja").single().wasPurchased)
                for (index in listOf("idx_price_product", "idx_price_store")) {
                    db.openHelper.readableDatabase.query("PRAGMA index_xinfo($index)").use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        while (cursor.getString(2) != "observed_at") assertTrue(cursor.moveToNext())
                        assertEquals(1, cursor.getInt(3))
                    }
                }
                dao.updateTotal(sessionId, dao.listItems(sessionId).sumOf { it.lineTotalCents })
                assertEquals(1, dao.listItems(sessionId).size)
                assertEquals(2_790L, dao.getById(sessionId)?.totalCents)

                dao.upsertItem(
                    ShoppingSessionItemEntity(
                        id = item2Id,
                        sessionId = sessionId,
                        label = "Feijao Carioca 1kg",
                        unitPriceCents = 890L,
                        quantityMilli = 2_000L,
                        lineTotalCents = 1_780L,
                        priceKind = "REGULAR",
                        createdAt = baseTime + 1_000L,
                    ),
                )
                dao.updateTotal(sessionId, dao.listItems(sessionId).sumOf { it.lineTotalCents })
                assertEquals(2, dao.listItems(sessionId).size)
                assertEquals(4_570L, dao.getById(sessionId)?.totalCents)

                // Updating store_name via upsertSession (@Upsert) or updateStoreName must never wipe items.
                val currentSession = dao.getById(sessionId)!!
                dao.upsertSession(currentSession.copy(storeName = "Mercado Central"))
                assertEquals(2, dao.listItems(sessionId).size)

                dao.updateStoreName(sessionId, "Mercado Bairro")
                assertEquals(2, dao.listItems(sessionId).size)
                assertEquals("Mercado Bairro", dao.getById(sessionId)?.storeName)

                // Removing one item and updating total preserves the remaining item.
                dao.deleteItem(item2Id)
                dao.updateTotal(sessionId, dao.listItems(sessionId).sumOf { it.lineTotalCents })
                val remaining = dao.listItems(sessionId)
                assertEquals(1, remaining.size)
                assertEquals(item1Id, remaining.first().id)

                val txId = CidoRepository(db).finalizeShoppingSession(
                    sessionId = sessionId,
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    categoryId = DefaultPfCategories.ALIMENTACAO.id,
                    subcategoryId = DefaultPfCategories.ALIMENTACAO_MERCADO.id,
                    nowEpochMs = baseTime + 2_000L,
                )
                assertNotNull(txId)
                val tx = db.transactionDao().getById(txId!!)
                assertEquals(2_790L, tx?.amountCents)
                assertEquals(TransactionStatus.CONFIRMED.name, tx?.status)
                assertEquals("Mercado Bairro", tx?.counterpartyRaw)
                val editor = PurchaseEditor(db)
                val original = editor.load(txId)!!
                val edit = PurchaseEdit("Banana", null, 500L, 600L, "REGULAR", null, true)
                editor.change(original, null, edit)
                val added = editor.load(txId)!!
                assertEquals(3090L, added.session.totalCents)
                val manual = added.items.single { it.origin == "MANUAL_POST" }
                editor.change(added, manual.id, edit.copy(price = 800L))
                assertEquals(3190L, db.transactionDao().getById(txId)?.amountCents)
                assertEquals(800L, repo.priceHistory(manual.productId!!, "RETAIL", 0L).single().unitPriceCents)
                editor.change(editor.load(txId)!!, manual.id, null)
                assertEquals(2790L, db.transactionDao().getById(txId)?.amountCents)
                assertTrue(repo.priceHistory(manual.productId!!, "RETAIL", 0L).isEmpty())
                val receipt = FullReceiptItemParser.parse("""
                    001 Arroz Branco 5kg 1 UN X 27,90 27,90
                    Subtotal 27,90
                    Valor a Pagar 26,90
                """.trimIndent())
                editor.applyReceipt(editor.load(txId)!!, receipt, null)
                assertEquals(2690L, db.transactionDao().getById(txId)?.amountCents)
                assertEquals(2690L, editor.load(txId)!!.session.paidTotalCents)
                // A stale editor cannot overwrite a more recent reconciliation.
                assertTrue(runCatching { editor.change(original, null, edit) }.isFailure)
                assertEquals(2690L, db.transactionDao().getById(txId)?.amountCents)
                assertEquals(1, editor.load(txId)!!.items.size)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun migrateV3ToV4WithSqlCipher_preservesV12Accounts_linksCards_andArchivesWithoutDataLoss() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val v3DbName = "cido-migration-v3-v4.db"
        context.deleteDatabase(v3DbName)
        val baseTime = 1_766_500_000_000L

        try {
            helper.createDatabase(v3DbName, 3).use { sqliteDb ->
                sqliteDb.execSQL(CidoMigrations.PARTIAL_UNIQUE_TX_SOURCE_EXTERNAL_ID_SQL)
                sqliteDb.execSQL(
                    """
                    INSERT INTO accounts (id, name, account_type, currency, is_archived, created_at, updated_at)
                    VALUES ('acc_default_checking', 'Conta Principal', 'CHECKING', 'BRL', 0, $baseTime, $baseTime)
                    """.trimIndent(),
                )
            }

            helper.runMigrationsAndValidate(
                v3DbName,
                4,
                true,
                CidoMigrations.MIGRATION_3_4,
            ).close()

            helper.runMigrationsAndValidate(
                v3DbName,
                5,
                true,
                CidoMigrations.MIGRATION_4_5,
            ).close()

            helper.runMigrationsAndValidate(
                v3DbName,
                6,
                true,
                CidoMigrations.MIGRATION_5_6,
            ).close()

            val db = CidoDatabaseFactory.open(
                context = context,
                passphrase = testPassphrase.copyOf(),
                databaseName = v3DbName,
            )
            try {
                CidoInitialSeeder.seedIfNeeded(db, nowEpochMs = baseTime)
                val legacyAcc = db.accountDao().getById(CidoInitialSeeder.DEFAULT_ACCOUNT_ID)
                assertNotNull(legacyAcc)
                assertEquals("Conta Principal", legacyAcc?.name)
                assertNull(legacyAcc?.lastFour)

                val cardId = EntityId.newUuidV4()
                db.accountDao().upsert(
                    AccountEntity(
                        id = cardId,
                        name = "Cartão Exemplo",
                        accountType = "CREDIT",
                        currency = "BRL",
                        isArchived = false,
                        createdAt = baseTime,
                        updatedAt = baseTime,
                        bankId = "itau",
                        bankCode = "0341",
                        externalAccountRef = "000123-4",
                        lastFour = "4321",
                        parentAccountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    ),
                )
                val repo = CidoRepository(db)
                val first = repo.ingestTransaction(
                    IngestTransactionRequest(
                        accountId = cardId,
                        amountCents = 4_500L,
                        direction = TransactionDirection.EXPENSE,
                        occurredAtEpochMs = baseTime,
                        counterpartyRaw = "Padaria Vinculada",
                        sourceType = SourceType.OFX,
                        externalId = "FITID-LINK-1",
                        payloadHash = "hash-link-1",
                    ),
                    nowEpochMs = baseTime,
                )
                assertTrue(first is IngestResult.Inserted)

                // Re-importing same OFX FITID is silently discarded.
                val repeat = repo.ingestTransaction(
                    IngestTransactionRequest(
                        accountId = cardId,
                        amountCents = 4_500L,
                        direction = TransactionDirection.EXPENSE,
                        occurredAtEpochMs = baseTime,
                        counterpartyRaw = "Padaria Vinculada",
                        sourceType = SourceType.OFX,
                        externalId = "FITID-LINK-1",
                        payloadHash = "hash-link-1",
                    ),
                    nowEpochMs = baseTime + 1_000L,
                )
                assertTrue(repeat is IngestResult.DiscardedExactDuplicate)

                // Archiving card preserves linked transaction history.
                db.accountDao().setArchived(cardId, true, baseTime + 2_000L)
                assertTrue(db.accountDao().getById(cardId)?.isArchived == true)
                assertTrue(db.accountDao().listActive().none { it.id == cardId })
                val txAfterArchive = db.transactionDao().getById((first as IngestResult.Inserted).transactionId)
                assertEquals(cardId, txAfterArchive?.accountId)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(v3DbName)
        }
    }

    @Test
    fun migrateV4ToV5WithSqlCipher_installmentsPreservePaidAndAvoidDoubleCounting() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val v4DbName = "cido-migration-v4-v5.db"
        context.deleteDatabase(v4DbName)
        val baseTime = 1_766_600_000_000L

        try {
            helper.createDatabase(v4DbName, 4).use { sqliteDb ->
                sqliteDb.execSQL(CidoMigrations.PARTIAL_UNIQUE_TX_SOURCE_EXTERNAL_ID_SQL)
                sqliteDb.execSQL(
                    """
                    INSERT INTO accounts (
                        id, name, account_type, currency, is_archived, created_at, updated_at,
                        bank_id, bank_code, external_account_ref, last_four, parent_account_id
                    ) VALUES (
                        'acc_card_v4', 'Cartão V4', 'CREDIT', 'BRL', 0, $baseTime, $baseTime,
                        'nubank', '0260', NULL, '1234', NULL
                    )
                    """.trimIndent(),
                )
            }

            helper.runMigrationsAndValidate(
                v4DbName,
                5,
                true,
                CidoMigrations.MIGRATION_4_5,
            ).close()

            helper.runMigrationsAndValidate(
                v4DbName,
                6,
                true,
                CidoMigrations.MIGRATION_5_6,
            ).close()

            val db = CidoDatabaseFactory.open(context, testPassphrase.copyOf(), v4DbName)
            try {
                CidoInitialSeeder.seedIfNeeded(db, nowEpochMs = baseTime)
                val existingCard = db.accountDao().getById("acc_card_v4")!!
                db.accountDao().upsert(existingCard.copy(closingDay = 10, dueDay = 17, closingDayGoesToNextInvoice = true))
                val repo = CidoRepository(db)

                // Creating a 3x installment plan creates zero transactions up front.
                val planId = repo.createInstallmentPlan(
                    accountId = "acc_card_v4",
                    categoryId = DefaultPfCategories.COMPRAS.id,
                    description = "Notebook Teste",
                    totalAmountCents = 10_000L,
                    purchaseDate = LocalDate.of(2026, 5, 9),
                    totalInstallments = 3,
                    nowEpochMs = baseTime,
                )
                assertEquals(0, db.transactionDao().listAll().size)
                val entries = db.installmentDao().listEntriesForPlan(planId)
                assertEquals(3, entries.size)
                assertEquals(listOf(3_334L, 3_333L, 3_333L), entries.map { it.amountCents })

                // Pay first invoice; reopening produces no second transaction.
                val txId1 = repo.markInvoicePaid(
                    accountId = "acc_card_v4",
                    invoiceYearMonth = "2026-05",
                    paymentAccountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    categoryId = DefaultPfCategories.COMPRAS.id,
                    nowEpochMs = baseTime + 1_000L,
                )
                assertNotNull(txId1)
                val txIdAgain = repo.markInvoicePaid(
                    accountId = "acc_card_v4",
                    invoiceYearMonth = "2026-05",
                    paymentAccountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    categoryId = DefaultPfCategories.COMPRAS.id,
                    nowEpochMs = baseTime + 2_000L,
                )
                assertNull(txIdAgain)
                assertEquals(1, db.transactionDao().listAll().size)

                // Cancel future installments preserves PAID entry 1.
                repo.cancelFutureInstallments(planId, nowEpochMs = baseTime + 3_000L)
                val afterCancel = db.installmentDao().listEntriesForPlan(planId)
                assertEquals("PAID", afterCancel[0].status)
                assertEquals("CANCELED", afterCancel[1].status)
                assertEquals("CANCELED", afterCancel[2].status)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(v4DbName)
        }
    }

    @Test
    fun migrateV6ToV7WithSqlCipher() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "cido-migration-v6-v7.db"
        context.deleteDatabase(name)
        try {
            helper.createDatabase(name, 6).use { db ->
                db.execSQL(CidoMigrations.PARTIAL_UNIQUE_TX_SOURCE_EXTERNAL_ID_SQL)
                db.execSQL(
                    "INSERT INTO local_profile(id,device_uuid,display_name,created_at,updated_at) " +
                        "VALUES ('local','fixture','Meu espaço',1,1)",
                )
            }
            helper.runMigrationsAndValidate(name, 7, true, CidoMigrations.MIGRATION_6_7).close()
            val db = CidoDatabaseFactory.open(context, testPassphrase.copyOf(), name)
            try {
                val profile = requireNotNull(db.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID))
                assertEquals("Meu espaço", profile.displayName)
                assertEquals("EDITORIAL_LIGHT", profile.surfaceAtmosphere)
                assertEquals("SOFT_ELEVATED", profile.cardStyle)
                assertEquals("COMFORTABLE", profile.uiDensity)
                assertEquals("SLATE_INDIGO", profile.appIconVariant)
                assertEquals("ESSENTIAL", profile.experienceMode)
                assertNull(profile.customAccentArgb)
                assertNull(profile.dashboardLayoutJson)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migrateV7ToV8WithSqlCipher_preservesTransactions_andSupportsTaxFieldsAndProfiles() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "cido-migration-v7-v8.db"
        context.deleteDatabase(name)
        val baseTime = 1_766_800_000_000L
        try {
            helper.createDatabase(name, 7).use { db ->
                db.execSQL(CidoMigrations.PARTIAL_UNIQUE_TX_SOURCE_EXTERNAL_ID_SQL)
                db.execSQL(
                    """
                    INSERT INTO accounts (id, name, account_type, currency, is_archived, created_at, updated_at)
                    VALUES ('acc_v7', 'Conta V7', 'CHECKING', 'BRL', 0, $baseTime, $baseTime)
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO categories (id, parent_id, name, kind, icon_key, sort_order, is_system, is_archived)
                    VALUES ('cat_saude', NULL, 'Saúde', 'EXPENSE', 'heart', 4, 1, 0)
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO transactions (
                        id, account_id, category_id, amount_cents, direction, status,
                        occurred_at_epoch_ms, zone_offset_minutes, counterparty_raw,
                        counterparty_norm, dedupe_fingerprint, created_at, updated_at
                    ) VALUES (
                        'tx_v7_1', 'acc_v7', 'cat_saude', 35000, 'EXPENSE', 'CONFIRMED',
                        $baseTime, -180, 'Clinica Exemplo',
                        'clinica exemplo', 'fp-v7-1', $baseTime, $baseTime
                    )
                    """.trimIndent(),
                )
            }
            helper.runMigrationsAndValidate(name, 8, true, CidoMigrations.MIGRATION_7_8).close()
            val db = CidoDatabaseFactory.open(context, testPassphrase.copyOf(), name)
            try {
                val preserved = requireNotNull(db.transactionDao().getById("tx_v7_1"))
                assertEquals(35_000L, preserved.amountCents)
                assertNull(preserved.taxDeductibleKind)
                assertNull(preserved.providerTaxId)
                assertNull(preserved.taxBeneficiaryName)

                db.transactionDao().upsert(
                    preserved.copy(
                        taxDeductibleKind = "HEALTH",
                        providerTaxId = "11222333000181",
                        taxBeneficiaryName = "Titular",
                    ),
                )
                val updated = requireNotNull(db.transactionDao().getById("tx_v7_1"))
                assertEquals("HEALTH", updated.taxDeductibleKind)
                assertEquals("11222333000181", updated.providerTaxId)
                assertEquals("Titular", updated.taxBeneficiaryName)

                db.taxYearProfileDao().upsert(
                    TaxYearProfileEntity(
                        taxYear = 2026,
                        taxableIncomeCents = 12_000_000L,
                        useRecordedIncome = false,
                        withheldTaxCents = 950_000L,
                        dependentsCount = 1,
                        dependentsNamesJson = """["Dependente 1"]""",
                        inssOfficialContributionCents = 600_000L,
                        updatedAt = baseTime,
                    ),
                )
                val taxProfile = requireNotNull(db.taxYearProfileDao().get(2026))
                assertEquals(12_000_000L, taxProfile.taxableIncomeCents)
                assertFalse(taxProfile.useRecordedIncome)
                assertEquals(950_000L, taxProfile.withheldTaxCents)
                assertEquals(1, taxProfile.dependentsCount)
                assertEquals(600_000L, taxProfile.inssOfficialContributionCents)

                // Category archive and merchant rule delete helpers work on migrated v8 DB.
                db.categoryDao().setArchived("cat_saude", true)
                assertTrue(db.categoryDao().getById("cat_saude")?.isArchived == true)
                db.categoryDao().setArchived("cat_saude", false)
                assertFalse(db.categoryDao().getById("cat_saude")?.isArchived == true)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migrateV5ToV6WithSqlCipher_recurringOccurrencesUnique_andEndingPreservesPaid() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val v5DbName = "cido-migration-v5-v6.db"
        context.deleteDatabase(v5DbName)
        val baseTime = 1_766_700_000_000L

        try {
            helper.createDatabase(v5DbName, 5).use { sqliteDb ->
                sqliteDb.execSQL(CidoMigrations.PARTIAL_UNIQUE_TX_SOURCE_EXTERNAL_ID_SQL)
            }
            helper.runMigrationsAndValidate(v5DbName, 6, true, CidoMigrations.MIGRATION_5_6).close()

            val db = CidoDatabaseFactory.open(context, testPassphrase.copyOf(), v5DbName)
            try {
                CidoInitialSeeder.seedIfNeeded(db, nowEpochMs = baseTime)
                val repo = CidoRepository(db)
                val billId = EntityId.newUuidV4()
                db.recurringDao().upsertBill(
                    RecurringBillEntity(
                        id = billId,
                        name = "Aluguel Sintético",
                        accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                        categoryId = DefaultPfCategories.MORADIA.id,
                        amountCents = 80_000L,
                        frequency = "MONTHLY",
                        dueDay = 31,
                        startDateIso = "2026-01-31",
                        reminderDaysBefore = 2,
                        createdAt = baseTime,
                        updatedAt = baseTime,
                    ),
                )

                // Generating twice creates exactly 1 occurrence per month.
                assertEquals(1, repo.ensureRecurringOccurrencesForMonth(YearMonth.of(2026, 2), baseTime))
                assertEquals(0, repo.ensureRecurringOccurrencesForMonth(YearMonth.of(2026, 2), baseTime))
                val febOcc = db.recurringDao().listOccurrencesForBill(billId).single()
                assertEquals("2026-02-28", febOcc.dueDateIso)
                assertEquals(0, db.transactionDao().listAll().size) // forecast never moves balance

                // Pay Feb occurrence -> creates 1 tx.
                val paidTxId = repo.markRecurringOccurrencePaid(febOcc.id, null, baseTime + 1_000L)
                assertNotNull(paidTxId)
                assertEquals(1, db.transactionDao().listAll().size)

                // Generate March pending occurrence then END the series -> Feb PAID preserved, Mar CANCELED.
                assertEquals(1, repo.ensureRecurringOccurrencesForMonth(YearMonth.of(2026, 3), baseTime + 2_000L))
                repo.setRecurringBillStatus(billId, RecurrenceSeriesStatus.ENDED, baseTime + 3_000L)
                val occs = db.recurringDao().listOccurrencesForBill(billId)
                assertEquals("PAID", occs.first { it.yearMonth == "2026-02" }.status)
                assertEquals("CANCELED", occs.first { it.yearMonth == "2026-03" }.status)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(v5DbName)
        }
    }
}
