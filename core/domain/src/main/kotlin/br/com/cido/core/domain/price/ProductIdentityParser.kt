package br.com.cido.core.domain.price

import br.com.cido.core.domain.normalize.PtBrNormalizer
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * Deterministic PT-BR product identity & physical-measure extractor.
 *
 * Uses exact integer scaling (`mcg`, `mg`, `µL`, `UI`) with zero floating-point math.
 */
object ProductIdentityParser {
    private val NON_ALPHANUMERIC_REGEX = Regex("[^a-z0-9\\s]")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val PHARMA_CONTEXT_REGEX = Regex(
        "\\b(?:dipirona|paracetamol|ibuprofeno|amoxicilina|azitromicina|losartana|omeprazol|pantoprazol|" +
            "loratadina|cetirizina|nimesulida|cefalexina|metformina|sinvastatina|atenolol|vitamina|" +
            "comp|cp|cpr|comprimido|comprimidos|caps|capsula|capsulas|gotas|xarope|generico|farma|" +
            "pomada|colirio|drageas|suspensao)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val MULTIPACK_VOLUME_OR_MASS_REGEX = Regex(
        "(?<![a-z0-9])(\\d{1,3})\\s*[x×]\\s*(\\d+(?:[.,]\\d+)?)\\s*(kg|g|mg|mcg|ml|l|lt|litro|litros)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val PACK_COUNT_REGEX = Regex(
        "(?:\\bc\\s*/\\s*|\\bpack\\s+|\\bfardo\\s+|\\bcaixa\\s+c\\s*/\\s*|\\bcx\\s+c\\s*/\\s*|\\bcom\\s+)?(?<![a-z0-9.,])(\\d{1,3})\\s*(cp|cpr|comp|comprimidos?|caps|capsulas?|un|und|unid|unidades?|rolos?|fraldas?|saches?|envelopes?|doses?|flaconetes?|ampolas?|drageas?)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val DOSAGE_EXPLICIT_REGEX = Regex(
        "(?<![a-z0-9.,])(\\d+(?:[.,]\\d+)?)\\s*(mcg|mg|ui)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val MASS_REGEX = Regex(
        "(?<![a-z0-9.,])(\\d+(?:[.,]\\d+)?)\\s*(kg|quilo|quilos|kilo|kilos|g|gr|gramas?)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val VOLUME_REGEX = Regex(
        "(?<![a-z0-9.,])(\\d+(?:[.,]\\d+)?)\\s*(ml|l|lt|lts|litro|litros)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val PER_KG_REGEX = Regex(
        "(?:(?:/|\\bpor\\s+)kg\\b|\\bquilo\\b|\\bpor\\s+quilo\\b)",
        RegexOption.IGNORE_CASE,
    )

    private val MULTI_WORD_QUALIFIERS: List<Pair<Regex, String>> = listOf(
        Regex("\\bzero\\s+lactose\\b") to "zero_lactose",
        Regex("\\bsem\\s+lactose\\b") to "zero_lactose",
        Regex("\\blivre\\s+de\\s+lactose\\b") to "zero_lactose",
        Regex("\\bextra\\s+virgem\\b") to "extra_virgem",
        Regex("\\bextra\\s+forte\\b") to "extra_forte",
        Regex("\\bsem\\s+acucar\\b") to "sem_acucar",
        Regex("\\bzero\\s+acucar\\b") to "sem_acucar",
        Regex("\\bcom\\s+gas\\b") to "com_gas",
        Regex("\\bsem\\s+gas\\b") to "sem_gas",
        Regex("\\btipo\\s*1\\b") to "tipo_1",
        Regex("\\bt\\s*1\\b") to "tipo_1",
        Regex("\\btipo\\s*2\\b") to "tipo_2",
        Regex("\\bt\\s*2\\b") to "tipo_2",
        Regex("\\bsemi\\s*desnatado\\b") to "semidesnatado",
        Regex("\\bsem\\s+gluten\\b") to "sem_gluten",
        Regex("\\bzero\\s+gluten\\b") to "sem_gluten",
        Regex("\\bfolha\\s+dupla\\b") to "folha_dupla",
        Regex("\\bfolha\\s+tripla\\b") to "folha_tripla",
        Regex("\\bpo\\s+compacto\\b") to "po",
        Regex("\\bem\\s+po\\b") to "po",
    )

