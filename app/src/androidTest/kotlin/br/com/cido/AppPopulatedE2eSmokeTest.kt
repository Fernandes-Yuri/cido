package br.com.cido

import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.di.AppContainer
import br.com.cido.ui.navigation.CidoAppRoot
import br.com.cido.ui.state.CidoAppState
import java.io.File
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AppPopulatedE2eSmokeTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val capture = InstrumentationRegistry.getArguments().getString("cidoAudit") == "true"

    private fun await(label: String) {
        compose.waitUntil(timeoutMillis = 20_000) {
            compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    private fun tap(label: String) {
        await(label)
        compose.onAllNodesWithText(label).onFirst().performClick()
        compose.waitForIdle()
    }

    private fun tab(label: String) {
        println("UI · $label")
        compose.onNodeWithTag("tab-$label").performClick()
        compose.waitForIdle()
    }

    private fun record(name: String) {
        if (!capture) return
        compose.waitForIdle()
        val directory = requireNotNull(context.getExternalFilesDir("audit"))
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun populatedScreensInLightAndDark() {
        val name = "cido-visual-test.db"
        context.deleteDatabase(name)
        val isolated = CidoDatabaseFactory.open(context, java.util.UUID.randomUUID().toString().toByteArray(), name)
        val real = (context.applicationContext as CidoApplication).container
        val testContainer = object : AppContainer by real {
            override val database = isolated
            override val repository = CidoRepository(isolated)
        }
        try {
            runBlocking {
                CidoInitialSeeder.seedIfNeeded(isolated)
                val end = YearMonth.parse(CidoAppState.currentYearMonthIso())
                for (offset in 0L..5L) {
                    val month = end.minusMonths(offset)
                    listOf(
                        Triple("Renda mensal", "cat_renda_principal", 490_000L - offset * 12000),
                        Triple("Feira do bairro", "cat_alimentacao", 64_800L + offset * 3400),
                        Triple("Bilhete mensal", "cat_transporte", 22_700L),
                        Triple("Aluguel", "cat_moradia", 132_000L),
                    ).forEachIndexed { index, (merchant, category, amount) ->
                        val date = month.atDay(5 - index / 2).atTime(12 - index, 0).toInstant(ZoneOffset.ofHours(-3)).toEpochMilli()
                        testContainer.repository.ingestTransaction(
                            IngestTransactionRequest(
                                accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID, amountCents = amount,
                                direction = if (index == 0) TransactionDirection.INCOME else TransactionDirection.EXPENSE,
                                occurredAtEpochMs = date, counterpartyRaw = merchant, sourceType = SourceType.MANUAL,
                                manualCategoryId = category, payloadHash = CidoRepository.sha256Hex("audit-$month-$index"),
                            ),
                        )
                    }
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val secure = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
                    assertEquals(!capture, secure)
                    activity.setContent { CidoAppRoot(testContainer, activity) {} }
                }
                await("Entrar no Cido")
                record("01-onboarding")
                tap("Entrar no Cido")
                await("Saldo do mês")
                for (dark in listOf(false, true)) {
                    val mode = if (dark) "dark" else "light"
                    runBlocking {
                        val dao = isolated.localProfileDao()
                        dao.upsert(requireNotNull(dao.get()).copy(
                            themeMode = if (dark) "DARK" else "LIGHT",
                            surfaceAtmosphere = if (dark) "PURE_AMOLED" else "WARM_PAPER",
                            displayName = if (dark) "Noite" else "Casa",
                            themePreset = if (dark) "DEEP_EMERALD" else "SOBER_PLUM",
                        ))
                    }
                    val expectedSuffix = if (dark) ", Noite" else ", Casa"
                    compose.waitUntil(timeoutMillis = 20_000) {
                        compose.onAllNodesWithText(expectedSuffix, substring = true).fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.waitForIdle()
                    record("$mode-02-resumo")
                    compose.onNodeWithTag("resumo-list").performScrollToNode(hasText("Taxa de poupança"))
                    compose.onNodeWithText("Taxa de poupança").assertIsDisplayed()
                    record("$mode-03-kpis")
                    tab("Extrato")
                    compose.onNodeWithTag("extrato-list").performScrollToNode(hasText("Renda mensal"))
                    record("$mode-04-extrato")
                    tab("Consultor")
                    await("Consultor Local")
                    val list = compose.onNodeWithTag("consultor-list")
                    list.performScrollToIndex(2)
                    compose.onNodeWithText("Despesas por categoria").assertIsDisplayed()
                    await("Total")
                    record("$mode-05-categorias")
                    list.performScrollToIndex(3)
                    compose.onNodeWithText("Evolução mensal").assertIsDisplayed()
                    compose.waitForIdle()
                    record("$mode-06-evolucao")
                    list.performScrollToIndex(1)
                    tap("Conversar")
                    await("Conversa local")
                    record("$mode-07-assistente")
                    tap("IRPF & Deduções")
                    list.performScrollToNode(hasText("Dossiê PDF"))
                    compose.onNodeWithText("Dossiê PDF").assertIsDisplayed()
                    record("$mode-08-irpf")
                    list.performScrollToIndex(1)
                    tap("Saldo do mês")
                    compose.waitForIdle()
                    tab("Cofre")
                    await("Saúde do cofre")
                    record("$mode-09-cofre")
                    tap("Estúdio de Aparência")
                    await("Salvar aparência")
                    record("$mode-10-estudio")
                    tap("Voltar")
                    await("Saúde do cofre")
                    tap("Categorias e regras")
                    await("Nova categoria")
                    record("$mode-11-categorias-regras")
                    tap("‹ Cofre")
                    await("Saúde do cofre")
                    tab("Resumo")
                    await("Saldo do mês")
                }
            }
        } finally {
            isolated.close()
            context.deleteDatabase(name)
        }
    }
}
