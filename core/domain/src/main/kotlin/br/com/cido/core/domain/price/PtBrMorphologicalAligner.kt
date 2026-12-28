package br.com.cido.core.domain.price

import br.com.cido.core.domain.normalize.PtBrNormalizer
import java.util.Locale

data class MorphologicalAlignment(
    val scoreMilli: Int,
    val canMatchCartToReceipt: Boolean,
    val canAutoMergeCatalog: Boolean,
    val unmatchedDistinctiveLeft: Set<String>,
    val unmatchedDistinctiveRight: Set<String>,
) {
    companion object {
        val ZERO = MorphologicalAlignment(
            scoreMilli = 0,
            canMatchCartToReceipt = false,
            canAutoMergeCatalog = false,
            unmatchedDistinctiveLeft = emptySet(),
            unmatchedDistinctiveRight = emptySet(),
        )
    }
}

/**
 * Deterministic PT-BR morphological aligner combining:
 * 1. PDV lexicon + core abbreviation expansion
 * 2. Prefix truncation (`pirac` -> `piracanjuba`, `bisc` -> `biscoito`, `int` -> `integral`)
 * 3. Consonantal-skeleton ordered subsequence (`lt` -> `leite`, `qjo` -> `queijo`, `frg` -> `frango`)
 *
 * Protected by strict hard gates:
 * - Physical measure equality (when both sides carry an explicit measure)
 * - Mutually exclusive qualifier conflict rejection (`integral != desnatado`, `coco != neutro`, etc.)
 * - Explicit brand conflict rejection
 * - Leftover 3+ letter distinctive-token anti-collision guard (`MOR` vs `MAR`, `COCO` vs `NEUTRO`)
 */
object PtBrMorphologicalAligner {
    private const val TOKEN_MATCH_MIN_MILLI = 820
    private const val CART_MATCH_MIN_MILLI = 780

    /**
     * Built-in fallback POS abbreviations so pure domain callers without Android assets still
     * align core Brazilian receipt patterns. Deliberately omits ambiguous 3-letter flavor
     * prefixes (`mor`, `mar`, `lim`, `lar`).
     */
    private val CORE_ABBREVIATIONS: Map<String, String> = mapOf(
        "lt" to "leite",
        "lte" to "leite",
        "int" to "integral",
        "integ" to "integral",
        "desn" to "desnatado",
        "desnat" to "desnatado",
        "semidesn" to "semidesnatado",
        "bisc" to "biscoito",
        "rech" to "recheado",
        "choc" to "chocolate",
        "qjo" to "queijo",
        "qj" to "queijo",
        "muss" to "mussarela",
        "muc" to "mussarela",
        "req" to "requeijao",
        "mant" to "manteiga",
        "marg" to "margarina",
        "iog" to "iogurte",
        "frg" to "frango",
        "ling" to "linguica",
        "calab" to "calabresa",
        "tosc" to "toscana",
        "sals" to "salsicha",
        "pres" to "presunto",
        "mort" to "mortadela",
        "det" to "detergente",
        "deterg" to "detergente",
        "sab" to "sabao",
        "sabo" to "sabonete",
        "amac" to "amaciante",
        "desinf" to "desinfetante",
        "alv" to "alvejante",
        "sh" to "shampoo",
        "shamp" to "shampoo",
        "cond" to "condicionador",
        "desod" to "desodorante",
        "frald" to "fralda",
        "abs" to "absorvente",
        "refr" to "refrigerante",
        "refrig" to "refrigerante",
        "cerv" to "cerveja",
        "caf" to "cafe",
        "arr" to "arroz",
        "feij" to "feijao",
        "mac" to "macarrao",
        "far" to "farinha",
        "acuc" to "acucar",
        "azeit" to "azeite",
        "dip" to "dipirona",
        "parac" to "paracetamol",
        "ibup" to "ibuprofeno",
        "omep" to "omeprazol",
        "losart" to "losartana",
        "cpr" to "comprimido",
        "comp" to "comprimido",
        "cp" to "comprimido",
        "caps" to "capsula",
        "gts" to "gotas",
        "liq" to "liquido",
        "neut" to "neutro",
        "trad" to "tradicional",
        "ban" to "banana",
        "tom" to "tomate",
        "ceb" to "cebola",
        "bat" to "batata",
    )

