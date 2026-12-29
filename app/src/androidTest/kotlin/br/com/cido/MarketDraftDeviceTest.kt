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
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.json.CidoJson
import br.com.cido.di.AppContainer
import br.com.cido.ui.market.MarketScreen
import br.com.cido.ui.state.*
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MarketDraftDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun marketInputAndEditorRecoverWithoutReplayingCommandsAndWritesSurviveTheComposition() = runBlocking {
        withTimeout(90_000) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val real = (context.applicationContext as CidoApplication).container
            val root = File(context.noBackupFilesDir, "market-draft-${UUID.randomUUID()}").apply { mkdirs() }
            val wrapped = object : ContextWrapper(context) { override fun getNoBackupFilesDir(): File = root }
            val name = "market-draft-${UUID.randomUUID()}.db"
            val key = UUID.randomUUID().toString().toByteArray()
            val db = CidoDatabaseFactory.open(context, key.copyOf(), name)
            val container = object : AppContainer by real {
                override val applicationContext = wrapped
                override val database = db
                override val repository = CidoRepository(db)
                override val maintenanceLock = DatabaseMaintenanceLock()
                override val databaseGeneration = MutableStateFlow(0)
            }
            val models = mutableListOf<MarketScannerViewModel>()
            suspend fun model() = withContext(Dispatchers.Main) {
                MarketScannerViewModel(container, SavedStateHandle(), UiMessageBus()).also { models.add(it) }
            }
            suspend fun stop(model: MarketScannerViewModel) { model.viewModelScope.coroutineContext[Job]!!.cancelAndJoin() }
            try {
                CidoInitialSeeder.seedIfNeeded(db)
                val first = model()
                first.marketForm.state.first { !it.loading }
                withContext(Dispatchers.Main) { first.marketForm.update(MarketFormDraft(
                    cartText = "Synthetic private cart entry", planText = "Synthetic private shopping plan", budgetText = "150,00",
                    editorKey = "new", editorOpen = true, editor = PurchaseItemDraft(title = "Synthetic protected item", price = "12,34"),
                )) }
                first.marketForm.state.first { it.persisted }
                val ciphertext = File(root, "cido-form-market-input").readBytes().toString(Charsets.ISO_8859_1)
                assertFalse(ciphertext.contains("Synthetic private cart entry"))
                assertFalse(ciphertext.contains("Synthetic protected item"))
                stop(first)
                val recovered = model()
                val form = recovered.marketForm
                form.state.first { !it.loading }
                assertEquals("Synthetic private cart entry", form.state.value.draft.cartText)
                assertEquals("Synthetic private shopping plan", form.state.value.draft.planText)
                assertEquals("150,00", form.state.value.draft.budgetText)
                assertEquals("Synthetic protected item", form.state.value.draft.editor.title)
                assertTrue(form.state.value.draft.editorOpen)
                val store = EncryptedDraftStore(wrapped)
                val saved = requireNotNull(withContext(Dispatchers.IO) { store.read("market-input") })
                val profile = requireNotNull(db.localProfileDao().get(br.com.cido.core.data.local.entity.LocalProfileEntity.LOCAL_PROFILE_ID))
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    fun content() { scenario.onActivity { activity -> activity.setContent {
                        val density = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                            CidoTheme { MarketScreen(recovered, profile, false, {}, {}, {}, {}) }
                        }
                    } } }
                    content()
                    compose.onNodeWithText("Synthetic protected item").performScrollTo().assertIsDisplayed()
                    scenario.recreate(); content()
                    compose.onNodeWithText("Synthetic protected item").performScrollTo().assertIsDisplayed()
                    scenario.onActivity { it.setContent { } }
                    val session = recovered.getOrCreateOpenShoppingSession("Synthetic store")
                    val itemId = form.state.value.draft.operationId
                    val edit = PurchaseEdit("Synthetic protected item", null, 1000, 1234, "REGULAR", null, false)
                    val gate = CompletableDeferred<Unit>()
                    var calls = 0
                    withContext(Dispatchers.Main) {
                        form.run {
                            calls++
                            gate.await()
                            recovered.addDraftItem(session, edit, itemId)
                        }
                        form.run { calls++; fail("Repeated confirmation must not start another operation") }
                    }
                    assertTrue(form.state.value.busy)
                    gate.complete(Unit)
                    form.state.first { !it.busy }
                    assertEquals(1, calls)
                    assertEquals(itemId, recovered.addDraftItem(session, edit, itemId))
                    assertEquals(1, db.shoppingSessionDao().listItems(session).size)
                    assertEquals(1234L, db.shoppingSessionDao().getById(session)?.totalCents)
                    // Simulate death after Room commit but before the pending journal was cleaned.
                    stop(recovered)
                    val interrupted = JsonObject(CidoJson.parseToJsonElement(saved).jsonObject + mapOf(
                        "pending" to JsonPrimitive(true), "pendingId" to JsonPrimitive(itemId),
                    ))
                    withContext(Dispatchers.IO) { store.write("market-input", interrupted.toString()) }
                    val afterCommit = model()
                    afterCommit.marketForm.state.first { !it.loading }
                    assertFalse(afterCommit.marketForm.state.value.needsReview)
                    assertFalse(afterCommit.marketForm.state.value.draft.editorOpen)
                    assertEquals("", afterCommit.marketForm.state.value.draft.cartText)
                    assertEquals(1, db.shoppingSessionDao().listItems(session).size)
                    assertTrue(afterCommit.marketForm.state.value.message.orEmpty().contains("já está no cupom"))
                    withContext(Dispatchers.Main) { afterCommit.marketForm.run { throw IOException("Synthetic expected failure") } }
                    afterCommit.marketForm.state.first { it.needsReview }
                    stop(afterCommit)
                    val interruptedBeforeWrite = model()
                    interruptedBeforeWrite.marketForm.state.first { !it.loading }
                    assertTrue(interruptedBeforeWrite.marketForm.state.value.needsReview)
                    var replayed = false
                    withContext(Dispatchers.Main) { interruptedBeforeWrite.marketForm.run { replayed = true } }
                    assertFalse(replayed)
                    assertEquals(1, db.shoppingSessionDao().listItems(session).size)
                    withContext(Dispatchers.Main) { interruptedBeforeWrite.marketForm.discard() }
                    interruptedBeforeWrite.marketForm.state.first { !it.loading && !it.needsReview }
                    assertEquals("", interruptedBeforeWrite.marketForm.state.value.draft.planText)
                }
            } finally {
                models.forEach { stop(it) }
                db.close(); context.deleteDatabase(name); key.fill(0); root.deleteRecursively()
            }
        }
    }
}
