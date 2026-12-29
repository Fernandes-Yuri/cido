package br.com.cido

import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.importing.CsvImportMapping
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.DatabaseMaintenanceLock
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.di.AppContainer
import br.com.cido.ui.contas.StatementImportDialogs
import br.com.cido.ui.state.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StatementImportDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun choicesRecoverWithoutSavingStatementAndLargeFontPreviewDoesNotWriteUntilConfirmed() = runBlocking {
        withTimeout(90_000) {
            withFixture { container, root ->
                val service = StatementImportService(container)
                val input = File(root, "synthetic.csv").apply {
                    writeText("Data;Descricao;Valor;Conta\n" + (1..8).joinToString("\n") { "0$it/12/2026;PRIVATE-SYNTHETIC-$it;-${it},34;unknown-reference" } +
                        "\n01/12/2026;PRIVATE-SYNTHETIC-1;-1,34;unknown-reference\nINVALID;Rejected;-2,00;unknown-reference")
                }
                val handle = SavedStateHandle()
                val firstScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
                val secondScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
                try {
                    val first = withContext(Dispatchers.Main) {
                        StatementImportController(container.applicationContext, service, handle, UiMessageBus(), firstScope).also {
                            it.select(Uri.fromFile(input), "CSV")
                        }
                    }
                    first.state.first { it.phase == StatementImportPhase.CONFIGURING || it.phase == StatementImportPhase.ERROR }
                    assertEquals(StatementImportPhase.CONFIGURING, first.state.value.phase)
                    withContext(Dispatchers.Main) {
                        first.setAccount(CidoInitialSeeder.DEFAULT_ACCOUNT_ID)
                        first.setMapping(CsvImportMapping(0, 2, 1, accountIdentifierColumn = 3))
                    }
                    val saved = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })
                    assertFalse(handle.keys().any { handle.get<Any?>(it).toString().contains("PRIVATE-SYNTHETIC") })
                    firstScope.coroutineContext[Job]!!.cancelAndJoin()
                    val restored = withContext(Dispatchers.Main) {
                        StatementImportController(container.applicationContext, service, saved, UiMessageBus(), secondScope)
                    }
                    assertEquals(StatementImportPhase.RESUME, restored.state.value.phase)
                    assertTrue(container.database.transactionDao().listAll().isEmpty())
                    withContext(Dispatchers.Main) { restored.read() }
                    restored.state.first { it.phase == StatementImportPhase.CONFIGURING || it.phase == StatementImportPhase.ERROR }
                    assertEquals(3, restored.state.value.mapping.accountIdentifierColumn)
                    val accounts = container.database.accountDao().listAll()
                    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                        scenario.onActivity { activity ->
                            activity.setContent {
                                val state by restored.state.collectAsStateWithLifecycle()
                                val density = LocalDensity.current
                                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                                    CidoTheme { StatementImportDialogs(restored, state, accounts) }
                                }
                            }
                        }
                        compose.onNodeWithText("Ver prévia").assertIsDisplayed().performClick()
                        compose.waitUntil(20_000) { restored.state.value.phase in setOf(StatementImportPhase.READY, StatementImportPhase.ERROR) }
                        assertEquals(StatementImportPhase.READY, restored.state.value.phase)
                        assertEquals(8, restored.state.value.estimate?.newCandidates)
                        assertEquals(1, restored.state.value.estimate?.exactDuplicates)
                        assertEquals(1, restored.state.value.estimate?.rejectedRows)
                        assertTrue(container.database.transactionDao().listAll().isEmpty())
                        compose.onNodeWithText("Confirmar importação").assertIsDisplayed()
                        scenario.recreate()
                        scenario.onActivity { activity ->
                            activity.setContent {
                                val state by restored.state.collectAsStateWithLifecycle()
                                CidoTheme { StatementImportDialogs(restored, state, accounts) }
                            }
                        }
                        compose.onNodeWithText("Confirmar importação").assertIsDisplayed()
                        compose.runOnIdle { restored.confirm(); restored.confirm() }
                        compose.waitUntil(30_000) { restored.state.value.phase in setOf(StatementImportPhase.SUCCESS, StatementImportPhase.ERROR) }
                        assertEquals(StatementImportPhase.SUCCESS, restored.state.value.phase)
                        assertEquals(8, restored.state.value.result?.inserted)
                        assertEquals(1, restored.state.value.result?.discardedExact)
                        assertEquals(1, restored.state.value.result?.skippedInvalid)
                        assertEquals(8, container.database.transactionDao().listAll().size)
                        assertTrue(saved.keys().isEmpty())
                    }
                } finally {
                    firstScope.coroutineContext[Job]!!.cancelAndJoin()
                    secondScope.coroutineContext[Job]!!.cancelAndJoin()
                }
            }
        }
    }

    @Test
    fun cancellationDuringRealSqlCipherBatchRollsBackEveryRowAndOrigin() = runBlocking {
        withTimeout(60_000) {
            withFixture { container, root ->
                val service = StatementImportService(container)
                val input = File(root, "synthetic.csv").apply { writeText("Data;Descricao;Valor\n01/12/2026;Synthetic;-12,34") }
                val pending = service.previewCsv(Uri.fromFile(input))
                val single = service.prepareCsv(pending, CsvImportMapping(0, 2, 1), CidoInitialSeeder.DEFAULT_ACCOUNT_ID)
                val batch = PreparedStatementImport((1..100).map { index -> single.requests.single().copy(
                    externalId = "synthetic-$index", payloadHash = CidoRepository.sha256Hex("synthetic-cancel-$index"),
                    amountCents = 1000L + index, counterpartyRaw = "Synthetic cancel $index") }, 0, SourceType.CSV, "UTF-8")
                var cancelled = false
                try { service.commit(batch) { done, _ -> if (done == 25) throw CancellationException("Synthetic cancellation") } }
                catch (_: CancellationException) { cancelled = true }
                assertTrue(cancelled)
                assertTrue(container.database.transactionDao().listAll().isEmpty())
                assertTrue(container.database.transactionSourceDao().listAll().isEmpty())
                val account = requireNotNull(container.database.accountDao().getById(CidoInitialSeeder.DEFAULT_ACCOUNT_ID))
                container.database.accountDao().upsert(account.copy(isArchived = true))
                var refused = false
                try { service.commit(single) } catch (_: IllegalArgumentException) { refused = true }
                assertTrue(refused)
                assertTrue(container.database.transactionDao().listAll().isEmpty())
                container.database.accountDao().upsert(account)
                assertEquals(1, service.commit(single).inserted)
                assertEquals(0, service.estimate(single).newCandidates)
                assertEquals(1, service.commit(single).discardedExact)
            }
        }
    }

    private suspend fun withFixture(block: suspend (AppContainer, File) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val real = (context.applicationContext as CidoApplication).container
        val root = File(context.noBackupFilesDir, "statement-import-${UUID.randomUUID()}").apply { mkdirs() }
        val name = "statement-import-${UUID.randomUUID()}.db"
        val key = UUID.randomUUID().toString().toByteArray()
        val db = CidoDatabaseFactory.open(context, key.copyOf(), name)
        val container = object : AppContainer by real {
            override val database = db
            override val repository = CidoRepository(db)
            override val maintenanceLock = DatabaseMaintenanceLock()
            override val databaseGeneration = MutableStateFlow(0)
        }
        try { CidoInitialSeeder.seedIfNeeded(db); block(container, root) }
        finally { db.close(); context.deleteDatabase(name); key.fill(0); root.deleteRecursively() }
    }
}
