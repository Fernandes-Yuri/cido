package br.com.cido.assistant

import br.com.cido.core.domain.assistant.AssistantCategoryRef
import br.com.cido.core.domain.assistant.AssistantConversationContext
import br.com.cido.core.domain.assistant.AssistantDataUniverse
import br.com.cido.core.domain.assistant.AssistantGoalRef
import br.com.cido.core.domain.assistant.AssistantTxRef
import br.com.cido.core.domain.assistant.OutboundConsentState
import br.com.cido.core.domain.model.CategoryBudgetSnapshot
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiByokClientTest {
    private val dec10 = LocalDate.of(2026, 12, 10).atTime(12, 0).toInstant(ZoneOffset.ofHours(-3)).toEpochMilli()

    private val universe = AssistantDataUniverse(
        referenceMonth = YearMonth.of(2026, 12),
        transactions = listOf(
            AssistantTxRef(
                id = "tx-1",
                amountCents = 45_000L,
                direction = TransactionDirection.EXPENSE,
                status = TransactionStatus.CONFIRMED,
                occurredAtEpochMs = dec10,
                categoryId = "custom_cat_secret",
                counterpartyRaw = "Dr. Joao Silva Oncologia CPF 12345678909",
                counterpartyNorm = "dr joao silva oncologia cpf 12345678909",
                taxDeductibleKind = "HEALTH",
            ),
        ),
        categories = listOf(
            AssistantCategoryRef("cat_alimentacao", "Alimentação"),
            AssistantCategoryRef("custom_cat_secret", "Tratamento Particular Joao"),
        ),
        budgets = listOf(
            CategoryBudgetSnapshot("custom_cat_secret", "Tratamento Particular Joao", "2026-12", 100_000L, 45_000L),
        ),
        goals = listOf(
            AssistantGoalRef("g1", "Cirurgia Maria", 10_000L, 50_000L),
        ),
    )

    private class RecordingTransport(
        var responseProvider: () -> ByokHttpResponse = {
            ByokHttpResponse(200, """{"candidates":[{"content":{"parts":[{"text":"Resumo pronto."}]}}]}""")
        },
    ) : ByokHttpTransport {
        val requests = mutableListOf<ByokHttpRequest>()
        override suspend fun postJson(request: ByokHttpRequest): ByokHttpResponse {
            requests.add(request)
            return responseProvider()
        }
    }

    @Test
    fun `disabled integration refused consent revoked consent and missing key never call transport`() = runBlocking {
        val transport = RecordingTransport()
        val client = GeminiByokClient(transport)

        val cases = listOf(
            OutboundConsentState(integrationEnabled = false, userConsentedToSendSummaries = true) to "key-123",
            OutboundConsentState(integrationEnabled = true, userConsentedToSendSummaries = false) to "key-123",
            OutboundConsentState(integrationEnabled = false, userConsentedToSendSummaries = false) to "key-123",
            OutboundConsentState(integrationEnabled = true, userConsentedToSendSummaries = true) to null,
            OutboundConsentState(integrationEnabled = true, userConsentedToSendSummaries = true) to "   ",
        )
        for ((consent, key) in cases) {
            val outcome = client.askOrFallback("Qual meu saldo?", universe, AssistantConversationContext(), consent, key)
            assertTrue(outcome is ByokOutcome.FallbackToLocal)
        }
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun `never sends raw user query PII medical bank Pix or custom category names outbound`() = runBlocking {
        val transport = RecordingTransport()
        val client = GeminiByokClient(transport)
        val consent = OutboundConsentState(integrationEnabled = true, userConsentedToSendSummaries = true)

        val sensitiveQueries = listOf(
            "Quanto gastei com CLINICA_FICTICIA_473?",
            "Quanto gastei com Dr. Joao Silva oncologia?",
            "Quanto paguei no CPF 52998224725?",
            "Quanto gastei com Pix chave123@banco.com.br ag 0001 cc 12345-6?",
            "Quanto gastei com observacao livre secretaXYZ?",
        )

        val forbiddenFragments = listOf(
            "CLINICA_FICTICIA_473",
            "clinica",
            "Joao Silva",
            "oncologia",
            "52998224725",
            "12345678909",
            "chave123@banco.com.br",
            "12345-6",
            "secretaXYZ",
            "Tratamento Particular Joao",
            "Cirurgia Maria",
        )

        for (query in sensitiveQueries) {
            transport.requests.clear()
            val outcome = client.askOrFallback(query, universe, AssistantConversationContext(), consent, "TEST_KEY_ABC")
            assertTrue(outcome is ByokOutcome.RemoteAnswer)
            val body = transport.requests.single().jsonBody
            for (forbidden in forbiddenFragments) {
                assertFalse("Forbidden fragment '$forbidden' leaked for query='$query': $body", body.contains(forbidden, ignoreCase = true))
            }
            assertTrue(body.contains("COUNTERPARTY_FILTERED_SPEND"))
            assertTrue(body.contains("categoria_personalizada_1"))
        }
    }

    @Test
    fun `unknown out-of-scope query falls back locally without invoking transport`() = runBlocking {
        val transport = RecordingTransport()
        val client = GeminiByokClient(transport)
        val consent = OutboundConsentState(integrationEnabled = true, userConsentedToSendSummaries = true)

        val outcome = client.askOrFallback(
            userQuery = "Meu CPF 52998224725 tem pendencia com Dr. Fulano?",
            universe = universe,
            context = AssistantConversationContext(),
            consent = consent,
            apiKey = "TEST_KEY_ABC",
        )
        assertTrue(outcome is ByokOutcome.FallbackToLocal)
        assertTrue(transport.requests.isEmpty())
        val fallback = outcome as ByokOutcome.FallbackToLocal
        assertFalse(fallback.noticePtBr.contains("52998224725"))
        assertFalse(fallback.noticePtBr.contains("TEST_KEY_ABC"))
    }

    @Test
    fun `sends key strictly in header and handles 200 invalid 401 429 500 timeout and offline`() = runBlocking {
        val secretKey = "FAKE_BYOK_TEST_KEY_987654"
        val transport = RecordingTransport()
        val client = GeminiByokClient(transport)
        val consent = OutboundConsentState(integrationEnabled = true, userConsentedToSendSummaries = true)

        val ok = client.askOrFallback("Resumo?", universe, AssistantConversationContext(), consent, secretKey)
        assertTrue(ok is ByokOutcome.RemoteAnswer)
        assertEquals("Resumo pronto.", (ok as ByokOutcome.RemoteAnswer).text)
        assertEquals(secretKey, transport.requests.last().headers["x-goog-api-key"])
        assertFalse(transport.requests.last().url.contains(secretKey))

        // 401
        transport.responseProvider = { ByokHttpResponse(401, """{"error":"$secretKey"}""") }
        val auth = client.askOrFallback("Resumo?", universe, AssistantConversationContext(), consent, secretKey) as ByokOutcome.FallbackToLocal
        assertFalse(auth.noticePtBr.contains(secretKey))

        // 429
        transport.responseProvider = { ByokHttpResponse(429, "{}") }
        val quota = client.askOrFallback("Resumo?", universe, AssistantConversationContext(), consent, secretKey) as ByokOutcome.FallbackToLocal
        assertTrue(quota.noticePtBr.contains("429"))

        // 500
        transport.responseProvider = { ByokHttpResponse(500, "Internal error") }
        val serverErr = client.askOrFallback("Resumo?", universe, AssistantConversationContext(), consent, secretKey) as ByokOutcome.FallbackToLocal
        assertTrue(serverErr.noticePtBr.contains("500"))

        // 200 malformed/empty body
        transport.responseProvider = { ByokHttpResponse(200, "not-json") }
        assertTrue(client.askOrFallback("Resumo?", universe, AssistantConversationContext(), consent, secretKey) is ByokOutcome.FallbackToLocal)

        // Timeout
        transport.responseProvider = { throw SocketTimeoutException("timeout") }
        val timeout = client.askOrFallback("Resumo?", universe, AssistantConversationContext(), consent, secretKey) as ByokOutcome.FallbackToLocal
        assertTrue(timeout.noticePtBr.contains("Tempo esgotado"))

        // Offline / IOException
        transport.responseProvider = { throw IOException("offline") }
        assertTrue(client.askOrFallback("Resumo?", universe, AssistantConversationContext(), consent, secretKey) is ByokOutcome.FallbackToLocal)
    }

    @Test
    fun `unavailable or retired model explains local fallback without retrying or exposing provider errors`() = runBlocking {
        val secretKey = "FAKE_BYOK_MODEL_KEY"
        val consent = OutboundConsentState(integrationEnabled = true, userConsentedToSendSummaries = true)
        val localOnlyClient = GeminiByokClient(RecordingTransport())
        val local = localOnlyClient.askOrFallback(
            "Resumo?", universe, AssistantConversationContext(), OutboundConsentState(), null,
        ) as ByokOutcome.FallbackToLocal
        for (status in listOf(404, 410)) {
            val transport = RecordingTransport { ByokHttpResponse(status, "provider-detail-$secretKey") }
            val outcome = GeminiByokClient(transport).askOrFallback(
                "Resumo?", universe, AssistantConversationContext(), consent, secretKey,
            ) as ByokOutcome.FallbackToLocal
            assertEquals(local.reply, outcome.reply)
            assertEquals(1, transport.requests.size)
            assertTrue(outcome.noticePtBr.contains("Modelo Gemini indisponível"))
            assertTrue(outcome.noticePtBr.contains("Respondido localmente"))
            assertFalse(outcome.noticePtBr.contains("Chave de API inválida"))
            assertFalse(outcome.noticePtBr.contains(secretKey))
            assertFalse(outcome.noticePtBr.contains("provider-detail"))
        }
    }

    @Test
    fun `decodes unicode escapes quotes and multipart candidate text accurately`() {
        val raw = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      {"text": "Aten\u00e7\u00e3o aos gastos em alimenta\u00e7\u00e3o."},
                      {"text": "Resumo com \"aspas\" e a\u00e7\u00e3o sugerida."}
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        val extracted = GeminiByokClient.extractGeminiText(raw)
        assertEquals(
            "Atenção aos gastos em alimentação.\nResumo com \"aspas\" e ação sugerida.",
            extracted,
        )
    }
}
