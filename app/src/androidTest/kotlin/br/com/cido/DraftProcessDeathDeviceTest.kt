package br.com.cido

import android.os.Process
import java.io.File
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.ui.state.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Host stops the actual app process between the two invocations; no Bundle is passed between them. */
class DraftProcessDeathDeviceTest {
    @Test fun recoverProtectedFormsAfterTheHostForceStopsTheProcess() = runBlocking {
        val stage = InstrumentationRegistry.getArguments().getString("cidoDraftStage")
        assumeTrue(stage == "seed" || stage == "verify")
        withTimeout(60_000) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val container = (context.applicationContext as CidoApplication).container
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            val messages = UiMessageBus()
            val manual = withContext(Dispatchers.Main) { ManualEntryController(container, messages, scope).also { it.open() } }
            val extrato = withContext(Dispatchers.Main) { ExtratoViewModel(container, SavedStateHandle(), messages) }
            val market = withContext(Dispatchers.Main) { MarketScannerViewModel(container, SavedStateHandle(), messages) }
            try {
                val source = requireNotNull(container.database.transactionSourceDao().findByExternalId("MANUAL", "cido-upgrade-0"))
                val edit = withContext(Dispatchers.Main) { extrato.transactionEditor(source.transactionId).also { it.open() } }
                val form = withContext(Dispatchers.Main) { market.marketForm }
                manual.state.first { !it.loading }; edit.state.first { !it.loading }; form.state.first { !it.loading }
                val pidMarker = File(context.noBackupFilesDir, "cido-draft-process-id")
                if (stage == "seed") {
                    withContext(Dispatchers.Main) {
                        manual.update(manual.state.value.draft.copy(amountText = "45,67", counterparty = "Synthetic cold manual",
                            accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID, categoryId = DefaultPfCategories.ALIMENTACAO.id))
                        edit.update(edit.state.value.draft.copy(notes = "Synthetic cold edit"))
                        form.update(form.state.value.draft.copy(cartText = "Synthetic cold market", planText = "Synthetic cold plan",
                            editorKey = "new", editorOpen = true, editor = PurchaseItemDraft(title = "Synthetic cold item", price = "12,34")))
                    }
                    manual.state.first { it.persisted }; edit.state.first { it.persisted }; form.state.first { it.persisted }
                    assertEquals(2, container.database.transactionDao().listAll().size)
                    pidMarker.outputStream().use { it.write(Process.myPid().toString().toByteArray()); it.fd.sync() }
                } else {
                    assertNotEquals(pidMarker.readText().toInt(), Process.myPid())
                    assertEquals("45,67", manual.state.value.draft.amountText)
                    assertEquals("Synthetic cold manual", manual.state.value.draft.counterparty)
                    assertEquals("Synthetic cold edit", edit.state.value.draft.notes)
                    assertFalse(edit.state.value.inaccessible)
                    assertEquals("Synthetic cold market", form.state.value.draft.cartText)
                    assertEquals("Synthetic cold plan", form.state.value.draft.planText)
                    assertEquals("Synthetic cold item", form.state.value.draft.editor.title)
                    assertTrue(form.state.value.draft.editorOpen)
                    assertEquals(2, container.database.transactionDao().listAll().size)
                    withContext(Dispatchers.Main) {
                        manual.save(CidoInitialSeeder.DEFAULT_ACCOUNT_ID, DefaultPfCategories.ALIMENTACAO.id)
                        manual.save(CidoInitialSeeder.DEFAULT_ACCOUNT_ID, DefaultPfCategories.ALIMENTACAO.id)
                    }
                    manual.state.first { it.completed }
                    assertEquals(3, container.database.transactionDao().listAll().size)
                    File(context.noBackupFilesDir, "cido-draft-process-verified").writeText("CIDO_PROCESS_RECOVERY_VERIFIED manual=true edit=true market=true repeatedSave=once\n")
                    println("CIDO_PROCESS_RECOVERY_VERIFIED manual=true edit=true market=true repeatedSave=once")
                }
            } finally {
                scope.coroutineContext[Job]!!.cancelAndJoin()
                extrato.viewModelScope.coroutineContext[Job]!!.cancelAndJoin()
                market.viewModelScope.coroutineContext[Job]!!.cancelAndJoin()
            }
        }
    }
}
