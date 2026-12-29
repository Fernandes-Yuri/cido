package br.com.cido

import android.content.ContextWrapper
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.*
import br.com.cido.core.data.repository.*
import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.*
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.time.ClockProvider
import br.com.cido.di.AppContainer
import br.com.cido.ui.extrato.TransactionDetailDialog
import br.com.cido.ui.state.*
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EditDraftDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun encryptedEditRecoversAfterRecreationAndProcessLossWithoutRepeatingTheRuleOrCommit() = runBlocking {
        withTimeout(90_000) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val real = (context.applicationContext as CidoApplication).container
            val root = File(context.noBackupFilesDir, "edit-draft-${UUID.randomUUID()}").apply { mkdirs() }
            val wrapped = object : ContextWrapper(context) { override fun getNoBackupFilesDir(): File = root }
            val name = "edit-draft-${UUID.randomUUID()}.db"
            val key = UUID.randomUUID().toString().toByteArray()
            val db = CidoDatabaseFactory.open(context, key.copyOf(), name)
            var time = 1_798_459_200_000L
            val clock = object : ClockProvider {
                override fun zoneId() = ZoneOffset.ofHours(-3)
                override fun nowInstant() = Instant.ofEpochMilli(time)
            }
            val container = object : AppContainer by real {
                override val applicationContext = wrapped
                override val database = db
                override val repository = CidoRepository(db, clockProvider = clock)
                override val maintenanceLock = DatabaseMaintenanceLock()
                override val databaseGeneration = MutableStateFlow(0)
                override val clockProvider = clock
            }
            val models = mutableListOf<ExtratoViewModel>()
            suspend fun model() = withContext(Dispatchers.Main) {
                ExtratoViewModel(container, SavedStateHandle(), UiMessageBus()).also { models.add(it) }
            }
            suspend fun stop(model: ExtratoViewModel) { model.viewModelScope.coroutineContext[Job]!!.cancelAndJoin() }
            try {
                CidoInitialSeeder.seedIfNeeded(db)
                val account = CidoInitialSeeder.DEFAULT_ACCOUNT_ID
                val category = DefaultPfCategories.ALIMENTACAO.id
                val id = (container.repository.ingestTransaction(IngestTransactionRequest(account, 1234,
                    TransactionDirection.EXPENSE, time, counterpartyRaw = "Synthetic original", sourceType = SourceType.MANUAL,
                    payloadHash = CidoRepository.sha256Hex("synthetic-edit-original"), manualCategoryId = category), time) as IngestResult.Inserted).transactionId
                val original = requireNotNull(db.transactionDao().getById(id))
                val firstModel = model()
                val first = withContext(Dispatchers.Main) { firstModel.transactionEditor(id).also { it.open() } }
                first.state.first { !it.loading }
                withContext(Dispatchers.Main) { first.update(first.state.value.draft.copy(amountText = "45,67",
                    counterparty = "Synthetic edited merchant", notes = "Synthetic private edit note", createRule = true)) }
                first.state.first { it.persisted }
                val file = root.listFiles()!!.single { it.name.startsWith("cido-form-transaction-edit-") }
                val draftId = file.name.removePrefix("cido-form-")
                val store = EncryptedDraftStore(wrapped)
                val encryptedText = file.readBytes().toString(Charsets.ISO_8859_1)
                assertFalse(encryptedText.contains("Synthetic edited merchant"))
                assertFalse(encryptedText.contains("Synthetic private edit note"))
                val beforeCommit = requireNotNull(withContext(Dispatchers.IO) { store.read(draftId) })
                val accounts = db.accountDao().listAll()
                val categories = db.categoryDao().listAll()
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    fun content(viewModel: ExtratoViewModel) { scenario.onActivity { activity -> activity.setContent {
                        val density = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                            CidoTheme { TransactionDetailDialog(viewModel, original, accounts, categories, false, {}) }
                        }
                    } } }
                    content(firstModel)
                    compose.onNodeWithText("Synthetic edited merchant").performScrollTo().assertIsDisplayed()
                    scenario.recreate(); content(firstModel)
                    compose.onNodeWithText("Synthetic edited merchant").performScrollTo().assertIsDisplayed()
                    scenario.onActivity { it.setContent { } }
                    stop(firstModel)
                    // A backwards clock must preserve the encrypted draft instead of silently deleting it.
                    time -= 3_600_000L
                    val recoveredModel = model()
                    val recovered = withContext(Dispatchers.Main) { recoveredModel.transactionEditor(id).also { it.open() } }
                    recovered.state.first { !it.loading }
                    assertEquals("45,67", recovered.state.value.draft.amountText)
                    assertTrue(recovered.state.value.draft.createRule)
                    assertTrue(recovered.state.value.errorMessage.orEmpty().contains("relógio"))
                    val bankAccount = requireNotNull(db.accountDao().getById(account))
                    db.accountDao().upsert(bankAccount.copy(isArchived = true))
                    withContext(Dispatchers.Main) { recovered.save(account, category) }
                    recovered.state.first { !it.saving && it.errorMessage != null }
                    assertEquals(1234L, db.transactionDao().getById(id)?.amountCents)
                    assertEquals("45,67", recovered.state.value.draft.amountText)
                    db.accountDao().upsert(bankAccount)
                    content(recoveredModel)
                    compose.onNodeWithText("Salvar").performClick()
                    withContext(Dispatchers.Main) { recovered.save(account, category) }
                    recovered.state.first { it.completed }
                    assertEquals(4567L, db.transactionDao().getById(id)?.amountCents)
                    assertEquals(1, db.transactionDao().listAll().size)
                    assertEquals(2, db.transactionSourceDao().listForTransaction(id).size)
                    assertEquals(1, db.merchantRuleDao().listEnabled().count { it.source == "USER" })
                    // Room committed, but the process died before durable draft cleanup.
                    scenario.onActivity { it.setContent { } }
                    stop(recoveredModel)
                    withContext(Dispatchers.IO) { store.write(draftId, beforeCommit) }
                    val afterCommitModel = model()
                    val alreadySaved = withContext(Dispatchers.Main) { afterCommitModel.transactionEditor(id).also { it.open() } }
                    alreadySaved.state.first { !it.loading }
                    assertTrue(alreadySaved.state.value.completed)
                    assertNull(withContext(Dispatchers.IO) { store.read(draftId) })
                    assertEquals(1, db.merchantRuleDao().listEnabled().count { it.source == "USER" })

                    // A different edit changed the transaction while this draft was closed.
                    val staleModel = model()
                    val stale = withContext(Dispatchers.Main) { staleModel.transactionEditor(id).also { it.open() } }
                    stale.state.first { !it.loading }
                    withContext(Dispatchers.Main) { stale.update(stale.state.value.draft.copy(notes = "Synthetic unsaved note")) }
                    stale.state.first { it.persisted }
                    stop(staleModel)
                    val current = requireNotNull(db.transactionDao().getById(id))
                    time += 10_000L
                    afterCommitModel.updateTransaction(current, 7890, TransactionDirection.EXPENSE, current.occurredAtEpochMs,
                        current.counterpartyRaw, category, current.subcategoryId, "Synthetic different edit", false)
                    val conflictModel = model()
                    val conflict = withContext(Dispatchers.Main) { conflictModel.transactionEditor(id).also { it.open() } }
                    conflict.state.first { !it.loading }
                    assertTrue(conflict.state.value.inaccessible)
                    assertEquals("Synthetic unsaved note", conflict.state.value.draft.notes)
                    withContext(Dispatchers.Main) { conflict.save(account, category) }
                    assertEquals(7890L, db.transactionDao().getById(id)?.amountCents)
                    withContext(Dispatchers.Main) { conflict.discard() }
                    conflict.state.first { !it.loading && !it.inaccessible }
                    assertEquals("Synthetic different edit", conflict.state.value.draft.notes)
                    withContext(Dispatchers.Main) { conflict.delete(); conflict.delete() }
                    conflict.state.first { it.completed }
                    assertNull(db.transactionDao().getById(id))
                    assertNull(withContext(Dispatchers.IO) { store.read(draftId) })
                }
            } finally {
                models.forEach { stop(it) }
                db.close(); context.deleteDatabase(name); key.fill(0); root.deleteRecursively()
            }
        }
    }
}
