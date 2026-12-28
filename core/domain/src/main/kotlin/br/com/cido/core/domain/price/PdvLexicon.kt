package br.com.cido.core.domain.price

import br.com.cido.core.domain.json.CidoJson
import br.com.cido.core.domain.normalize.PtBrNormalizer
import java.util.Locale
import kotlinx.serialization.Serializable

@Serializable
data class PdvLexiconDocument(
    val version: Int = 1,
    val entries: List<PdvLexiconEntry> = emptyList(),
)

@Serializable
data class PdvLexiconEntry(
    val abbr: String,
    val canonical: String,
    val category: String,
    val aliases: List<String> = emptyList(),
)

/**
 * Structured, data-driven Brazilian PDV abbreviation dictionary (`pdv_lexicon_ptbr.json`).
 *
 * Kept strictly outside Kotlin source code so vocabulary growth never requires regex churn.
 */
class PdvLexicon(val entries: List<PdvLexiconEntry>) {
    private val lookupMap: Map<String, String>
    private val bigramLookup: Map<String, String>

    init {
        val singles = HashMap<String, String>(entries.size * 2)
        val bigrams = HashMap<String, String>()
        for (entry in entries) {
            val canonicalNorm = normalizeKey(entry.canonical)
            if (canonicalNorm.isEmpty()) continue
            val forms = sequenceOf(entry.abbr) + entry.aliases.asSequence()
            for (rawForm in forms) {
                val key = normalizeKey(rawForm)
                if (key.isEmpty()) continue
                if (' ' in key) {
                    bigrams.putIfAbsent(key, canonicalNorm)
                } else {
                    singles.putIfAbsent(key, canonicalNorm)
                }
            }
        }
        lookupMap = singles
        bigramLookup = bigrams
    }

    val size: Int
        get() = entries.size

    fun expandToken(rawToken: String): String? {
        val key = normalizeKey(rawToken)
        if (key.isEmpty()) return null
        return lookupMap[key] ?: bigramLookup[key]
    }

    /**
     * Expands known bigram and single-token PDV abbreviations in order.
     */
    fun expandPhraseTokens(rawTokens: List<String>): List<String> {
        if (rawTokens.isEmpty()) return emptyList()
        val normalized = rawTokens.map(::normalizeKey)
        val out = ArrayList<String>(rawTokens.size)
        var i = 0
        while (i < normalized.size) {
            val cur = normalized[i]
            if (cur.isEmpty()) {
                i++
                continue
            }
            if (i + 1 < normalized.size && normalized[i + 1].isNotEmpty()) {
                val bigramKey = "$cur ${normalized[i + 1]}"
                val expandedBigram = bigramLookup[bigramKey]
                if (expandedBigram != null) {
                    out.addAll(expandedBigram.split(' '))
                    i += 2
                    continue
                }
            }
            val expanded = lookupMap[cur]
            if (expanded != null) {
                out.addAll(expanded.split(' '))
            } else {
                out.add(cur)
            }
            i++
        }
        return out
    }

    companion object {
        val EMPTY: PdvLexicon = PdvLexicon(emptyList())

        fun fromJson(json: String): PdvLexicon {
            val doc = CidoJson.lenient.decodeFromString<PdvLexiconDocument>(json)
            return PdvLexicon(doc.entries)
        }

        internal fun normalizeKey(raw: String): String =
            PtBrNormalizer.stripAccents(raw)
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9\\s]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
    }
}
