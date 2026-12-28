package br.com.cido

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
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
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.report.ReportTransactionInput
import br.com.cido.core.domain.report.TaxDossierBuilder
import br.com.cido.di.AppContainer
import br.com.cido.reporting.OfflinePdfReportRenderer
import br.com.cido.ui.navigation.CidoAppRoot
import br.com.cido.ui.state.CidoUiFormatters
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
        val roots = compose.onAllNodes(isRoot())
        val rootCount = roots.fetchSemanticsNodes().size
        val overlays = compose.onAllNodes(isPopup() or isDialog(), useUnmergedTree = true)
        val count = overlays.fetchSemanticsNodes().size
        val target = if (count > 0) overlays[count - 1] else roots[rootCount - 1]
        val image = target.captureToImage().asAndroidBitmap()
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
                val end = YearMonth.parse(CidoUiFormatters.currentYearMonthIso())
                for (offset in 0L..5L) {
                    val month = end.minusMonths(offset)
                    listOf(
                        Triple("Renda mensal", "cat_renda_principal", 490_000L - offset * 12000),
                        Triple("Feira do bairro", "cat_alimentacao", 64_800L + offset * 3400),
                        Triple("Bilhete mensal", "cat_transporte", 22_700L),
                        Triple("Aluguel", "cat_moradia", 132_000L),
                    ).forEachIndexed { index, (merchant, category, amount) ->
                        val date = month.atDay(5 - index / 2).atTime(12 - index, 0).toInstant(ZoneOffset.ofHours(-3)).toEpochMilli()
                        val result = testContainer.repository.ingestTransaction(
                            IngestTransactionRequest(
                                accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID, amountCents = amount,
                                direction = if (index == 0) TransactionDirection.INCOME else TransactionDirection.EXPENSE,
                                occurredAtEpochMs = date, counterpartyRaw = merchant, sourceType = SourceType.MANUAL,
                                manualCategoryId = category, payloadHash = CidoRepository.sha256Hex("audit-$month-$index"),
                            ),
                        )
                        if (offset == 0L && index == 1) {
                            val tx = result as br.com.cido.core.data.repository.IngestResult.Inserted
                            val dao = isolated.shoppingSessionDao()
                            dao.upsertSession(br.com.cido.core.data.local.entity.ShoppingSessionEntity(
                                id = "audit-session", transactionId = tx.transactionId, storeName = merchant,
                                status = "COMPLETED", totalCents = amount, startedAt = date, finishedAt = date,
                            ))
                            dao.upsertItem(br.com.cido.core.data.local.entity.ShoppingSessionItemEntity(
                                id = "audit-item", sessionId = "audit-session", label = "LT UHT INT PIRAC",
                                unitPriceCents = amount, quantityMilli = 1000L, lineTotalCents = amount,
                                priceKind = "CLUB", nameConfidence = "LOW_CONFIDENCE", createdAt = date,
                            ))
                        }
                    }
                }
            }
            val fontScale = mutableFloatStateOf(1f)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val secure = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
                    assertEquals(!capture, secure)
                    activity.setContent {
                        val density = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale.floatValue)) {
                            CidoAppRoot(testContainer, activity) {}
                        }
                    }
                }
                await("Entrar no Cido")
                record("01-onboarding")
                tap("Entrar no Cido")
                await("Pular")
                compose.onNodeWithText("Pular").assertHasClickAction().assertIsDisplayed()
                record("01b-tour")
                compose.onNodeWithText("Fazer uma compra no mercado").performScrollTo()
                tap("Fazer uma compra no mercado")
                await("Encerrar guia")
                record("01c-passos")
                tap("Mercado")
                await("Ditar")
                record("01d-mercado")
                compose.onNodeWithTag("market-input").performTextInput("Cido, anota aí duas azeitonas de 300g, 8,99$ cada uma.")
                tap("Anotar")
                await("Desfazer")
                runBlocking {
                    val dao = isolated.shoppingSessionDao()
                    val open = requireNotNull(dao.current())
                    assertEquals(1798L, open.totalCents)
                    val row = dao.listItems(open.id).single()
                    assertEquals(null, row.brandRaw)
                    assertEquals(300000L, row.massMg)
                    assertEquals(2000L, row.quantityMilli)
                    assertEquals(899L, row.unitPriceCents)
                    assertEquals(false, dao.offersFor(row.id).single().wasPurchased)
                }
                record("01e-cupom")
                tap("Desfazer")
                await("Removido · Azeitonas de 300 g")
                tap("Desfazer")
                await("Item recuperado")
                tap("Conferir")
                await("Conferir compra")
                compose.onNodeWithText("Finalizar e lançar").performScrollTo().assertIsDisplayed()
                record("01f-conferir")
                tap("Voltar")
                tap("‹ Voltar")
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
                    compose.onNodeWithTag("extrato-list").performScrollToNode(hasText("Feira do bairro"))
                    tap("Feira do bairro")
                    await("Revisar nome")
                    compose.onNodeWithText("Sigla nova neste mercado — toque para nomear para próximas compras").assertIsDisplayed()
                    record("$mode-04b-compra")
                    tap("Fechar")
                    tab("Consultor")
                    await("Consultor Local")
                    val list = compose.onNodeWithTag("consultor-list")
                    list.performScrollToIndex(3)
                    compose.onNodeWithText("Despesas por categoria").assertIsDisplayed()
                    await("Total")
                    record("$mode-05-categorias")
                    list.performScrollToIndex(4)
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
                    tap("Relatórios PDF/CSV")
                    await("Relatórios offline")
                    record("$mode-08b-relatorios")
                    compose.onAllNodesWithText("Fechar").onFirst().performScrollTo()
                    tap("Fechar")
                    await("Consultor Local")
                    list.performScrollToIndex(1)
                    tap("Analisar o mês")
                    list.performScrollToNode(hasText("Saldo do mês"))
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
                    compose.onNodeWithTag("cofre-list").performScrollToNode(hasText("Categorias e regras"))
                    tap("Categorias e regras")
                    await("Nova categoria")
                    record("$mode-11-categorias-regras")
                    tap("‹ Cofre")
                    await("Saúde do cofre")
                    compose.onNodeWithTag("cofre-list").performScrollToNode(hasText("Segurança, OCR e privacidade"))
                    tap("Segurança, OCR e privacidade")
                    await("Proteção de tela")
                    val securityList = compose.onNodeWithTag("security-list")
                    securityList.performScrollToNode(hasText("Consentimento de envio"))
                    await("Assistente & IA opcional (BYOK)")
                    record("$mode-12-seguranca-byok")
                    securityList.performScrollToNode(hasText("Privacidade e permissões"))
                    compose.onNodeWithText("Base offline de EANs: Open Food/Beauty/Products Facts (ODbL 1.0)").assertIsDisplayed()
                    record("$mode-12b-sobre-odbl")
                    securityList.performScrollToIndex(0)
                    tap("‹ Cofre")
                    await("Saúde do cofre")
                    tab("Resumo")
                    await("Saldo do mês")
                }
                tab("Cofre")
                compose.onNodeWithTag("cofre-list").performScrollToNode(hasText("Tutoriais e primeiros passos"))
                tap("Tutoriais e primeiros passos")
                tap("Rever dicas de primeiro uso")
                await("Pular")
                compose.runOnIdle { fontScale.floatValue = 1.5f }
                compose.waitForIdle()
                compose.onNodeWithText("Pular").assertIsDisplayed()
                record("14-tour-ampliado")
                tap("Pular")
                val longTitle = "Arroz integral orgânico tipo 1 de grãos longos selecionados pacote econômico 5 kg"
                runBlocking {
                    val dao = isolated.shoppingSessionDao()
                    val item = dao.listItems("audit-session").single()
                    val session = requireNotNull(dao.getById("audit-session"))
                    val editor = br.com.cido.core.data.repository.PurchaseEditor(isolated)
                    val purchase = requireNotNull(editor.load(requireNotNull(session.transactionId)))
                    editor.change(purchase, item.id, br.com.cido.core.data.repository.PurchaseEdit(
                        longTitle, "Marca de demonstração", 1000L, 123456789L, "CLUB", "Cliente Mais", false,
                    ))
                }
                tab("Extrato")
                compose.onNodeWithTag("extrato-list").performScrollToNode(hasText("Feira do bairro"))
                tap("Feira do bairro")
                await(longTitle)
                compose.onNodeWithText(longTitle).performScrollTo().assertIsDisplayed()
                record("15-nome-ampliado")
                compose.onNodeWithText("Editar item").performScrollTo().assertHasClickAction().assertIsDisplayed()
                record("16-valor-ampliado")
                tap("Fechar")
                if (capture) {
                    val sampleInputs = listOf(
                        ReportTransactionInput(
                            id = "d1",
                            occurredAtEpochMs = 1_769_904_000_000L,
                            amountCents = 85_000L,
                            direction = TransactionDirection.EXPENSE,
                            status = TransactionStatus.CONFIRMED,
                            counterpartyRaw = "Clínica Saúde Total São Lucas Ltda",
                            categoryName = "Saúde",
                            accountName = "Conta Principal",
                            taxDeductibleKind = "HEALTH",
                            providerTaxId = "11222333000181",
                            taxBeneficiaryName = "Titular",
                        ),
                        ReportTransactionInput(
                            id = "d2",
                            occurredAtEpochMs = 1_772_323_200_000L,
                            amountCents = 420_000L,
                            direction = TransactionDirection.EXPENSE,
                            status = TransactionStatus.CONFIRMED,
                            counterpartyRaw = "Faculdade Exemplo de Engenharia Aplicada",
                            categoryName = "Educação",
                            accountName = "Conta Principal",
                            taxDeductibleKind = "EDUCATION",
                            providerTaxId = null,
                            taxBeneficiaryName = "Dependente Sintético",
                        ),
                    )
                    val dossier = TaxDossierBuilder.build(2026, sampleInputs, taxableIncomeReferenceCents = 12_000_000L)
                    val dir = requireNotNull(context.getExternalFilesDir("audit"))
                    val pdfFile = File(dir, "audit-dossier-preview.pdf")
                    pdfFile.outputStream().use { out -> OfflinePdfReportRenderer.renderTaxDossier(dossier, out) }
                    ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            renderer.openPage(0).use { page ->
                                val bmp = Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
                                try {
                                    Canvas(bmp).drawColor(Color.WHITE)
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    File(dir, "13-dossie-fiscal-pdf-page1.png").outputStream().use { out ->
                                        check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
                                    }
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                    }
                    pdfFile.delete()
                }
            }
        } finally {
            isolated.close()
            context.deleteDatabase(name)
        }
    }
}
