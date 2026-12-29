package br.com.cido

import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.data.repository.IngestResult
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionDirection
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only uses APIs already shipped in 1.8 so the same test APK can seed the old installed APK. */
class UpgradeFrom18DeviceTest {
    @Suppress("DEPRECATION")
    @Test fun encryptedDataSurvivesInstallingTheCandidateOver18() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val stage = args.getString("cidoUpgradeStage")
        assumeTrue(stage == "seed" || stage == "verify")
        withTimeout(60_000) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            assertEquals("br.com.cido", context.packageName)
            val installed = context.packageManager.getPackageInfo(context.packageName, 0)
            val container = (context.applicationContext as CidoApplication).container
            val db = container.database
            val marker = File(context.noBackupFilesDir, "cido-upgrade-18-marker")
            if (stage == "seed") {
                assertEquals("1.8", installed.versionName)
                assertEquals(10800, installed.versionCode)
                CidoInitialSeeder.seedIfNeeded(db)
                val profile = requireNotNull(db.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID))
                db.localProfileDao().upsert(profile.copy(displayName = "Synthetic upgrade profile"))
                val account = requireNotNull(db.accountDao().getById(CidoInitialSeeder.DEFAULT_ACCOUNT_ID))
                db.accountDao().upsert(account.copy(name = "Synthetic upgrade account"))
                val now = container.clockProvider.nowEpochMs()
                val ids = listOf(1234L, 5678L).mapIndexed { index, amount ->
                    (container.repository.ingestTransaction(IngestTransactionRequest(
                        accountId = account.id, amountCents = amount, direction = TransactionDirection.EXPENSE,
                        occurredAtEpochMs = now, counterpartyRaw = "Synthetic upgrade merchant $index",
                        notes = "Synthetic upgrade note $index", sourceType = SourceType.MANUAL,
                        externalId = "cido-upgrade-$index", payloadHash = CidoRepository.sha256Hex("cido-upgrade-$index"),
                        manualCategoryId = DefaultPfCategories.ALIMENTACAO.id,
                    ), now) as IngestResult.Inserted).transactionId
                }
                db.shoppingSessionDao().upsertSession(ShoppingSessionEntity(id = "cido-upgrade-session",
                    transactionId = ids.first(), storeName = "Synthetic upgrade store", status = "COMPLETED",
                    totalCents = 1234, startedAt = now, finishedAt = now))
                db.shoppingSessionDao().upsertItem(ShoppingSessionItemEntity(id = "cido-upgrade-item",
                    sessionId = "cido-upgrade-session", label = "Synthetic rice 1kg", unitPriceCents = 1234,
                    quantityMilli = 1000, lineTotalCents = 1234, priceKind = "REGULAR", createdAt = now,
                    canonicalProductKey = "cido-upgrade-rice", massMg = 1_000_000))
                marker.outputStream().use { it.write("1.8 seeded".toByteArray()); it.fd.sync() }
            } else {
                assertEquals(requireNotNull(args.getString("cidoUpgradeVersion")), installed.versionName)
                assertEquals(10900, installed.versionCode)
                assertEquals("1.8 seeded", marker.readText())
                assertEquals("Synthetic upgrade profile", db.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)?.displayName)
                assertEquals("Synthetic upgrade account", db.accountDao().getById(CidoInitialSeeder.DEFAULT_ACCOUNT_ID)?.name)
                listOf(1234L, 5678L).forEachIndexed { index, amount ->
                    val source = requireNotNull(db.transactionSourceDao().findByExternalId("MANUAL", "cido-upgrade-$index"))
                    val tx = requireNotNull(db.transactionDao().getById(source.transactionId))
                    assertEquals(amount, tx.amountCents)
                    assertEquals("Synthetic upgrade note $index", tx.notes)
                    assertEquals(CidoInitialSeeder.DEFAULT_ACCOUNT_ID, tx.accountId)
                }
                val purchase = requireNotNull(db.shoppingSessionDao().getById("cido-upgrade-session"))
                assertNotNull(purchase.transactionId)
                val item = db.shoppingSessionDao().listItems(purchase.id).single()
                assertEquals("cido-upgrade-item", item.id)
                assertEquals(1_000_000L, item.massMg)
                assertEquals(2, db.transactionDao().listAll().size)
                File(context.noBackupFilesDir, "cido-upgrade-verified").writeText("CIDO_UPGRADE_VERIFIED from=1.8 to=${installed.versionName} transactions=2 items=1\n")
                println("CIDO_UPGRADE_VERIFIED from=1.8 to=${installed.versionName} transactions=2 items=1")
            }
        }
    }
}
