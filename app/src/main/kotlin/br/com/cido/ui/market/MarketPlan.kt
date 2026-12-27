package br.com.cido.ui.market

import br.com.cido.core.domain.price.MarketSpeech
import org.json.JSONArray
import org.json.JSONObject

internal data class Planned(val name: String, val checked: Boolean? = null)

internal fun parsePlan(json: String): List<Planned> {
    val entries = runCatching { JSONArray(json) }.getOrDefault(JSONArray())
    return (0 until entries.length()).mapNotNull { index ->
        val row = entries.optJSONObject(index) ?: return@mapNotNull null
        Planned(row.optString("name"), if (row.has("checked")) row.optBoolean("checked") else null)
    }
}

internal fun List<Planned>.encode(): String = JSONArray().apply {
    for (row in this@encode) put(JSONObject().put("name", row.name).apply {
        row.checked?.let { value -> put("checked", value) }
    })
}.toString()

internal fun JSONObject.resolveName(title: String): String =
    optJSONObject("aliases")?.optString(MarketSpeech.key(title))?.takeIf { it.isNotBlank() } ?: title

internal fun JSONObject.withNickname(name: String, title: String): JSONObject {
    val aliases = optJSONObject("aliases") ?: JSONObject()
    val key = MarketSpeech.key(name)
    if (title.isBlank()) aliases.remove(key) else aliases.put(key, title)
    return put("aliases", aliases)
}
