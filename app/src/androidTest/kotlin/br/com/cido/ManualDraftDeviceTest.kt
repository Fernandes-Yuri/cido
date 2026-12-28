package br.com.cido

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.DatabaseMaintenanceLock
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.di.AppContainer
import br.com.cido.ui.state.EncryptedDraftStore
import br.com.cido.ui.state.ManualEntryController
import br.com.cido.ui.state.ManualEntryState
import br.com.cido.ui.state.UiMessageBus
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManualDraftDeviceTest {
    @Test
    fun encryptedDraftRecoversAfterControllerDeathAndCommittedIdentityCannotBeInsertedTwice() = runBlocking {
        withTimeout(60_000) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val real = (context.applicationContext as CidoApplication).container
            val root = File(context.noBackupFilesDir, "manual-draft-${UUID.randomUUID()}").apply { mkdirs() }
            val wrapped = object : ContextWrapper(context) { override fun getNoBackupFilesDir(): File = root }
            val name = "manual-draft-${UUID.randomUUID()}.db"
            val key = UUID.randomUUID().toString().toByteArray()
            val db = CidoDatabaseFactory.open(context, key.copyOf(), name)
            val container = object : AppContainer by real {
                override val applicationContext = wrapped
                override val database = db
                override val repository = CidoRepository(db)
                override val maintenanceLock = DatabaseMaintenanceLock()
                override val databaseGeneration = MutableStateFlow(0)
            }
            val scopes = mutableListOf<CoroutineScope>()
            suspend fun controller(): ManualEntryController = withContext(Dispatchers.Main) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scopes.add(it) }
                ManualEntryController(container, UiMessageBus(), scope).also { it.open() }
            }
            suspend fun ManualEntryController.ready(): ManualEntryState = state.first { !it.loading }
            try {
                CidoInitialSeeder.seedIfNeeded(db)
                val first = controller()
                first.ready()
                withContext(Dispatchers.Main) {
                    first.update(first.state.value.draft.copy(amountText = "12,34", counterparty = "Synthetic manual merchant",
                        notes = "Synthetic private note", accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID))
                }
                first.state.first { it.persisted }
                val store = EncryptedDraftStore(wrapped)
                val persistedJson = requireNotNull(withContext(Dispatchers.IO) { store.read("manual-transaction") })
                val ciphertext = File(root, "cido-form-manual-transaction").readBytes().toString(Charsets.ISO_8859_1)
                assertFalse(ciphertext.contains("Synthetic manual merchant"))
                assertFalse(ciphertext.contains("Synthetic private note"))
                val originalOperation = first.state.value.draft.operationId
                scopes.first().coroutineContext[Job]!!.cancelAndJoin()

                val restored = controller()
                val resumed = restored.ready()
                assertEquals("12,34", resumed.draft.amountText)
                assertEquals("Synthetic manual merchant", resumed.draft.counterparty)
                assertEquals(originalOperation, resumed.draft.operationId)
                withContext(Dispatchers.Main) {
                    restored.save(CidoInitialSeeder.DEFAULT_ACCOUNT_ID, null)
                    restored.save(CidoInitialSeeder.DEFAULT_ACCOUNT_ID, null) // Repeated tap.
                }
                restored.state.first { it.completed }
                assertEquals(1, db.transactionDao().listAll().size)

                // Simulate process death after Room commit and before deleting the durable draft.
                withContext(Dispatchers.IO) { store.write("manual-transaction", persistedJson) }
                val afterAmbiguousDeath = controller()
                assertTrue(afterAmbiguousDeath.ready().completed)
                assertEquals(1, db.transactionDao().listAll().size)
                assertNull(withContext(Dispatchers.IO) { store.read("manual-transaction") })

                val fresh = controller()
                assertEquals("", fresh.ready().draft.counterparty)
                val account = requireNotNull(db.accountDao().getById(CidoInitialSeeder.DEFAULT_ACCOUNT_ID))
                db.accountDao().upsert(account.copy(isArchived = true))
                withContext(Dispatchers.Main) {
                    fresh.update(fresh.state.value.draft.copy(amountText = "90,00", counterparty = "Synthetic archived account"))
                    fresh.save(account.id, null)
                }
                val denied = fresh.state.first { !it.saving && it.errorMessage != null }
                assertTrue(requireNotNull(denied.errorMessage).contains("não está ativa"))
                assertEquals("90,00", denied.draft.amountText)
                assertEquals(1, db.transactionDao().listAll().size)
                withContext(Dispatchers.Main) { fresh.discard() }
                fresh.state.first { !it.loading && it.draft.counterparty.isEmpty() }
                assertNull(withContext(Dispatchers.IO) { store.read("manual-transaction") })
            } finally {
                scopes.forEach { it.coroutineContext[Job]!!.cancelAndJoin() }
                db.close(); context.deleteDatabase(name); key.fill(0); root.deleteRecursively()
            }
        }
    }
}
