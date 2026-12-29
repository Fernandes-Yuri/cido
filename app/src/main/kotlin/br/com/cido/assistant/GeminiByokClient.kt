package br.com.cido.assistant

import br.com.cido.core.domain.assistant.AssistantConversationContext
import br.com.cido.core.domain.assistant.AssistantDataUniverse
import br.com.cido.core.domain.assistant.AssistantReply
import br.com.cido.core.domain.assistant.AssistantToolGateway
import br.com.cido.core.domain.assistant.LocalFinancialAssistant
import br.com.cido.core.domain.assistant.OutboundConsentState
import br.com.cido.core.domain.json.CidoJson
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
private data class GeminiPartDto(val text: String? = null)

@Serializable
private data class GeminiContentDto(val parts: List<GeminiPartDto> = emptyList())

@Serializable
private data class GeminiGenerateRequestDto(val contents: List<GeminiContentDto>)

@Serializable
private data class GeminiCandidateDto(val content: GeminiContentDto? = null)

@Serializable
private data class GeminiGenerateResponseDto(val candidates: List<GeminiCandidateDto> = emptyList())

data class ByokHttpRequest(
    val url: String,
    val headers: Map<String, String>,
    val jsonBody: String,
)

data class ByokHttpResponse(
    val statusCode: Int,
    val body: String,
)

interface ByokHttpTransport {
    suspend fun postJson(request: ByokHttpRequest): ByokHttpResponse
}

class UrlConnectionByokTransport : ByokHttpTransport {
    override suspend fun postJson(request: ByokHttpRequest): ByokHttpResponse = withContext(Dispatchers.IO) {
        val conn = (URL(request.url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            request.headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            conn.outputStream.use { out ->
                out.write(request.jsonBody.toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            ByokHttpResponse(code, body)
        } finally {
            conn.disconnect()
        }
    }
}

sealed interface ByokOutcome {
    data class RemoteAnswer(val text: String) : ByokOutcome
    data class FallbackToLocal(val reply: AssistantReply, val noticePtBr: String) : ByokOutcome
}

/**
 * Optional BYOK Gemini client sending EXCLUSIVELY structured, allowlisted numeric/code summaries
 * built by [AssistantToolGateway.buildStructuredOutboundPayload].
 *
 * Raw user questions, personal names, CPF/CNPJ, Pix keys, medical details, bank account labels,
 * and free-text notes are NEVER included in outbound payloads or error messages.
 *
 * The API key is sent strictly via the `x-goog-api-key` header (never in the URL).
 */
class GeminiByokClient(
    private val transport: ByokHttpTransport = UrlConnectionByokTransport(),
) {
    suspend fun askOrFallback(
        userQuery: String,
        universe: AssistantDataUniverse,
        context: AssistantConversationContext,
        consent: OutboundConsentState,
        apiKey: String?,
    ): ByokOutcome {
        if (!consent.integrationEnabled || !consent.userConsentedToSendSummaries) {
            val local = LocalFinancialAssistant.respond(userQuery, universe, context)
            return ByokOutcome.FallbackToLocal(local, "Modo local ativo (sem envio externo).")
        }
        val cleanKey = apiKey?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanKey == null) {
            val local = LocalFinancialAssistant.respond(userQuery, universe, context)
            return ByokOutcome.FallbackToLocal(local, "Nenhuma chave configurada. Respondido localmente.")
        }
        val structuredPayload = AssistantToolGateway.buildStructuredOutboundPayload(
            userQuery = userQuery,
            universe = universe,
            context = context,
            consent = consent,
        )
        if (structuredPayload == null) {
            val local = LocalFinancialAssistant.respond(userQuery, universe, context)
            return ByokOutcome.FallbackToLocal(
                local,
                "Consulta respondida localmente (sem envio de texto livre ou intenção não autorizada).",
            )
        }

        val prompt = buildString {
            appendLine("Você é o assistente financeiro opcional do app Cido. Responda em português do Brasil, de forma curta e objetiva.")
            appendLine("Com base EXCLUSIVAMENTE nos códigos de consulta e resumos numéricos agregados em centavos abaixo, explique o resultado sem inventar valores ou nomes.")
            appendLine("RESUMO_ESTRUTURADO_AUTORIZADO:")
            appendLine(structuredPayload.toWireSummary())
        }
        val jsonBody = CidoJson.encodeToString(
            GeminiGenerateRequestDto(
                contents = listOf(GeminiContentDto(parts = listOf(GeminiPartDto(text = prompt)))),
            ),
        )
        val request = ByokHttpRequest(
            url = GEMINI_ENDPOINT_URL,
            headers = mapOf("x-goog-api-key" to cleanKey),
            jsonBody = jsonBody,
        )

        val response = try {
            transport.postJson(request)
        } catch (_: SocketTimeoutException) {
            val local = LocalFinancialAssistant.respond(userQuery, universe, context)
            return ByokOutcome.FallbackToLocal(local, "Tempo esgotado no provedor. Respondido localmente.")
        } catch (_: IOException) {
            val local = LocalFinancialAssistant.respond(userQuery, universe, context)
            return ByokOutcome.FallbackToLocal(local, "Sem conexão com o provedor. Respondido localmente.")
        } catch (_: Exception) {
            val local = LocalFinancialAssistant.respond(userQuery, universe, context)
            return ByokOutcome.FallbackToLocal(local, "Falha ao consultar provedor externo. Respondido localmente.")
        }

        return when (response.statusCode) {
            in 200..299 -> {
                val extracted = extractGeminiText(response.body)
                if (!extracted.isNullOrBlank()) {
                    ByokOutcome.RemoteAnswer(extracted)
                } else {
                    val local = LocalFinancialAssistant.respond(userQuery, universe, context)
                    ByokOutcome.FallbackToLocal(local, "Resposta externa vazia ou inválida. Respondido localmente.")
                }
            }
            401, 403 -> {
                val local = LocalFinancialAssistant.respond(userQuery, universe, context)
                ByokOutcome.FallbackToLocal(local, "Chave de API inválida ou sem permissão. Respondido localmente.")
            }
            429 -> {
                val local = LocalFinancialAssistant.respond(userQuery, universe, context)
                ByokOutcome.FallbackToLocal(local, "Cota da sua chave esgotada (429). Respondido localmente.")
            }
            404, 410 -> {
                val local = LocalFinancialAssistant.respond(userQuery, universe, context)
                ByokOutcome.FallbackToLocal(
                    local,
                    "Modelo Gemini indisponível para esta chave. Confira a disponibilidade no provedor ou atualize o app. Respondido localmente.",
                )
            }
            else -> {
                val local = LocalFinancialAssistant.respond(userQuery, universe, context)
                ByokOutcome.FallbackToLocal(local, "Provedor indisponível (HTTP ${response.statusCode}). Respondido localmente.")
            }
        }
    }

    companion object {
        // Key is sent strictly via header x-goog-api-key, never appended as query string.
        const val GEMINI_ENDPOINT_URL =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.6-flash:generateContent"

        internal fun extractGeminiText(body: String): String? {
            if (body.isBlank()) return null
            val response = runCatching {
                CidoJson.decodeFromString<GeminiGenerateResponseDto>(body)
            }.getOrNull() ?: return null
            val parts = response.candidates.firstOrNull()?.content?.parts.orEmpty()
            return parts.mapNotNull { it.text?.trim()?.takeIf(String::isNotEmpty) }
                .joinToString("\n")
                .trim()
                .takeIf { it.isNotEmpty() }
        }
    }
}