    private val EXCLUSIVE_QUALIFIER_GROUPS: List<Set<String>> = listOf(
        setOf("integral", "desnatado", "semidesnatado"),
        setOf("com_gas", "sem_gas"),
        setOf("po", "liquido", "gel"),
        setOf("comprimido", "capsula", "gotas", "xarope", "pomada"),
        setOf("parboilizado", "arboreo", "branco"),
        setOf("tipo_1", "tipo_2"),
        setOf("zero", "tradicional"),
        setOf("neutro", "coco", "limao", "maca"),
        setOf("carioca", "preto"),
        setOf("infantil", "adulto"),
    )

    private val NON_DISTINCTIVE_FILLERS: Set<String> = setOf(
        "uht", "longa", "vida", "tipo", "sabor", "pacote", "pct", "unidade", "un", "und", "unid",
        "fatiado", "resfriado", "congelado", "especial", "selecionado", "de", "da", "do", "das",
        "dos", "em", "com", "sem", "para", "por", "e", "a", "o", "as", "os", "no", "na", "emb",
        "cx", "caixa", "fr", "frasco", "gf", "garrafa", "lt", "lata", "pet", "tp", "tetrapak",
        "pote", "refil", "prod", "item", "oferta", "promo", "promocao", "peso", "liq", "kg", "g",
        "gr", "mg", "mcg", "ml", "l", "litro", "litros", "ui",
    )

    private val QUALIFIER_TOKENS: Map<String, String> = mapOf(
        "integral" to "integral",
        "desnatado" to "desnatado",
        "semidesnatado" to "semidesnatado",
        "zero" to "zero",
        "diet" to "diet",
        "light" to "light",
        "parboilizado" to "parboilizado",
        "arboreo" to "arboreo",
        "branco" to "branco",
        "gourmet" to "gourmet",
        "tradicional" to "tradicional",
        "descafeinado" to "descafeinado",
        "gotas" to "gotas",
        "xarope" to "xarope",
        "comprimido" to "comprimido",
        "capsula" to "capsula",
        "pomada" to "pomada",
        "gel" to "gel",
        "po" to "po",
        "liquido" to "liquido",
        "infantil" to "infantil",
        "adulto" to "adulto",
        "carioca" to "carioca",
        "preto" to "preto",
        "neutro" to "neutro",
        "limao" to "limao",
        "coco" to "coco",
        "maca" to "maca",
    )

