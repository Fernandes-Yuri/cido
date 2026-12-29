package br.com.cido.core.domain.price

import br.com.cido.core.domain.normalize.PtBrNormalizer
import java.util.Locale

/**
 * Local offline Brazilian supermarket, cleaning, hygiene and pharmacy brand lexicon.
 *
 * All entries are stored accent-free and lowercase, and can be extended at runtime with brands
 * learned from the user's own SQLCipher database.
 */
object BrazilianBrandLexicon {
    private val NON_ALPHANUMERIC_REGEX = Regex("[^a-z0-9\\s]")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val BUILT_IN_BRANDS: Set<String> = setOf(
        // Multi-word brands
        "tio joao", "tres coracoes", "neo quimica", "coca cola", "oral b", "sao braz",
        "dona benta", "pao de acucar", "dona maria", "bom bril", "casa km", "santa amalia",
        "bom jesus", "porto alegre", "pinho sol", "close up", "head shoulders", "del valle",
        "great value", "prato fino", "santa clara", "bom retiro", "coca-cola", "l'or",
        "cafe do ponto", "cafe pele", "leite ninho", "maria mole", "vale do rio",
        "sao geraldo", "guarana antarctica", "casa grande", "fazenda bela", "ponto frio",
        // Rice, beans, pasta, staples
        "camil", "kicaldo", "urbano", "broto legal", "solito", "blue ville", "namorado",
        "fantastico", "raro", "barilla", "renata", "adria", "gala", "isabela", "galo",
        "dona", "uniao", "caravelas", "da barra", "alto alegre", "cisne", "lebre", "liza",
        "soya", "salada", "concordia", "coamo", "gallo", "andorinha", "borges", "carbonell",
        "o-live", "faisao", "yoki", "kitano", "maggi", "knorr", "sazon", "arisco",
        // Dairy & breakfast
        "piracanjuba", "italac", "parmalat", "ninho", "nestle", "elege", "itambe", "molico",
        "tirol", "batavo", "shefa", "jussara", "lider", "quata", "danone", "vigor", "paulista",
        "catupiry", "polenghi", "president", "tirolez", "scala", "qualy", "doriana", "delicia",
        "becel", "pilao", "melitta", "caboclo", "pele", "lor", "nescafe", "uniao", "baggio",
        "orfeu", "nescau", "toddy", "toddynho", "ovomatine", "ovomaltine",
        // Meat, frozen, sauces, snacks
        "sadia", "perdigao", "seara", "aurora", "friboi", "swift", "maturatta", "copacol",
        "rezende", "bauducco", "piraque", "vitarella", "marilan", "mabel", "tostines",
        "passatempo", "oreo", "trakinas", "lacta", "garoto", "hersheys", "bis", "kinder",
        "heinz", "hellmanns", "fugini", "quero", "predilecta", "pomarola", "elefante",
        "cica", "hemmer", "cepera", "ajinomoto", "sakura",
        // Cleaning & household
        "omo", "brilhante", "ariel", "tixan", "ype", "limpol", "minuano", "comfort", "downy",
        "fofo", "veja", "qboa", "vanish", "candura", "ajax", "lysoform", "harpic", "cif",
        "bombril", "scotch brite", "assolan", "neve", "personal", "dualette", "mili", "scott",
        "fofura", "sublim", "snob", "kitchen",
        // Hygiene & personal care
        "colgate", "sorriso", "sensodyne", "listerine", "dove", "lux", "protex", "rexona",
        "nivea", "pantene", "seda", "elseve", "loreal", "garnier", "tresemme", "clear",
        "palmolive", "phebo", "granado", "johnson", "pampers", "huggies", "turma da monica",
        "always", "intimus", "gillette", "bic", "bozzano",
        // Beverages
        "heineken", "brahma", "skol", "antarctica", "amstel", "stella", "budweiser", "spaten",
        "corona", "bohemia", "original", "devassa", "itaipava", "pepsi", "fanta", "sprite",
        "guarana", "kuwat", "kuat", "tang", "clight", "fresh", "suvalan", "aurora",
        "bonafont", "crystal", "minalba", "indaia", "sao lourenco",
        // Pharmacy / OTC
        "medley", "ems", "eurofarma", "ache", "bayer", "sanofi", "pfizer", "teuto", "prati",
        "cimed", "hypera", "novalgina", "dorflex", "neosaldina", "tylenol", "advil",
        "alivium", "benegrip", "cimegripe", "multigrip", "dipiramed", "neocopan", "buscopan",
        "engov", "epocler", "eno", "estomazil", "rivotril", "glaxo", "gsk", "novartis",
        "roche", "abbott", "sandoz", "germed", "legrand", "geolab", "biolab", "fqm",
        "mantecorp", "myralis", "takeda", "astrazeneca", "merck",
        // Store / private labels
        "qualita", "taeq", "carrefour", "dia", "sending", "sendas", "casino", "marque",
        "bompreco", "extra", "atacadao", "assai",
    )

    private val AMBIGUOUS_SHORT_BRANDS: Set<String> = setOf(
        "dia",
        "extra",
        "original",
        "dona",
        "lider",
    )

    private val EXPLICIT_BRAND_PRECEDERS: Set<String> = setOf(
        "marca",
        "mercado",
        "supermercado",
        "hipermercado",
        "rede",
        "loja",
    )

    private val DIA_BAD_PRECEDERS: Set<String> = setOf(
        "do", "da", "de", "no", "na", "todo", "cada", "bom", "boa", "por", "oferta", "pao", "prato", "sopa",
    )

    private val LIDER_BAD_FOLLOWERS: Set<String> = setOf("de", "em", "do", "da", "no", "na", "nos", "nas")
    private val LIDER_BAD_PRECEDERS: Set<String> = setOf("o", "a", "preco", "como")

