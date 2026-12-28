package br.com.cido.core.domain.json

import br.com.cido.core.domain.model.ExactMoneyMath
import br.com.cido.core.domain.model.RuleExplanation
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Shared compile-time JSON configuration (zero reflection, R8-safe, pure JVM).
 */
val CidoJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    isLenient = false
}

@Serializable
data class StoredOcrCandidateJson(
    val priceCents: Long,
    val priceKind: String,
    val minQtyMilli: Long = ExactMoneyMath.MILLI_SCALE,
    val rawText: String = "",
    val programName: String? = null,
)

object RuleExplanationJson {
    fun encode(explanation: RuleExplanation): String =
        CidoJson.encodeToString(explanation)

    fun decode(json: String?): RuleExplanation? {
        if (json.isNullOrBlank()) return null
        return runCatching { CidoJson.decodeFromString<RuleExplanation>(json) }.getOrNull()
    }
}

object SeenTutorialsJson {
    fun decode(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching { CidoJson.decodeFromString<List<String>>(json) }.getOrDefault(emptyList())
    }

    fun encode(ids: List<String>): String = CidoJson.encodeToString(ids.distinct())

    fun add(json: String?, id: String): String {
        val current = decode(json)
        return if (id in current) encode(current) else encode(current + id)
    }
}