    fun align(
        left: ParsedProductIdentity,
        right: ParsedProductIdentity,
        lexicon: PdvLexicon = PdvLexicon.EMPTY,
    ): MorphologicalAlignment {
        // Hard Gate 1: bulk /kg mode must match.
        if (left.measureSignature.isPerKg != right.measureSignature.isPerKg) {
            return MorphologicalAlignment.ZERO
        }

        // Hard Gate 2: strict physical-measure equality when both sides carry explicit measures.
        if (!left.measureSignature.isPerKg &&
            left.measureSignature.hasExplicitMeasure &&
            right.measureSignature.hasExplicitMeasure &&
            !left.measureSignature.isStrictlyComparableWith(right.measureSignature)
        ) {
            return MorphologicalAlignment.ZERO
        }

        val leftExpanded = expandTokens(left, lexicon)
        val rightExpanded = expandTokens(right, lexicon)
        if (leftExpanded.isEmpty() || rightExpanded.isEmpty()) {
            return MorphologicalAlignment.ZERO
        }

        // Hard Gate 3: mutually exclusive qualifiers cannot collide (after abbreviation expansion).
        val leftQualifiers = collectQualifiers(left, leftExpanded)
        val rightQualifiers = collectQualifiers(right, rightExpanded)
        for (group in EXCLUSIVE_QUALIFIER_GROUPS) {
            val lq = leftQualifiers.intersect(group)
            val rq = rightQualifiers.intersect(group)
            if (lq.isNotEmpty() && rq.isNotEmpty() && lq != rq) {
                return MorphologicalAlignment.ZERO
            }
        }

        // Hard Gate 4: explicit conflicting brands cannot match Cart x Receipt or auto-merge.
        val leftBrand = left.brandNorm?.takeIf { it.isNotBlank() }
        val rightBrand = right.brandNorm?.takeIf { it.isNotBlank() }
        if (leftBrand != null && rightBrand != null && !brandsMatch(leftBrand, rightBrand)) {
            return MorphologicalAlignment.ZERO
        }

        // Include brandNorm tokens in the alignment set so abbreviated receipt brands like "pirac"
        // align directly against full extracted brandNorm "piracanjuba".
        val leftTokens = buildAlignmentTokens(leftExpanded, leftBrand)
        val rightTokens = buildAlignmentTokens(rightExpanded, rightBrand)
        val leftBrandTokens = leftBrand?.let(::tokenizeNormalized)?.toSet().orEmpty()
        val rightBrandTokens = rightBrand?.let(::tokenizeNormalized)?.toSet().orEmpty()

        // Build all eligible pairs sorted descending by similarity.
        data class PairScore(val i: Int, val j: Int, val score: Int)
        val candidates = ArrayList<PairScore>()
        for (i in leftTokens.indices) {
            for (j in rightTokens.indices) {
                val sim = tokenSimilarityMilli(leftTokens[i], rightTokens[j])
                if (sim >= TOKEN_MATCH_MIN_MILLI) {
                    candidates.add(PairScore(i, j, sim))
                }
            }
        }
        if (candidates.isEmpty()) return MorphologicalAlignment.ZERO
        candidates.sortByDescending { it.score }

        val usedLeft = BooleanArray(leftTokens.size)
        val usedRight = BooleanArray(rightTokens.size)
        var matchedSum = 0
        var matchedCount = 0
        var nonBrandMatchCount = 0

        for (pair in candidates) {
            if (usedLeft[pair.i] || usedRight[pair.j]) continue
            usedLeft[pair.i] = true
            usedRight[pair.j] = true
            matchedSum += pair.score
            matchedCount++
            val lTok = leftTokens[pair.i]
            val rTok = rightTokens[pair.j]
            if (lTok !in leftBrandTokens || rTok !in rightBrandTokens) {
                nonBrandMatchCount++
            }
        }
        if (matchedCount == 0 || nonBrandMatchCount == 0) {
            return MorphologicalAlignment.ZERO
        }

        val unmatchedDistinctiveLeft = leftTokens.indices
            .asSequence()
            .filter { !usedLeft[it] }
            .map { leftTokens[it] }
            .filter { it.length >= 3 && it !in NON_DISTINCTIVE_FILLERS }
            .toSet()

        val unmatchedDistinctiveRight = rightTokens.indices
            .asSequence()
            .filter { !usedRight[it] }
            .map { rightTokens[it] }
            .filter { it.length >= 3 && it !in NON_DISTINCTIVE_FILLERS }
            .toSet()

        // Strict anti-collision guard: opposing leftover 3+ letter tokens (MOR vs MAR, COCO vs NEUTRO)
        // strictly prohibit both cart matching and catalog auto-merge.
        if (unmatchedDistinctiveLeft.isNotEmpty() && unmatchedDistinctiveRight.isNotEmpty()) {
            return MorphologicalAlignment.ZERO
        }

        val avgPairScore = matchedSum / matchedCount
        val unmatchedNonBrandLeft = unmatchedDistinctiveLeft - leftBrandTokens
        val unmatchedNonBrandRight = unmatchedDistinctiveRight - rightBrandTokens
        val unmatchedPenalty = (unmatchedDistinctiveLeft.size + unmatchedDistinctiveRight.size) * 65
        val rawScore = (avgPairScore - unmatchedPenalty).coerceIn(0, 1000)

        val canMatchCart = rawScore >= CART_MATCH_MIN_MILLI
        val canAutoMerge = canMatchCart &&
            leftQualifiers == rightQualifiers &&
            unmatchedNonBrandLeft.isEmpty() &&
            unmatchedNonBrandRight.isEmpty()

        return MorphologicalAlignment(
            scoreMilli = rawScore,
            canMatchCartToReceipt = canMatchCart,
            canAutoMergeCatalog = canAutoMerge,
            unmatchedDistinctiveLeft = unmatchedDistinctiveLeft,
            unmatchedDistinctiveRight = unmatchedDistinctiveRight,
        )
    }

    /**
     * Similarity score (`0..1000`) between two accent-free lowercase tokens using:
     * exact equality, prefix truncation, or consonantal ordered subsequence with vowel anti-collision.
     */
    fun tokenSimilarityMilli(rawA: String, rawB: String): Int {
        val a = normalizeToken(rawA)
        val b = normalizeToken(rawB)
        if (a.isEmpty() || b.isEmpty()) return 0
        if (a == b) return 1000

        val short = if (a.length <= b.length) a else b
        val long = if (a.length <= b.length) b else a
        // Two different equal-length words (e.g., "mor" vs "mar") never match.
        if (short.length == long.length) return 0

        // 1. Prefix truncation (e.g., "pirac" -> "piracanjuba", "bisc" -> "biscoito", "int" -> "integral").
        if (short.length >= 3 && long.startsWith(short)) {
            return (860 + (120 * short.length) / long.length).coerceAtMost(980)
        }

        // 2. Consonantal-skeleton ordered subsequence (e.g., "lt" -> "leite", "qjo" -> "queijo", "frg" -> "frango").
        if (short.length >= 2 &&
            long.length >= short.length + 2 &&
            short[0] == long[0] &&
            short.count(::isConsonant) >= 2
        ) {
            // Vowel anti-collision: CV-prefix like "mor" / "mar" / "lim" / "lar" must agree on vowel.
            if (!isConsonant(short[1]) && long[1] != short[1]) {
                return 0
            }
            if (isOrderedSubsequence(short, long)) {
                return 830 + minOf(90, short.length * 20)
            }
        }
        return 0
    }

