package br.com.cido

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.*
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.repository.*
import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.*
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.di.AppContainer
import br.com.cido.ui.contas.PaymentReviewDialog
import br.com.cido.ui.state.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PaymentLedgerDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val now = 1_798_459_200_000L
    private val category = DefaultPfCategories.ALIMENTACAO.id

    @Test fun captureBeforeAndAfterPurchasePreservesItemsOriginsAndSingleExpenseForCheckingCardAndDefault() = runBlocking {
        withFixture { container ->
            val db = container.database
            val ledger = PaymentLedger(db, container.repository)
            val model = MarketScannerViewModel(container, SavedStateHandle(), UiMessageBus())
            for ((index, type) in listOf("CHECKING", "CREDIT_CARD", "DEFAULT").withIndex()) {
                val account = if (type == "DEFAULT") CidoInitialSeeder.DEFAULT_ACCOUNT_ID else "synthetic-$type"
                if (type != "DEFAULT") db.accountDao().upsert(AccountEntity(account, "Synthetic $type", type,
                    createdAt = now, updatedAt = now, closingDay = if (type == "CREDIT_CARD") 25 else null,
                    dueDay = if (type == "CREDIT_CARD") 5 else null))
                suspend fun bank(tag: String, amount: Long): String = (container.repository.ingestTransaction(
                    request(account, amount, "bank-$index-$tag", SourceType.NOTIFICATION), now,
                ) as IngestResult.Inserted).transactionId
                suspend fun cart(amount: Long): String {
                    val session = model.getOrCreateOpenShoppingSession("Synthetic store")
                    model.addDraftItem(session, PurchaseEdit("Synthetic rice", null, 1000, amount, "REGULAR", null, false))
                    return session
                }
                val bankBefore = bank("before", 1234)
                val first = cart(1234)
                assertTrue(ledger.candidates(account, 1234, "EXPENSE", now).any { it.id == bankBefore })
                assertEquals(bankBefore, container.repository.finalizeShoppingSession(first, account, category, null,
                    nowEpochMs = now, linkedTransactionId = bankBefore))
                assertEquals(bankBefore, container.repository.finalizeShoppingSession(first, account, category, null,
                    nowEpochMs = now, linkedTransactionId = bankBefore))
                assertEquals(2, db.transactionSourceDao().listForTransaction(bankBefore).size)
                assertEquals(1, db.shoppingSessionDao().listItems(first).size)
                assertTrue(ledger.candidates(account, 1234, "EXPENSE", now).isEmpty())

                val second = cart(5678)
                val original = requireNotNull(container.repository.finalizeShoppingSession(second, account, category, null, nowEpochMs = now))
                val itemIds = db.shoppingSessionDao().listItems(second).map { it.id }
                val bankAfter = bank("after", 5678)
                assertEquals(bankAfter, ledger.reconcilePurchase(original, bankAfter, now))
                assertEquals(bankAfter, ledger.reconcilePurchase(original, bankAfter, now))
                assertEquals(bankAfter, db.shoppingSessionDao().getById(second)?.transactionId)
                assertEquals(itemIds, db.shoppingSessionDao().listItems(second).map { it.id })
                assertEquals(2, db.transactionSourceDao().listForTransaction(bankAfter).size)
                assertEquals("MERGED", db.transactionDao().getById(original)?.status)
                assertFalse(db.duplicateCandidateDao().listOpen().any {
                    setOf(it.primaryTxId, it.candidateTxId) == setOf(original, bankAfter)
                })
                val active = db.transactionDao().listAll().filter { it.accountId == account && it.status != "MERGED" }
                assertEquals(2, active.size)
                assertEquals(6912L, active.sumOf { it.amountCents })
                assertTrue(active.all { it.accountId == account })
            }
        }
    }

    @Test fun archivedChangedOrIncompatibleAccountCannotAttachOrWrite() = runBlocking {
        withFixture { container ->
            val db = container.database
            val ledger = PaymentLedger(db, container.repository)
            val account = requireNotNull(db.accountDao().getById(CidoInitialSeeder.DEFAULT_ACCOUNT_ID))
            val bank = (container.repository.ingestTransaction(request(account.id, 1000, "bank", SourceType.NOTIFICATION), now) as IngestResult.Inserted).transactionId
            suspend fun reject(action: suspend () -> Unit) {
                try { action(); fail("Expected rejected payment") } catch (_: IllegalArgumentException) { }
            }
            for (invalid in listOf(
                request(account.id, 999, "wrong-amount"),
                request(account.id, 1000, "wrong-direction").copy(direction = TransactionDirection.INCOME),
                request(account.id, 1000, "wrong-date").copy(occurredAtEpochMs = now + PaymentLedger.WINDOW_MS + 1),
            )) reject { ledger.record(invalid, bank, now) }
            val otherAccount = "synthetic-other-account"
            db.accountDao().upsert(account.copy(id = otherAccount, name = "Synthetic other account"))
            reject { ledger.record(request(otherAccount, 1000, "wrong-account"), bank, now) }
            db.accountDao().upsert(account.copy(isArchived = true))
            reject { ledger.record(request(account.id, 1000, "archived-link"), bank, now) }
            reject { ledger.record(request(account.id, 1000, "archived-new"), null, now) }
            assertEquals(1, db.transactionDao().listAll().size)
            assertEquals(1, db.transactionSourceDao().listAll().size)
        }
    }

    @Test fun paymentChoiceSurvivesRecreationAndRepeatedConfirmationWritesOnceOutsideComposition() = runBlocking {
        withTimeout(60_000) {
            withFixture { container ->
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
                try {
                    val gate = CompletableDeferred<Unit>()
                    var calls = 0
                    val controller = withContext(Dispatchers.Main) {
                        PaymentReviewController(container, scope).also { review ->
                            review.prepare {
                                PaymentReviewRequest("Conferir pagamento", 1234, TransactionDirection.EXPENSE, now) { account, linked ->
                                    calls++
                                    gate.await()
                                    PaymentLedger(container.database, container.repository).record(request(account, 1234, "controller"), linked, now)
                                    "Pagamento salvo"
                                }
                            }
                        }
                    }
                    controller.state.first { !it.loading }
                    assertNull(controller.state.value.accountId)
                    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                        fun content() { scenario.onActivity { activity -> activity.setContent {
                            val density = LocalDensity.current
                            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                                CidoTheme { PaymentReviewDialog(controller, false) }
                            }
                        } } }
                        content()
                        compose.onNodeWithText("Conta Principal", substring = true).performScrollTo().performClick()
                        controller.state.first { !it.loading && it.accountId != null }
                        scenario.recreate(); content()
                        compose.onNodeWithText("Confirmar registro").performClick()
                        withContext(Dispatchers.Main) { controller.confirm(); controller.dismiss() }
                        assertTrue(controller.state.value.writing)
                        // Dispose UI while the ViewModel operation is in flight.
                        scenario.onActivity { it.setContent { } }
                        gate.complete(Unit)
                        controller.state.first { it.result != null }
                        assertEquals(1, calls)
                        assertEquals(1, container.database.transactionDao().listAll().size)
                        val account = requireNotNull(container.database.accountDao().getById(CidoInitialSeeder.DEFAULT_ACCOUNT_ID))
                        container.database.accountDao().upsert(account.copy(isArchived = true))
                        val next = withContext(Dispatchers.Main) {
                            PaymentReviewController(container, scope).also { review -> review.prepare {
                                PaymentReviewRequest("Nova compra", 1234, TransactionDirection.EXPENSE, now) { _, _ -> "Unused" }
                            } }
                        }
                        next.state.first { !it.loading }
                        assertNull(next.state.value.accountId)
                    }
                } finally { scope.coroutineContext[Job]!!.cancelAndJoin() }
            }
        }
    }

    private fun request(account: String, amount: Long, id: String, source: SourceType = SourceType.RECEIPT_OCR) =
        IngestTransactionRequest(account, amount, TransactionDirection.EXPENSE, now, counterpartyRaw = "Synthetic $id",
            sourceType = source, payloadHash = CidoRepository.sha256Hex(id), manualCategoryId = category)

    private suspend fun withFixture(block: suspend (AppContainer) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val real = (context.applicationContext as CidoApplication).container
        val name = "payment-${UUID.randomUUID()}"
        val wrapped = object : ContextWrapper(context) {
            override fun getSharedPreferences(key: String, mode: Int) = context.getSharedPreferences("$name-$key", mode)
        }
        val key = UUID.randomUUID().toString().toByteArray()
        val db = CidoDatabaseFactory.open(context, key.copyOf(), "$name.db")
        val container = object : AppContainer by real {
            override val applicationContext = wrapped
            override val database = db
            override val repository = CidoRepository(db)
            override val maintenanceLock = DatabaseMaintenanceLock()
            override val databaseGeneration = MutableStateFlow(0)
        }
        try { CidoInitialSeeder.seedIfNeeded(db); block(container) }
        finally { db.close(); context.deleteDatabase("$name.db"); key.fill(0); context.deleteSharedPreferences("$name-cido-payment-choice") }
    }
}