    private val SINGLE_WORD_QUALIFIERS: Map<String, String> = mapOf(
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
        "comprimidos" to "comprimido",
        "comp" to "comprimido",
        "cp" to "comprimido",
        "cpr" to "comprimido",
        "capsula" to "capsula",
        "capsulas" to "capsula",
        "caps" to "capsula",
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
        "t1" to "tipo_1",
        "t2" to "tipo_2",
    )

    private val STOPWORDS: Set<String> = setOf(
        "pct", "pacote", "emb", "embalagem", "frasco", "fr", "garrafa", "gf", "lata", "lt",
        "pet", "tp", "tetrapak", "caixa", "cx", "sache", "pote", "refil", "c", "com", "de",
        "da", "do", "das", "dos", "em", "para", "p", "e", "a", "o", "as", "os", "no", "na",
        "uht", "sodica", "monoidratada", "torrado", "moido", "tipo", "fardo", "pack", "promo",
        "promocao", "oferta", "unidade", "un", "und", "unid", "cp", "comp", "cpr", "caps",
        "comprimido", "comprimidos", "capsula", "capsulas", "rolo", "rolos", "peso", "liq",
        "liquido", "kg", "g", "gr", "mg", "mcg", "ml", "l", "litro", "litros", "ui", "x",
        "generico", "med", "medicamento", "farma", "sodio", "potassica", "calcio",
    )

