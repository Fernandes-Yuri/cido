package br.com.cido.core.vault.manager

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.domain.assistant.AssistantCategoryRef
import br.com.cido.core.domain.assistant.AssistantDataUniverse
import br.com.cido.core.domain.assistant.AssistantReply
import br.com.cido.core.domain.assistant.AssistantTxRef
import br.com.cido.core.domain.assistant.LocalFinancialAssistant
import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.vault.format.VaultCodec
import br.com.cido.core.vault.kdf.Argon2IdPasswordKdf
import br.com.cido.core.vault.kdf.KdfParams
import br.com.cido.core.vault.provider.DirectoryBackupProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Entrega A (autonomia e recuperação offline): verifies that registering records, querying them
 * through [LocalFinancialAssistant], exporting a local `.vault`, wiping the database, and restoring
 * (including a frozen legacy `v3.vault` migrated to `v10`) preserves bit-exact answers in cents.
 */
@RunWith(AndroidJUnit4::class)
class OfflineAutonomyRecoveryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val codec = VaultCodec(kdf = Argon2IdPasswordKdf())
    private val fastKdfParams = KdfParams(memoryKiB = 8_192, iterations = 1, parallelism = 1)
    private val random = SecureRandom()
    private val createdDbNames = mutableListOf<String>()
    private val tempDirs = mutableListOf<File>()

    @After
    fun cleanup() {
        createdDbNames.forEach { context.deleteDatabase(it) }
        createdDbNames.clear()
        tempDirs.forEach { it.deleteRecursively() }
        tempDirs.clear()
    }

    private fun newDek(): ByteArray = ByteArray(32).also(random::nextBytes)

    private fun newTempDir(prefix: String): File =
        File(context.noBackupFilesDir, "${prefix}_${System.nanoTime()}").also {
            it.mkdirs()
            tempDirs.add(it)
        }

    private suspend fun buildUniverse(db: CidoDatabase, refMonth: YearMonth): AssistantDataUniverse {
        val categories = db.categoryDao().listAll().map {
            AssistantCategoryRef(id = it.id, name = it.name, parentId = it.parentId)
        }
        val txs = db.transactionDao().listAll().map {
            AssistantTxRef(
                id = it.id,
                amountCents = it.amountCents,
                direction = TransactionDirection.valueOf(it.direction),
                status = TransactionStatus.valueOf(it.status),
                occurredAtEpochMs = it.occurredAtEpochMs,
                zoneOffsetMinutes = it.zoneOffsetMinutes,
                categoryId = it.categoryId,
                subcategoryId = it.subcategoryId,
                counterpartyRaw = it.counterpartyRaw,
                counterpartyNorm = it.counterpartyNorm,
                taxDeductibleKind = it.taxDeductibleKind,
            )
        }
        return AssistantDataUniverse(refMonth, txs, categories)
    }

    @Test
    fun offlineCycle_exportWipeRestore_preservesExactAssistantAnswersInCents() = runBlocking {
        val srcName = "autonomy-src.db".also(createdDbNames::add)
        val dstName = "autonomy-dst.db".also(createdDbNames::add)
        val dekSrc = newDek()
        val dekDst = newDek()
        val backupDir = newTempDir("autonomy_backup")
        val stagingRoot = newTempDir("autonomy_staging")
        val provider = DirectoryBackupProvider(backupDir)
        val manager = VaultBackupManager(context = context, codec = codec, stagingRootDir = stagingRoot)
        val password = "AutonomiaOffline#2026".toCharArray()
        val dec10 = LocalDate.of(2026, 12, 10).atTime(12, 0).toInstant(ZoneOffset.ofHours(-3)).toEpochMilli()

        val srcDb = CidoDatabaseFactory.open(context, dekSrc.copyOf(), srcName)
        val originalBalanceCents: Long
        val originalHealthCents: Long
        try {
            CidoInitialSeeder.seedIfNeeded(srcDb, nowEpochMs = dec10)
            val repo = CidoRepository(srcDb)
            repo.ingestTransaction(
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 450_000L,
                    direction = TransactionDirection.INCOME,
                    occurredAtEpochMs = dec10,
                    counterpartyRaw = "Salário",
                    sourceType = SourceType.MANUAL,
                    manualCategoryId = DefaultPfCategories.RENDA_PRINCIPAL.id,
                    payloadHash = CidoRepository.sha256Hex("autonomy-inc-1"),
                ),
                nowEpochMs = dec10,
            )
            repo.ingestTransaction(
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 65_000L,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = dec10,
                    counterpartyRaw = "Consulta Clínica",
                    sourceType = SourceType.MANUAL,
                    manualCategoryId = DefaultPfCategories.SAUDE.id,
                    payloadHash = CidoRepository.sha256Hex("autonomy-exp-1"),
                    taxDeductibleKind = "HEALTH",
                    providerTaxId = "11222333000181",
                ),
                nowEpochMs = dec10,
            )
            val universe = buildUniverse(srcDb, YearMonth.of(2026, 12))
            originalBalanceCents = (LocalFinancialAssistant.respond("Qual meu saldo do mês?", universe) as AssistantReply.Answer).headlineCents!!
            originalHealthCents = (LocalFinancialAssistant.respond("Deduções de saúde em 2026?", universe) as AssistantReply.Answer).headlineCents!!
            assertEquals(385_000L, originalBalanceCents)
            assertEquals(65_000L, originalHealthCents)

            manager.export(
                db = srcDb,
                password = password,
                provider = provider,
                appVersion = "1.5",
                appVersionCode = 10_500,
                kdfParams = fastKdfParams,
                nowEpochMs = dec10,
            )
        } finally {
            srcDb.close()
        }

        // Wipe source DB completely to simulate offline device loss/reinstall
        context.deleteDatabase(srcName)

        val ref = provider.listAvailable().single()
        val vaultOut = ByteArrayOutputStream()
        provider.read(ref, vaultOut)
        val prepared = manager.prepareRestore(
            vaultStream = ByteArrayInputStream(vaultOut.toByteArray()),
            password = password,
            maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
        )
        manager.commitRestore(
            prepared = prepared,
            localDek = dekDst.copyOf(),
            targetDatabaseName = dstName,
            activeDatabase = null,
            appVersion = "1.5",
            fileName = ref.fileName,
            nowEpochMs = dec10 + 1_000L,
        )

        val restoredDb = CidoDatabaseFactory.open(context, dekDst.copyOf(), dstName)
        try {
            val universe = buildUniverse(restoredDb, YearMonth.of(2026, 12))
            val restoredBalance = (LocalFinancialAssistant.respond("Qual meu saldo do mês?", universe) as AssistantReply.Answer).headlineCents
            val restoredHealth = (LocalFinancialAssistant.respond("Deduções de saúde em 2026?", universe) as AssistantReply.Answer).headlineCents
            assertEquals(originalBalanceCents, restoredBalance)
            assertEquals(originalHealthCents, restoredHealth)
        } finally {
            restoredDb.close()
        }
    }

    @Test
    fun legacyV3VaultRestoreToV10_isQueryableWithExactCentsParity() = runBlocking {
        val dstName = "autonomy-v3-to-v10.db".also(createdDbNames::add)
        val stagingRoot = newTempDir("autonomy_v3_staging")
        val manager = VaultBackupManager(context = context, codec = codec, stagingRootDir = stagingRoot)
        val localDek = newDek()
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets

        val prepared = testAssets.open("v3.vault").use { stream ->
            manager.prepareRestore(
                vaultStream = stream,
                password = "jota-synthetic-v3-fixture".toCharArray(),
                maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
            )
        }
        assertTrue(prepared.preview.requiresSchemaMigration)
        manager.commitRestore(
            prepared = prepared,
            localDek = localDek.copyOf(),
            targetDatabaseName = dstName,
            activeDatabase = null,
            appVersion = "1.5",
            fileName = "v3.vault",
        )

        val restoredDb = CidoDatabaseFactory.open(context, localDek.copyOf(), dstName)
        try {
            assertEquals(CidoDatabase.CURRENT_SCHEMA_VERSION, restoredDb.openHelper.readableDatabase.version)
            val allTxs = restoredDb.transactionDao().listAll()
            val expectedRefMonth = YearMonth.from(
                java.time.Instant.ofEpochMilli(allTxs.first().occurredAtEpochMs).atOffset(ZoneOffset.ofHours(-3)),
            )
            val expectedIncome = allTxs.filter { it.status == "CONFIRMED" && it.direction == "INCOME" }.sumOf { it.amountCents }
            val expectedExpense = allTxs.filter { it.status == "CONFIRMED" && it.direction == "EXPENSE" }.sumOf { it.amountCents }
            val universe = buildUniverse(restoredDb, expectedRefMonth)
            val answer = LocalFinancialAssistant.respond("Qual meu saldo do mês?", universe)
            assertTrue(answer is AssistantReply.Answer)
            assertEquals(expectedIncome - expectedExpense, (answer as AssistantReply.Answer).headlineCents)
        } finally {
            restoredDb.close()
        }
    }
}