    private val DAIRY_LT_CONTEXT_TOKENS: Set<String> = setOf(
        "uht", "int", "integ", "integral", "desn", "desnat", "desnatado", "semidesn", "semidesnatado",
        "cond", "condensado", "lactose", "zlact", "po", "creme", "cr", "doce", "ferm", "fermentado",
        "pirac", "piracanjuba", "italac", "parmalat", "elege", "itambe", "tirol", "molico", "ninho",
        "shefa", "jussara", "lider", "quata", "paulista", "batavo",
    )

    private fun expandTokens(identity: ParsedProductIdentity, lexicon: PdvLexicon): List<String> {
        val rawTokens = if (identity.coreTokens.isNotEmpty()) {
            identity.coreTokens.toList()
        } else {
            tokenizeNormalized(identity.displayName)
        }
        val out = ArrayList<String>(rawTokens.size + 1)
        for (raw in rawTokens) {
            val clean = normalizeToken(raw)
            if (clean.isEmpty()) continue
            val expanded = lexicon.expandToken(clean) ?: CORE_ABBREVIATIONS[clean]
            if (expanded != null) {
                for (part in expanded.split(' ')) {
                    if (part.isNotEmpty()) out.add(part)
                }
            } else {
                out.add(clean)
            }
        }
        // Recover "LT" -> "leite" when ProductIdentityParser stripped "lt" as packaging stopword ("lata")
        // in clear Brazilian dairy context (e.g. "LT UHT INT PIRAC 1L"), without affecting "CERV LT 350ML".
        if ("leite" !in out) {
            val displayTokens = tokenizeNormalized(identity.displayName)
            if ("lt" in displayTokens && displayTokens.any { it in DAIRY_LT_CONTEXT_TOKENS }) {
                out.add(0, "leite")
            }
        }
        return out
    }

    private fun collectQualifiers(identity: ParsedProductIdentity, expandedTokens: List<String>): Set<String> {
        val out = linkedSetOf<String>()
        out.addAll(identity.criticalQualifiers)
        for (tok in expandedTokens) {
            QUALIFIER_TOKENS[tok]?.let(out::add)
        }
        if ("zero_lactose" in out) {
            out.remove("zero")
        }
        return out
    }

    private fun buildAlignmentTokens(expanded: List<String>, brandNorm: String?): List<String> {
        val set = linkedSetOf<String>()
        for (tok in expanded) {
            if (tok.isNotEmpty() && tok !in NON_DISTINCTIVE_FILLERS) {
                set.add(tok)
            }
        }
        if (brandNorm != null) {
            for (bt in tokenizeNormalized(brandNorm)) {
                if (bt.isNotEmpty() && bt !in NON_DISTINCTIVE_FILLERS) {
                    set.add(bt)
                }
            }
        }
        return set.toList()
    }

    private fun brandsMatch(brandA: String, brandB: String): Boolean {
        val a = normalizePhrase(brandA)
        val b = normalizePhrase(brandB)
        if (a == b) return true
        return tokenSimilarityMilli(a.replace(" ", ""), b.replace(" ", "")) >= TOKEN_MATCH_MIN_MILLI
    }

    private fun isOrderedSubsequence(short: String, long: String): Boolean {
        var j = 0
        for (c in long) {
            if (c == short[j]) {
                j++
                if (j == short.length) return true
            }
        }
        return false
    }

    private fun isConsonant(c: Char): Boolean = c in 'a'..'z' && c !in "aeiou"

    private fun normalizeToken(raw: String): String =
        PtBrNormalizer.stripAccents(raw)
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]"), "")
            .trim()

    private fun normalizePhrase(raw: String): String =
        PtBrNormalizer.stripAccents(raw)
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun tokenizeNormalized(raw: String): List<String> =
        normalizePhrase(raw).split(' ').filter { it.isNotEmpty() }
}