    private val LIDER_PRODUCT_CONTEXT: Set<String> = setOf(
        "leite", "lt", "creme", "queijo", "qjo", "manteiga", "achocolatado",
        "bebida", "cafe", "arroz", "feijao", "iogurte", "requeijao", "condensado",
    )

    private val BEER_CONTEXT_TOKENS: Set<String> = setOf(
        "cerveja", "cerv", "chopp", "chope", "pilsen", "malte", "antarctica", "lata", "long", "neck",
    )

    private val PRODUCT_STOPWORDS: Set<String> = setOf(
        "do", "da", "de", "dos", "das", "no", "na", "a", "o", "e", "em", "por", "para",
        "com", "sem", "un", "kg", "g", "ml", "l", "lt", "oferta", "promo", "promocao",
        "hoje", "todo", "cada", "bom", "boa", "dia", "marca",
    )

    data class BrandMatch(
        val rawSpan: String,
        val normalizedBrand: String,
        val startIndex: Int,
        val endIndex: Int,
    )

    fun normalizeBrand(raw: String): String {
        val cleaned = PtBrNormalizer.stripAccents(raw)
            .lowercase(Locale.ROOT)
            .replace(NON_ALPHANUMERIC_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
        return cleaned
    }

    /**
     * Finds the longest known brand phrase inside [normalizedText] respecting word boundaries.
     * User-learned brands are merged dynamically on top of the built-in Brazilian lexicon.
     * Ambiguous short brands (`dia`, `extra`, `original`, `dona`, `lider`) require valid
     * brand/product context so phrases like `"pao do dia"` or `"azeite extra virgem"` never
     * produce false-positive brand matches.
     */
    class PreparedBrands internal constructor(internal val candidates: List<String>)

    private val normalizedBuiltIns: Set<String> by lazy {
        BUILT_IN_BRANDS.asSequence().map(::normalizeBrand).filter { it.length >= 2 }.toSet()
    }
    private val defaultBrands: PreparedBrands by lazy { prepareBrands(emptySet()) }

    fun prepareBrands(knownUserBrands: Set<String>): PreparedBrands {
        val learned = knownUserBrands.asSequence().map(::normalizeBrand).filter { it.length >= 2 }.toSet()
        return PreparedBrands((normalizedBuiltIns + learned).sortedByDescending { it.length })
    }

    fun findBrandInNormalizedText(
        normalizedText: String,
        knownUserBrands: Set<String> = emptySet(),
    ): BrandMatch? = findBrandInNormalizedText(normalizedText,
        if (knownUserBrands.isEmpty()) defaultBrands else prepareBrands(knownUserBrands))

    fun findBrandInNormalizedText(normalizedText: String, brands: PreparedBrands): BrandMatch? {
        if (normalizedText.isBlank()) return null
        val candidates = brands.candidates
        val tokens = normalizedText.split(' ').filter { it.isNotEmpty() }

        for (brand in candidates) {
            var searchFrom = 0
            while (searchFrom <= normalizedText.length - brand.length) {
                val idx = findWholePhraseIndex(normalizedText, brand, startFrom = searchFrom)
                if (idx < 0) break
                val end = idx + brand.length
                val isValid = brand !in AMBIGUOUS_SHORT_BRANDS ||
                    isAmbiguousShortBrandValidInContext(brand, normalizedText, tokens, idx, end)
                if (isValid) {
                    return BrandMatch(
                        rawSpan = normalizedText.substring(idx, end),
                        normalizedBrand = brand,
                        startIndex = idx,
                        endIndex = end,
                    )
                }
                searchFrom = idx + 1
            }
        }
        return null
    }

    private fun isAmbiguousShortBrandValidInContext(
        brand: String,
        normalizedText: String,
        allTokens: List<String>,
        startIdx: Int,
        endIdx: Int,
    ): Boolean {
        val before = normalizedText.substring(0, startIdx).trim().split(' ').filter { it.isNotEmpty() }
        val after = normalizedText.substring(endIdx).trim().split(' ').filter { it.isNotEmpty() }
        val prev = before.lastOrNull()
        val next = after.firstOrNull()

        if (prev != null && prev in EXPLICIT_BRAND_PRECEDERS) {
            return true
        }

        return when (brand) {
            "dia" -> {
                if (prev != null && prev in DIA_BAD_PRECEDERS) return false
                if (next == "a") return false
                allTokens.any { it.length >= 3 && it !in PRODUCT_STOPWORDS && !it.all(Char::isDigit) }
            }
            "extra" -> false // Allowed only with explicit brand/store markers checked above.
            "original" -> allTokens.any { it in BEER_CONTEXT_TOKENS }
            "dona" -> false // Multi-word brands ("dona benta", "dona maria") match earlier by length.
            "lider" -> {
                if (prev != null && prev in LIDER_BAD_PRECEDERS) return false
                if (next != null && next in LIDER_BAD_FOLLOWERS) return false
                allTokens.any { it in LIDER_PRODUCT_CONTEXT }
            }
            else -> true
        }
    }

    private fun findWholePhraseIndex(haystack: String, needle: String, startFrom: Int = 0): Int {
        var searchFrom = startFrom
        while (searchFrom <= haystack.length - needle.length) {
            val idx = haystack.indexOf(needle, startIndex = searchFrom)
            if (idx < 0) return -1
            val beforeOk = idx == 0 || !haystack[idx - 1].isLetterOrDigit()
            val afterIdx = idx + needle.length
            val afterOk = afterIdx == haystack.length || !haystack[afterIdx].isLetterOrDigit()
            if (beforeOk && afterOk) return idx
            searchFrom = idx + 1
        }
        return -1
    }
}
