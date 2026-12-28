package br.com.cido.core.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.RuleMatchType
import br.com.cido.core.domain.model.RuleSource
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionDirection
import java.security.SecureRandom
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CidoRepositoryBatchInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dbName = "batch-ingest-test.db"

    @After
    fun cleanup() {
        context.deleteDatabase(dbName)
    }

    @Test
    fun ingestBatch_5000RowsWithExactProbableAndIntraBatchDuplicates_succeedsAtomically() = runBlocking {
        val dek = ByteArray(32).also(SecureRandom()::nextBytes)
        val db = CidoDatabaseFactory.open(context, dek, dbName)
        try {
            val baseTime = 1_766_000_000_000L
            CidoInitialSeeder.seedIfNeeded(db, nowEpochMs = baseTime)
            val repo = CidoRepository(db)
            val ruleId = repo.recordLearnedRule(
                pattern = "mercado alfa",
                categoryId = DefaultPfCategories.ALIMENTACAO.id,
                subcategoryId = DefaultPfCategories.ALIMENTACAO_MERCADO.id,
                source = RuleSource.USER,
                priority = 200,
                nowEpochMs = baseTime,
            )

            // Build 5,000 distinct historical rows across multiple days.
            val batch = (0 until 5_000).map { i ->
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 1_000L + i,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = baseTime - (i.toLong() * 3_600_000L),
                    counterpartyRaw = if (i % 500 == 0) "Mercado Alfa" else "Loja Sintetica $i",
                    sourceType = SourceType.OFX,
                    externalId = "FITID-$i",
                    payloadHash = CidoRepository.sha256Hex("ofx-$i"),
                )
            }
            val firstResults = repo.ingestBatch(batch, nowEpochMs = baseTime)
            assertEquals(5_000, firstResults.count { it is IngestResult.Inserted })
            assertEquals(5_000, db.transactionDao().listAll().size)

            val updatedRule = db.merchantRuleDao().getById(ruleId)!!
            // 1 initial hit_count + 10 matches (0, 500, 1000, ..., 4500)
            assertEquals(11, updatedRule.hitCount)

            // Reimport a mixed batch:
            // 1. Exact duplicate by externalId (FITID-0)
            // 2. Exact duplicate by payloadHash (same hash as FITID-1, different externalId)
            // 3. Probable duplicate within +-48h (same amount/direction/counterparty as FITID-2)
            // 4. Intra-batch duplicate (FITID-NEW-1 repeated twice)
            val mixedBatch = listOf(
                batch[0],
                batch[1].copy(externalId = "FITID-OTHER-1"),
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 1_002L,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = batch[2].occurredAtEpochMs + 600_000L, // +10 min
                    counterpartyRaw = "Loja Sintetica 2 LTDA",
                    sourceType = SourceType.NOTIFICATION,
                    externalId = null,
                    payloadHash = CidoRepository.sha256Hex("notif-2"),
                ),
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 9_999L,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = baseTime + 10_000L,
                    counterpartyRaw = "Padaria Nova",
                    sourceType = SourceType.CSV,
                    externalId = "FITID-NEW-1",
                    payloadHash = CidoRepository.sha256Hex("csv-new-1"),
                ),
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 9_999L,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = baseTime + 10_000L,
                    counterpartyRaw = "Padaria Nova",
                    sourceType = SourceType.CSV,
                    externalId = "FITID-NEW-1",
                    payloadHash = CidoRepository.sha256Hex("csv-new-1"),
                ),
            )

            val secondResults = repo.ingestBatch(mixedBatch, nowEpochMs = baseTime + 20_000L)
            assertTrue(secondResults[0] is IngestResult.DiscardedExactDuplicate)
            assertTrue(secondResults[1] is IngestResult.DiscardedExactDuplicate)
            val probable = secondResults[2] as IngestResult.Inserted
            assertEquals(1, probable.duplicateCandidatesCreated)
            assertTrue(secondResults[3] is IngestResult.Inserted)
            assertTrue(secondResults[4] is IngestResult.DiscardedExactDuplicate)
            assertEquals(5_002, db.transactionDao().listAll().size)
        } finally {
            db.close()
        }
    }
}
