package br.com.jotta.core.domain.normalize

import br.com.jotta.core.domain.model.ParsedDate
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Kotlin PT-BR normalizer for counterparty names, exact integer monetary values, dates and
 * similarity scoring. Zero floating-point arithmetic is used for money.
 */
object PtBrNormalizer {
    private val COMBINING_MARKS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val ACQUIRER_PREFIX_REGEX = Regex(
        "^(?:pag\\s*\\*|pg\\s*\\*|mp\\s*\\*|mercadopago\\s*\\*|sumup\\s*\\*|stone\\s*\\*|cielo\\s*\\*|ec\\s*\\*|ebn\\s*\\*|dl\\s*\\*|sq\\s*\\*|sp\\s*\\*|pp\\s*\\*|picpay\\s*\\*)\\s*",
    )
    private val CNPJ_REGEX = Regex("\\b\\d{2}\\.?\\d{3}\\.?\\d{3}/?\\d{4}-?\\d{2}\\b")
    private val CPF_REGEX = Regex("\\b\\d{3}\\.?\\d{3}\\.?\\d{3}-?\\d{2}\\b")
    private val LEGAL_SUFFIX_REGEX = Regex("\\b(?:ltda|s/a|s\\.a\\.|sa|eireli|mei|me|epp)\\b")
    private val POS_SUFFIX_REGEX = Regex("(?:\\s+(?:pos|term|terminal|loj|loja|fil|filial)\\s*#?\\d+|\\s+#?\\d{4,})$")
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]")
    private val MULTI_SPACE_REGEX = Regex("\\s+")

    private val MONEY_EXTRACT_REGEX = Regex(
        "^([+\\-−])?\\s*(?:r\\$\\s*)?([+\\-−])?\\s*(\\d+(?:[.,]\\d+)*)$",
        RegexOption.IGNORE_CASE,
    )

    private val ISO_OFFSET_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(?::\\d{2})?(?:\\.\\d+)?(?:Z|[+-]\\d{2}:\\d{2})$")
    private val ISO_LOCAL_DT_REGEX = Regex("^(\\d{4})-(\\d{2})-(\\d{2})[T\\s](\\d{2}):(\\d{2})(?::(\\d{2}))?$")
    private val ISO_DATE_REGEX = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")
    private val BR_DATE_TIME_REGEX = Regex("^(\\d{1,2})[/-](\\d{1,2})[/-](\\d{4})(?:\\s+(?:as\\s+)?(\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?$", RegexOption.IGNORE_CASE)
    private val BR_SHORT_DATE_REGEX = Regex("^(\\d{1,2})/(\\d{1,2})(?:\\s+(?:as\\s+)?(\\d{1,2}):(\\d{2}))?$", RegexOption.IGNORE_CASE)
    private val BR_WRITTEN_DATE_REGEX = Regex("^(\\d{1,2})\\s+(?:de\\s+)?([a-z]{3,12})\\.?(?:\\s+(?:de\\s+)?(\\d{4}))?(?:\\s+(?:as\\s+)?(\\d{1,2}):(\\d{2}))?$", RegexOption.IGNORE_CASE)

    private val PT_MONTHS = mapOf(
        "jan" to 1, "janeiro" to 1,
        "fev" to 2, "fevereiro" to 2,
        "mar" to 3, "marco" to 3,
        "abr" to 4, "abril" to 4,
        "mai" to 5, "maio" to 5,
        "jun" to 6, "junho" to 6,
        "jul" to 7, "julho" to 7,
        "ago" to 8, "agosto" to 8,
        "set" to 9, "setembro" to 9,
        "out" to 10, "outubro" to 10,
        "nov" to 11, "novembro" to 11,
        "dez" to 12, "dezembro" to 12,
    )

    private val YEAR_MONTH_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM", Locale.ROOT)
    private val MONETARY_IN_TEXT_REGEX = Regex(
        "(?:[+\\-−]\\s*)?R\\$\\s*(?:\\d{1,3}(?:\\.\\d{3})+|\\d+),\\d{2}",
        RegexOption.IGNORE_CASE,
    )

    private val YEAR_MONTH_PARSE_REGEX = Regex("^(\\d{4})-(0[1-9]|1[0-2])$")
    private val PT_MONTH_NAMES_FULL = arrayOf(
        "",
        "Janeiro",
        "Fevereiro",
        "Março",
        "Abril",
        "Maio",
        "Junho",
        "Julho",
        "Agosto",
        "Setembro",
        "Outubro",
        "Novembro",
        "Dezembro",
    )

    /**
     * Formats an ISO `YYYY-MM` month string into human-readable PT-BR (`"2026-12" -> "Dezembro 2026"`).
     * Returns the original input unchanged if malformed.
     */
    fun formatYearMonthPtBr(yearMonth: String): String {
        val trimmed = yearMonth.trim()
        val match = YEAR_MONTH_PARSE_REGEX.matchEntire(trimmed) ?: return yearMonth
        val year = match.groupValues[1]
        val month = match.groupValues[2].toInt()
        return "${PT_MONTH_NAMES_FULL[month]} $year"
    }

    /**
     * Replaces any monetary amount formatted in PT-BR (`R$ 0,00`, `-R$ 1.234,56`, etc.) inside
     * free-form text with the masked placeholder `R$ •••,••`.
     */
    fun maskMonetaryAmountsInText(text: String): String {
        if (text.isEmpty()) return text
        return MONETARY_IN_TEXT_REGEX.replace(text) { "R$ •••,••" }
    }

    fun stripAccents(input: String): String {
        val normalized = Normalizer.normalize(input, Normalizer.Form.NFD)
        return COMBINING_MARKS_REGEX.replace(normalized, "")
    }

    fun normalizeCounterparty(raw: String): String {
        if (raw.isBlank()) return ""
        var value = stripAccents(raw).lowercase(Locale.ROOT).trim()
        value = ACQUIRER_PREFIX_REGEX.replace(value, "")
        value = CNPJ_REGEX.replace(value, " ")
        value = CPF_REGEX.replace(value, " ")
        value = value.replace("s/a", " ").replace("s.a.", " ")
        value = NON_ALNUM_REGEX.replace(value, " ")
        value = MULTI_SPACE_REGEX.replace(value, " ").trim()
        value = LEGAL_SUFFIX_REGEX.replace(value, " ")
        value = MULTI_SPACE_REGEX.replace(value, " ").trim()
        value = POS_SUFFIX_REGEX.replace(value, "")
        return MULTI_SPACE_REGEX.replace(value, " ").trim()
    }

    /**
     * Parses a PT-BR or generic decimal monetary string into signed [Long] cents.
     * Supports formats like `"R$ 1.234,56"`, `"1234,56"`, `"12,5"`, `"- R$ 45,90"`, `"1299.90"`,
     * `"1.200"`, and `"R$ 15"`. Returns `null` for blank or malformed strings.
     */
    fun parseMoneyCents(raw: String): Long? {
        val cleaned = raw
            .replace('\u00A0', ' ')
            .replace("−", "-")
            .trim()
        if (cleaned.isEmpty()) return null

        val match = MONEY_EXTRACT_REGEX.matchEntire(cleaned) ?: return null
        val sign1 = match.groupValues[1]
        val sign2 = match.groupValues[2]
        if (sign1.isNotEmpty() && sign2.isNotEmpty()) return null
        val isNegative = sign1 == "-" || sign2 == "-"
        val numberPart = match.groupValues[3]

        val normalizedDecimal = normalizeDecimalNumber(numberPart) ?: return null
        val decimal = normalizedDecimal.toBigDecimalOrNull() ?: return null
        val cents = decimal
            .multiply(BigDecimal.valueOf(100L))
            .setScale(0, RoundingMode.HALF_UP)
        val longValue = runCatching { cents.longValueExact() }.getOrNull() ?: return null
        return if (isNegative) -longValue else longValue
    }

    fun parsePositiveMoneyCents(raw: String): Long? {
        val parsed = parseMoneyCents(raw) ?: return null
        return parsed.takeIf { it > 0L }
    }

    private fun normalizeDecimalNumber(numberPart: String): String? {
        val lastComma = numberPart.lastIndexOf(',')
        val lastDot = numberPart.lastIndexOf('.')

        return when {
            lastComma >= 0 && lastDot >= 0 -> {
                if (lastComma > lastDot) {
                    // PT-BR: 1.234,56
                    val integerPart = numberPart.substring(0, lastComma).replace(".", "").replace(",", "")
                    val fracPart = numberPart.substring(lastComma + 1)
                    if (fracPart.length !in 1..2 || !fracPart.all(Char::isDigit)) return null
                    "$integerPart.$fracPart"
                } else {
                    // US: 1,234.56
                    val integerPart = numberPart.substring(0, lastDot).replace(",", "").replace(".", "")
                    val fracPart = numberPart.substring(lastDot + 1)
                    if (fracPart.length !in 1..2 || !fracPart.all(Char::isDigit)) return null
                    "$integerPart.$fracPart"
                }
            }
            lastComma >= 0 -> {
                if (numberPart.count { it == ',' } > 1) {
                    val parts = numberPart.split(',')
                    if (parts.drop(1).all { it.length == 3 }) parts.joinToString("") else return null
                } else {
                    val fracPart = numberPart.substring(lastComma + 1)
                    val intPart = numberPart.substring(0, lastComma)
                    if (intPart.isEmpty() || fracPart.isEmpty()) return null
                    if (fracPart.length == 3 && intPart.length in 1..3 && intPart != "0") {
                        "$intPart$fracPart"
                    } else if (fracPart.length in 1..2) {
                        "$intPart.$fracPart"
                    } else {
                        return null
                    }
                }
            }
            lastDot >= 0 -> {
                if (numberPart.count { it == '.' } > 1) {
                    val parts = numberPart.split('.')
                    if (parts.drop(1).all { it.length == 3 }) parts.joinToString("") else return null
                } else {
                    val fracPart = numberPart.substring(lastDot + 1)
                    val intPart = numberPart.substring(0, lastDot)
                    if (intPart.isEmpty() || fracPart.isEmpty()) return null
                    if (fracPart.length == 3 && intPart != "0") {
                        // PT-BR thousands separator: 1.250 == 1250
                        "$intPart$fracPart"
                    } else if (fracPart.length in 1..2) {
                        "$intPart.$fracPart"
                    } else {
                        return null
                    }
                }
            }
            else -> numberPart
        }
    }

    /**
     * Parses common PT-BR and ISO-8601 date/datetime strings into UTC epoch ms + zone offset.
     */
    fun parseDatePtBr(
        raw: String,
        defaultZoneOffsetMinutes: Int = -180,
        defaultYear: Int? = null,
    ): ParsedDate? {
        val cleaned = stripAccents(raw).trim()
        if (cleaned.isEmpty()) return null
        val defaultOffset = ZoneOffset.ofTotalSeconds(defaultZoneOffsetMinutes * 60)

        if (ISO_OFFSET_REGEX.matches(cleaned)) {
            return runCatching {
                val odt = OffsetDateTime.parse(cleaned)
                ParsedDate(
                    epochMs = odt.toInstant().toEpochMilli(),
                    zoneOffsetMinutes = odt.offset.totalSeconds / 60,
                    yearMonthIso = odt.format(YEAR_MONTH_FORMAT),
                )
            }.getOrNull()
        }

        ISO_LOCAL_DT_REGEX.matchEntire(cleaned)?.let { m ->
            val year = m.groupValues[1].toInt()
            val month = m.groupValues[2].toInt()
            val day = m.groupValues[3].toInt()
            val hour = m.groupValues[4].toInt()
            val minute = m.groupValues[5].toInt()
            val second = m.groupValues[6].ifEmpty { "0" }.toInt()
            return buildParsedDate(year, month, day, hour, minute, second, defaultOffset)
        }

        ISO_DATE_REGEX.matchEntire(cleaned)?.let { m ->
            val year = m.groupValues[1].toInt()
            val month = m.groupValues[2].toInt()
            val day = m.groupValues[3].toInt()
            return buildParsedDate(year, month, day, 12, 0, 0, defaultOffset)
        }

        BR_DATE_TIME_REGEX.matchEntire(cleaned)?.let { m ->
            val day = m.groupValues[1].toInt()
            val month = m.groupValues[2].toInt()
            val year = m.groupValues[3].toInt()
            val hasTime = m.groupValues[4].isNotEmpty()
            val hour = if (hasTime) m.groupValues[4].toInt() else 12
            val minute = if (hasTime) m.groupValues[5].toInt() else 0
            val second = m.groupValues[6].ifEmpty { "0" }.toInt()
            return buildParsedDate(year, month, day, hour, minute, second, defaultOffset)
        }

        BR_SHORT_DATE_REGEX.matchEntire(cleaned)?.let { m ->
            val year = defaultYear ?: LocalDate.now(defaultOffset).year
            val day = m.groupValues[1].toInt()
            val month = m.groupValues[2].toInt()
            val hasTime = m.groupValues[3].isNotEmpty()
            val hour = if (hasTime) m.groupValues[3].toInt() else 12
            val minute = if (hasTime) m.groupValues[4].toInt() else 0
            return buildParsedDate(year, month, day, hour, minute, 0, defaultOffset)
        }

        BR_WRITTEN_DATE_REGEX.matchEntire(cleaned.lowercase(Locale.ROOT))?.let { m ->
            val day = m.groupValues[1].toInt()
            val monthToken = m.groupValues[2]
            val month = PT_MONTHS[monthToken] ?: return null
            val year = m.groupValues[3].ifEmpty { null }?.toInt()
                ?: defaultYear
                ?: LocalDate.now(defaultOffset).year
            val hasTime = m.groupValues[4].isNotEmpty()
            val hour = if (hasTime) m.groupValues[4].toInt() else 12
            val minute = if (hasTime) m.groupValues[5].toInt() else 0
            return buildParsedDate(year, month, day, hour, minute, 0, defaultOffset)
        }

        return null
    }

    private fun buildParsedDate(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int,
        offset: ZoneOffset,
    ): ParsedDate? = runCatching {
        val ldt = LocalDateTime.of(year, month, day, hour, minute, second)
        val instant: Instant = ldt.toInstant(offset)
        ParsedDate(
            epochMs = instant.toEpochMilli(),
            zoneOffsetMinutes = offset.totalSeconds / 60,
            yearMonthIso = ldt.format(YEAR_MONTH_FORMAT),
        )
    }.getOrNull()

    /**
     * Exact integer-based PT-BR currency formatting (`123456` -> `"R$ 1.234,56"`).
     */
    fun formatMoneyCents(
        cents: Long,
        includeSymbol: Boolean = true,
        masked: Boolean = false,
    ): String {
        if (masked) {
            return if (includeSymbol) "R$ •••,••" else "•••,••"
        }
        val isNegative = cents < 0L
        val absCents = if (cents == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(cents)
        val reais = absCents / 100L
        val frac = (absCents % 100L).toString().padStart(2, '0')
        val reaisStr = reais.toString().reversed().chunked(3).joinToString(".").reversed()
        val prefix = when {
            isNegative && includeSymbol -> "−R$ "
            isNegative -> "−"
            includeSymbol -> "R$ "
            else -> ""
        }
        return "$prefix$reaisStr,$frac"
    }

    /**
     * Computes counterparty similarity on a `0..1000` milli-scale using the max of Jaro-Winkler
     * similarity and token overlap (Jaccard / containment).
     */
    fun counterpartySimilarityMilli(aNorm: String, bNorm: String): Int {
        if (aNorm.isBlank() || bNorm.isBlank()) return 0
        if (aNorm == bNorm) return 1_000

        val jw = jaroWinkler(aNorm, bNorm)
        val tokensA = aNorm.split(' ').filter { it.length >= 2 }.toSet()
        val tokensB = bNorm.split(' ').filter { it.length >= 2 }.toSet()
        val tokenScore = if (tokensA.isEmpty() || tokensB.isEmpty()) {
            0.0
        } else {
            val intersection = tokensA.intersect(tokensB).size.toDouble()
            val minSize = min(tokensA.size, tokensB.size).toDouble()
            val union = tokensA.union(tokensB).size.toDouble()
            val jaccard = intersection / union
            val containment = intersection / minSize
            if (containment >= 1.0 && intersection >= 1.0) {
                max(jaccard, 0.85)
            } else {
                jaccard
            }
        }
        return (max(jw, tokenScore) * 1_000.0).roundToInt().coerceIn(0, 1_000)
    }

    private fun jaroWinkler(s1: String, s2: String): Double {
        val jaro = jaro(s1, s2)
        var prefix = 0
        val maxPrefix = min(4, min(s1.length, s2.length))
        while (prefix < maxPrefix && s1[prefix] == s2[prefix]) {
            prefix++
        }
        return jaro + prefix * 0.1 * (1.0 - jaro)
    }

    private fun jaro(s1: String, s2: String): Double {
        if (s1 == s2) return 1.0
        val len1 = s1.length
        val len2 = s2.length
        if (len1 == 0 || len2 == 0) return 0.0

        val matchDistance = max(0, max(len1, len2) / 2 - 1)
        val s1Matches = BooleanArray(len1)
        val s2Matches = BooleanArray(len2)
        var matches = 0

        for (i in 0 until len1) {
            val start = max(0, i - matchDistance)
            val end = min(i + matchDistance + 1, len2)
            for (j in start until end) {
                if (s2Matches[j] || s1[i] != s2[j]) continue
                s1Matches[i] = true
                s2Matches[j] = true
                matches++
                break
            }
        }
        if (matches == 0) return 0.0

        var transpositions = 0
        var k = 0
        for (i in 0 until len1) {
            if (!s1Matches[i]) continue
            while (!s2Matches[k]) k++
            if (s1[i] != s2[k]) transpositions++
            k++
        }

        val m = matches.toDouble()
        return ((m / len1) + (m / len2) + ((m - transpositions / 2.0) / m)) / 3.0
    }
}
