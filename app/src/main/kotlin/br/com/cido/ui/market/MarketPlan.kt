package br.com.cido.ui.market

import br.com.cido.core.domain.json.CidoJson
import br.com.cido.core.domain.price.MarketSpeech
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
internal data class Planned(val name: String, val checked: Boolean? = null)

@Serializable
internal data class MarketPreferences(
    val vibrate: Boolean = false,
    val sound: Boolean = false,
    val aliases: Map<String, String> = emptyMap(),
) {
    fun encode(): String = CidoJson.encodeToString(this)

    fun resolveName(title: String): String =
        aliases[MarketSpeech.key(title)]?.takeIf { it.isNotBlank() } ?: title

    fun withNickname(name: String, title: String): MarketPreferences {
        val key = MarketSpeech.key(name)
        val next = aliases.toMutableMap()
        if (title.isBlank()) next.remove(key) else next[key] = title
        return copy(aliases = next)
    }
}

internal fun parsePlan(json: String): List<Planned> {
    if (json.isBlank()) return emptyList()
    return runCatching { CidoJson.decodeFromString<List<Planned>>(json) }.getOrDefault(emptyList())
}

internal fun List<Planned>.encode(): String = CidoJson.encodeToString(this)

internal fun parseMarketPreferences(json: String?): MarketPreferences {
    if (json.isNullOrBlank()) return MarketPreferences()
    return runCatching { CidoJson.decodeFromString<MarketPreferences>(json) }.getOrDefault(MarketPreferences())
}