    fun parse(
        rawLabel: String,
        explicitBrand: String? = null,
        knownUserBrands: Set<String> = emptySet(),
        isPerKgHint: Boolean = false,
        preparedBrands: BrazilianBrandLexicon.PreparedBrands? = null,
    ): ParsedProductIdentity {
        val trimmedLabel = rawLabel.trim()
        val normalizedRaw = PtBrNormalizer.stripAccents(trimmedLabel)
            .lowercase(Locale.ROOT)
            .replace('\u00A0', ' ')

        val isPharma = PHARMA_CONTEXT_REGEX.containsMatchIn(normalizedRaw)
        val isPerKg = isPerKgHint || PER_KG_REGEX.containsMatchIn(normalizedRaw)

        var working = normalizedRaw
        var dosageMcg: Long? = null
        var dosageUnit: DosageUnit? = null
        var massMg: Long? = null
        var volumeMicroL: Long? = null
        var packCount: Int? = null

        // 1. Multipack patterns (e.g., "6x350ml", "12 x 200g")
        MULTIPACK_VOLUME_OR_MASS_REGEX.find(working)?.let { m ->
            packCount = m.groupValues[1].toIntOrNull()
            val amountRaw = m.groupValues[2]
            val unit = m.groupValues[3].lowercase(Locale.ROOT)
            when (unit) {
                "kg" -> massMg = scaleToLong(amountRaw, 1_000_000L)
                "g" -> if (isPharma) {
                    dosageMcg = scaleToLong(amountRaw, 1_000_000L)
                    dosageUnit = DosageUnit.MCG
                } else {
                    massMg = scaleToLong(amountRaw, 1_000L)
                }
                "mg" -> {
                    dosageMcg = scaleToLong(amountRaw, 1_000L)
                    dosageUnit = DosageUnit.MCG
                }
                "mcg" -> {
                    dosageMcg = scaleToLong(amountRaw, 1L)
                    dosageUnit = DosageUnit.MCG
                }
                "ml" -> volumeMicroL = scaleToLong(amountRaw, 1_000L)
                "l", "lt", "litro", "litros" -> volumeMicroL = scaleToLong(amountRaw, 1_000_000L)
            }
            working = working.replaceRange(m.range, " ")
        }

        // 2. Explicit dosages (mg, mcg, UI)
        if (dosageMcg == null) {
            DOSAGE_EXPLICIT_REGEX.find(working)?.let { m ->
                val amountRaw = m.groupValues[1]
                val unit = m.groupValues[2].lowercase(Locale.ROOT)
                when (unit) {
                    "mg" -> {
                        dosageMcg = scaleToLong(amountRaw, 1_000L)
                        dosageUnit = DosageUnit.MCG
                    }
                    "mcg" -> {
                        dosageMcg = scaleToLong(amountRaw, 1L)
                        dosageUnit = DosageUnit.MCG
                    }
                    "ui" -> {
                        dosageMcg = scaleToLong(amountRaw, 1L)
                        dosageUnit = DosageUnit.UI
                    }
                }
                working = working.replaceRange(m.range, " ")
            }
        }

        // 3. Volume (ml, L, litro)
        if (volumeMicroL == null) {
            VOLUME_REGEX.find(working)?.let { m ->
                val amountRaw = m.groupValues[1]
                val unit = m.groupValues[2].lowercase(Locale.ROOT)
                volumeMicroL = when (unit) {
                    "ml" -> scaleToLong(amountRaw, 1_000L)
                    else -> scaleToLong(amountRaw, 1_000_000L)
                }
                working = working.replaceRange(m.range, " ")
            }
        }

        // 4. Pack count (e.g., "c/ 20 comp", "20cp", "12 rolos")
        if (packCount == null) {
            PACK_COUNT_REGEX.find(working)?.let { m ->
                packCount = m.groupValues[1].toIntOrNull()
                val unitToken = m.groupValues[2].lowercase(Locale.ROOT)
                // Keep dosage form qualifiers intact (comp/cp/caps/etc.) before wiping.
                val formHint = when {
                    unitToken.startsWith("cp") || unitToken.startsWith("comp") -> " comprimido "
                    unitToken.startsWith("caps") -> " capsula "
                    else -> " "
                }
                working = working.replaceRange(m.range, formHint)
            }
        }

        // 5. Mass (kg, g) — treated as dosage in pharmaceutical context when dosage is not yet set
        if (massMg == null) {
            MASS_REGEX.find(working)?.let { m ->
                val amountRaw = m.groupValues[1]
                val unit = m.groupValues[2].lowercase(Locale.ROOT)
                if (isPharma && (unit == "g" || unit == "gr" || unit.startsWith("grama")) && dosageMcg == null) {
                    dosageMcg = scaleToLong(amountRaw, 1_000_000L)
                    dosageUnit = DosageUnit.MCG
                } else {
                    massMg = when {
                        unit == "kg" || unit.startsWith("quilo") || unit.startsWith("kilo") ->
                            scaleToLong(amountRaw, 1_000_000L)
                        else -> scaleToLong(amountRaw, 1_000L)
                    }
                }
                working = working.replaceRange(m.range, " ")
            }
        }

        // 6. Remove `/kg` tokens from text
        working = PER_KG_REGEX.replace(working, " ")

        // 7. Extract multi-word critical qualifiers BEFORE stripping brand/stopwords
        val qualifiers = linkedSetOf<String>()
        var qualifierSource = working
            .replace(NON_ALPHANUMERIC_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
        for ((regex, canonicalQualifier) in MULTI_WORD_QUALIFIERS) {
            if (regex.containsMatchIn(qualifierSource)) {
                qualifiers.add(canonicalQualifier)
                qualifierSource = regex.replace(qualifierSource, " ").replace(WHITESPACE_REGEX, " ").trim()
            }
        }

        // 8. Detect & remove brand (explicit brand takes precedence over lexicon)
        val normalizedExplicitBrand = explicitBrand?.trim()?.takeIf { it.isNotEmpty() }
            ?.let(BrazilianBrandLexicon::normalizeBrand)
            ?.takeIf { it.length >= 2 }

        val brandRaw: String?
        val brandNorm: String?
        if (normalizedExplicitBrand != null) {
            brandRaw = explicitBrand!!.trim()
            brandNorm = normalizedExplicitBrand
            qualifierSource = removeWholePhrase(qualifierSource, normalizedExplicitBrand)
        } else {
            val found = if (preparedBrands == null) BrazilianBrandLexicon.findBrandInNormalizedText(qualifierSource, knownUserBrands)
                else BrazilianBrandLexicon.findBrandInNormalizedText(qualifierSource, preparedBrands)
            if (found != null) {
                brandNorm = found.normalizedBrand
                brandRaw = found.rawSpan.split(' ')
                    .joinToString(" ") { word ->
                        word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
                    }
                qualifierSource = removeWholePhrase(qualifierSource, found.normalizedBrand)
            } else {
                brandRaw = null
                brandNorm = null
            }
        }

        // 9. Tokenize remaining words & extract single-word critical qualifiers
        val rawTokens = qualifierSource
            .split(' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.all(Char::isDigit) }

        val coreTokens = linkedSetOf<String>()
        var leadingRoot: String? = null
        for (token in rawTokens) {
            val mappedQualifier = SINGLE_WORD_QUALIFIERS[token]
            if (mappedQualifier != null) {
                qualifiers.add(mappedQualifier)
            }
            if (token in STOPWORDS && mappedQualifier == null) continue
            if (token in STOPWORDS && mappedQualifier != null) continue
            if (token.length < 2) continue
            if (leadingRoot == null && mappedQualifier == null) {
                leadingRoot = token
            }
            coreTokens.add(mappedQualifier ?: token)
        }
        // Ensure every qualifier is represented cleanly in coreTokens too
        coreTokens.addAll(qualifiers)
        if (leadingRoot == null) {
            leadingRoot = coreTokens.firstOrNull()
        }

        // Avoid "zero" duplicating "zero_lactose" when "zero lactose" was matched as multi-word
        if ("zero_lactose" in qualifiers) {
            qualifiers.remove("zero")
            coreTokens.remove("zero")
        }
        // Remove standalone "po" if empty? No, keep "po" so "sabao em po" != "sabao liquido"!

        val signature = ProductMeasureSignature(
            dosageMcg = dosageMcg,
            dosageUnit = dosageUnit,
            massMg = massMg,
            volumeMicroL = volumeMicroL,
            packCount = packCount,
            isPerKg = isPerKg,
        )

        val sortedCore = coreTokens.sorted().joinToString(" ")
        val suffix = signature.encodeKeySuffix()
        val canonicalKey = when {
            sortedCore.isEmpty() -> ""
            suffix.isEmpty() -> sortedCore
            else -> "$sortedCore|$suffix"
        }

        return ParsedProductIdentity(
            displayName = trimmedLabel,
            canonicalProductKey = canonicalKey,
            coreTokens = coreTokens,
            leadingRootToken = leadingRoot,
            criticalQualifiers = qualifiers,
            brandRaw = brandRaw,
            brandNorm = brandNorm,
            measureSignature = signature,
        )
    }

    private fun scaleToLong(rawNumber: String, factor: Long): Long? {
        val normalized = rawNumber.replace(',', '.')
        val decimal = normalized.toBigDecimalOrNull() ?: return null
        return runCatching {
            decimal.multiply(BigDecimal.valueOf(factor))
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact()
        }.getOrNull()?.takeIf { it > 0L }
    }

    private fun removeWholePhrase(text: String, phrase: String): String {
        if (text.isBlank() || phrase.isBlank()) return text
        val escaped = Regex.escape(phrase)
        return text.replace(Regex("(?<![a-z0-9])$escaped(?![a-z0-9])"), " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }
}
