package br.com.cido.assistant

import br.com.cido.core.domain.assistant.AssistantCategoryRef
import br.com.cido.core.domain.assistant.AssistantConversationContext
import br.com.cido.core.domain.assistant.AssistantDataUniverse
import br.com.cido.core.domain.assistant.OutboundConsentState
import java.io.IOException
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiByokClientTest {
    private val universe = AssistantDataUniverse(
        referenceMonth = YearMonth.of(2026, 12),
        transactions = emptyList(),
        categories = listOf(AssistantCategoryRef("cat_alimentacao", "Alimentação")),
    )

    @Test
    fun `refused consent never invokes HTTP transport`() = runBlocking {
        var calls = 0
        val client = GeminiByokClient(object : ByokHttpTransport {
            override suspend fun postJson(request: ByokHttpRequest): ByokHttpResponse {
                calls++
                return ByokHttpResponse(200, "{}")
            }
        })
        val outcome = client.askOrFallback(
            userQuery = "Qual meu saldo?",
            universe = universe,
            context = AssistantConversationContext(),
            consent = OutboundConsentState(integrationEnabled = true, userConsentedToSendSummaries = false),
            apiKey = "secret-test-key-12345",
        )
        assertEquals(0, calls)
        assertTrue(outcome is ByokOutcome.FallbackToLocal)
    }

    @Test
    fun `missing key falls back locally without calling transport`() = runBlocking {
        var calls = 0
        val client = GeminiByokClient(object : ByokHttpTransport {
            override suspend fun postJson(request: ByokHttpRequest): ByokHttpResponse {
                calls++
                return ByokHttpResponse(200, "{}")
            }
        })
        val outcome = client.askOrFallback(
            userQuery = "Qual meu saldo?",
            universe = universe,
            context = AssistantConversationContext(),
            consent = OutboundConsentState(integrationEnabled = true, userConsentedToSendSummaries = true),
            apiKey = null,
        )
        assertEquals(0, calls)
        assertTrue(outcome is ByokOutcome.FallbackToLocal)
    }

    @Test
    fun `sends key strictly in header and handles 200, 401, 429 and network failure`() = runBlocking {
        val secretKey = "FAKE_BYOK_TEST_KEY_987654"
        var capturedRequest: ByokHttpRequest? = null
        var nextResult: () -> ByokHttpResponse = {
            ByokHttpResponse(200, """{"candidates":[{"content":{"parts":[{"text":"Resumo pronto."}]}}]}""")
        }
        val client = GeminiByokClient(object : ByokHttpTransport {
            override suspend fun postJson(request: ByokHttpRequest): ByokHttpResponse {
                capturedRequest = request
                return nextResult()
            }
        })
        val consent = OutboundConsentState(integrationEnabled = true, userConsentedToSendSummaries = true)

        val ok = client.askOrFallback("Resumo?", universe, AssistantConversationContext(), consent, secretKey)
        assertTrue(ok is ByokOutcome.RemoteAnswer)
        assertEquals("Resumo pronto.", (ok as ByokOutcome.RemoteAnswer).text)
        assertEquals(secretKey, capturedRequest!!.headers["x-goog-api-key"])
        assertFalse(capturedRequest!!.url.contains(secretKey))

        nextResult = { ByokHttpResponse(401, "{}") }
        assertTrue(client.askOrFallback("Resumo?", universe, AssistantConversationContext(), consent, secretKey) is ByokOutcome.FallbackToLocal)

        nextResult = { ByokHttpResponse(429, "{}") }
        val quota = client.askOrFallback("Resumo?", universe, AssistantConversationContext(), consent, secretKey)
        assertTrue(quota is ByokOutcome.FallbackToLocal)
        assertTrue((quota as ByokOutcome.FallbackToLocal).noticePtBr.contains("429"))

        nextResult = { throw IOException("offline") }
        assertTrue(client.askOrFallback("Resumo?", universe, AssistantConversationContext(), consent, secretKey) is ByokOutcome.FallbackToLocal)
    }
}
