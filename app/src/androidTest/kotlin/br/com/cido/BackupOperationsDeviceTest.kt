package br.com.cido

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.DatabaseMaintenanceLock
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.vault.manager.VaultBackupManager
import br.com.cido.di.AppContainer
import br.com.cido.ui.state.CofreViewModel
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
class BackupOperationsDeviceTest {
    @Test
    fun verifiedPreviewAndPreviousCopySurviveNavigationAndFailedPrebackupDoesNotReplaceData() = runBlocking {
        withTimeout(90_000) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val real = (context.applicationContext as CidoApplication).container
            val name = "backup-operations-${UUID.randomUUID()}.db"
            val key = UUID.randomUUID().toString().toByteArray()
            val root = File(context.noBackupFilesDir, "backup-operations-${UUID.randomUUID()}").apply { mkdirs() }
            val db = CidoDatabaseFactory.open(context, key.copyOf(), name)
            val repository = CidoRepository(db)
            val manager = VaultBackupManager(context, stagingRootDir = File(root, "staging"))
            val container = object : AppContainer by real {
                override val database = db
                override val repository = repository
                override val vaultBackupManager = manager
                override val maintenanceLock = DatabaseMaintenanceLock()
                override val databaseGeneration = MutableStateFlow(0)
            }
            val handle = SavedStateHandle()
            val messages = UiMessageBus()
            val vm = withContext(Dispatchers.Main) { CofreViewModel(container, handle, messages) }
            val operations = withContext(Dispatchers.Main) { vm.backupOperations }
            suspend fun awaitIdle() { operations.state.first { it.busyMessage == null } }
            try {
                CidoInitialSeeder.seedIfNeeded(db)
                val original = File(root, "original.vault")
                val originalPassword = "SyntheticBackupPassword#2026".toCharArray()
                withContext(Dispatchers.Main) { operations.export(Uri.fromFile(original), originalPassword) }
                awaitIdle()
                assertTrue(original.exists())
                assertTrue(originalPassword.all { it == '\u0000' })
                repository.ingestTransaction(IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 1234L,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = 1_800_000_000_000L,
                    counterpartyRaw = "Synthetic recent transaction",
                    sourceType = SourceType.MANUAL,
                    payloadHash = CidoRepository.sha256Hex("synthetic-new-transaction"),
                ), nowEpochMs = 1_800_000_000_000L)
                withContext(Dispatchers.Main) {
                    operations.prepare(Uri.fromFile(original), null, "SyntheticBackupPassword#2026".toCharArray())
                }
                awaitIdle()
                assertEquals(0, operations.state.value.preview?.transactionCount)
                assertEquals(1, operations.state.value.currentCounts?.transactions)
                // The same VM/controller is retained when Compose leaves/re-enters or rotates.
                assertSame(operations, vm.backupOperations)
                val currentCopy = File(root, "before-restore.vault")
                withContext(Dispatchers.Main) {
                    operations.export(Uri.fromFile(currentCopy), "SyntheticBackupPassword#2026".toCharArray())
                }
                awaitIdle()
                assertEquals(0, operations.state.value.preview?.transactionCount)
                assertEquals(1, vm.currentRestoreCounts().transactions)
                currentCopy.inputStream().use { manager.prepareRestore(it, "SyntheticBackupPassword#2026".toCharArray()) }.use {
                    assertEquals(1, it.preview.transactionCount)
                }
                val failedPassword = "SyntheticBackupPassword#2026".toCharArray()
                withContext(Dispatchers.Main) {
                    operations.export(Uri.parse("content://br.com.cido.synthetic.missing/new.vault"), failedPassword)
                }
                awaitIdle()
                assertTrue(failedPassword.all { it == '\u0000' })
                assertNotNull(operations.state.value.preview)
                assertEquals(1, vm.currentRestoreCounts().transactions)
                withContext(Dispatchers.Main) { operations.discardRestore() }
                assertNull(operations.state.value.preview)
                assertEquals(1, vm.currentRestoreCounts().transactions)
                assertFalse(handle.keys().any { it.contains("password", true) || it.contains("secret", true) })
            } finally {
                withContext(Dispatchers.Main) { operations.close() }
                db.close(); context.deleteDatabase(name); key.fill(0); root.deleteRecursively()
            }
        }
    }
}
