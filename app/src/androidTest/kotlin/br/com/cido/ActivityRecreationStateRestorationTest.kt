package br.com.cido

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.repository.IngestResult
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.ui.state.ExtratoViewModel
import br.com.cido.ui.state.SessionCoordinator
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ActivityRecreationStateRestorationTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun awaitText(text: String, substring: Boolean = false) {
        compose.waitUntil(timeoutMillis = 20_000) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    @Test
    fun tabMonthFilterAndPurchaseReviewSurviveActivityRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runCatching {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        }
        val container = (context.applicationContext as CidoApplication).container
        val db = container.database
        val sessionId = "recreate-session-1"
        val itemId = "recreate-item-1"
        var createdTxId: String? = null
        var originalOnboardingAt: Long? = null
        var originalSeenTutorials: String = "[]"
        var originalBiometricEnabled = false

        try {
            runBlocking {
                CidoInitialSeeder.seedIfNeeded(db)
                val profile = requireNotNull(db.localProfileDao().get())
                originalOnboardingAt = profile.onboardingCompletedAt
                originalSeenTutorials = profile.seenTutorialsJson
                originalBiometricEnabled = profile.biometricLockEnabled
                db.localProfileDao().upsert(
                    profile.copy(
                        onboardingCompletedAt = profile.onboardingCompletedAt ?: System.currentTimeMillis(),
                        seenTutorialsJson = """["choice_v1"]""",
                        biometricLockEnabled = false,
                    ),
                )
                val nowYm = YearMonth.now()
                val txTime = nowYm.atDay(3).atTime(12, 0).toInstant(ZoneOffset.ofHours(-3)).toEpochMilli()
                val result = container.repository.ingestTransaction(
                    IngestTransactionRequest(
                        accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                        amountCents = 4_590L,
                        direction = TransactionDirection.EXPENSE,
                        occurredAtEpochMs = txTime,
                        counterpartyRaw = "Mercado Recreate Teste",
                        sourceType = SourceType.MANUAL,
                        manualCategoryId = "cat_alimentacao",
                        payloadHash = "recreate-test-hash-${System.nanoTime()}",
                    ),
                )
                val txId = (result as IngestResult.Inserted).transactionId
                createdTxId = txId
                db.shoppingSessionDao().upsertSession(
                    ShoppingSessionEntity(
                        id = sessionId,
                        transactionId = txId,
                        storeName = "Mercado Recreate Teste",
                        status = "COMPLETED",
                        totalCents = 4_590L,
                        startedAt = txTime,
                        finishedAt = txTime,
                    ),
                )
                db.shoppingSessionDao().upsertItem(
                    ShoppingSessionItemEntity(
                        id = itemId,
                        sessionId = sessionId,
                        label = "Café Recreate 500g",
                        unitPriceCents = 4_590L,
                        quantityMilli = 1_000L,
                        lineTotalCents = 4_590L,
                        priceKind = "REGULAR",
                        createdAt = txTime,
                    ),
                )
            }

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                awaitText("Saldo do mês")

                // Change selected month in Resumo.
                compose.onNodeWithContentDescription("Mês anterior").performClick()
                compose.waitForIdle()
                var expectedMonth = ""
                scenario.onActivity { activity ->
                    val vm = ViewModelProvider(activity)["prod-session", SessionCoordinator::class.java]
                    expectedMonth = vm.selectedYearMonth.value
                }

                // Switch to Extrato, choose Despesas filter, and open purchase detail dialog.
                compose.onNodeWithTag("tab-Extrato").performClick()
                awaitText("Despesas", substring = true)
                compose.onAllNodesWithText("Despesas · ", substring = true).onFirst().performScrollTo().performClick()
                compose.waitForIdle()

                awaitText("Mercado Recreate Teste")
                compose.onAllNodesWithText("Mercado Recreate Teste").onFirst().performClick()
                awaitText("Sincronizar com nota fiscal")
                compose.onNodeWithText("Café Recreate 500g").assertIsDisplayed()

                // Recreate Activity and confirm tab, month, filter and PurchaseDialog persist.
                scenario.recreate()
                awaitText("Sincronizar com nota fiscal")
                compose.onNodeWithText("Café Recreate 500g").assertIsDisplayed()

                scenario.onActivity { activity ->
                    val sessionVm = ViewModelProvider(activity)["prod-session", SessionCoordinator::class.java]
                    val extratoVm = ViewModelProvider(activity)["prod-extrato", ExtratoViewModel::class.java]
                    assertEquals("EXTRATO", sessionVm.currentTabName.value)
                    assertEquals(expectedMonth, sessionVm.selectedYearMonth.value)
                    assertEquals("EXPENSE", extratoVm.selectedFilterName.value)
                    assertEquals(createdTxId, extratoVm.detailTargetTxId.value)
                }

                // Trigger receipt reconciliation flow and verify receiptTargetTxId survives recreate().
                compose.onNodeWithText("Sincronizar com nota fiscal").performClick()
                compose.waitForIdle()
                scenario.recreate()
                compose.waitForIdle()

                scenario.onActivity { activity ->
                    val sessionVm = ViewModelProvider(activity)["prod-session", SessionCoordinator::class.java]
                    assertTrue(sessionVm.showOcrScanner.value)
                    assertTrue(sessionVm.scannerInitialReceipt.value)
                    assertEquals(createdTxId, sessionVm.receiptTargetTxId.value)
                }
            }
        } finally {
            runBlocking {
                db.shoppingSessionDao().deleteItem(itemId)
                db.openHelper.writableDatabase.execSQL(
                    "DELETE FROM shopping_sessions WHERE id = ?",
                    arrayOf<Any>(sessionId),
                )
                createdTxId?.let { txId ->
                    db.transactionDao().deleteById(txId)
                }
                db.localProfileDao().get()?.let { profile ->
                    db.localProfileDao().upsert(
                        profile.copy(
                            onboardingCompletedAt = originalOnboardingAt,
                            seenTutorialsJson = originalSeenTutorials,
                            biometricLockEnabled = originalBiometricEnabled,
                        ),
                    )
                }
            }
        }
    }
}
