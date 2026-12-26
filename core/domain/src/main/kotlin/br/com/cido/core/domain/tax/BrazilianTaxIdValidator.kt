package br.com.cido.core.domain.tax

/**
 * Pure Kotlin Mod-11 validator, formatter and text extractor for Brazilian CPF and CNPJ.
 */
object BrazilianTaxIdValidator {
    private val CNPJ_CANDIDATE_REGEX = Regex("(?<!\\d)(?:\\d{2}\\.?\\d{3}\\.?\\d{3}/?\\d{4}-?\\d{2})(?!\\d)")
    private val CPF_CANDIDATE_REGEX = Regex("(?<!\\d)(?:\\d{3}\\.?\\d{3}\\.?\\d{3}-?\\d{2})(?!\\d)")

    fun digitsOnly(raw: String): String = raw.filter(Char::isDigit)

    fun isValidCpf(raw: String): Boolean {
        val d = digitsOnly(raw)
        if (d.length != 11) return false
        if (d.all { it == d[0] }) return false

        val check1 = computeCpfDigit(d, 9)
        if (check1 != (d[9] - '0')) return false
        val check2 = computeCpfDigit(d, 10)
        return check2 == (d[10] - '0')
    }

    fun isValidCnpj(raw: String): Boolean {
        val d = digitsOnly(raw)
        if (d.length != 14) return false
        if (d.all { it == d[0] }) return false

        val weights1 = intArrayOf(5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2)
        val weights2 = intArrayOf(6, 5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2)

        val check1 = computeMod11(d, weights1)
        if (check1 != (d[12] - '0')) return false
        val check2 = computeMod11(d, weights2)
        return check2 == (d[13] - '0')
    }

    fun isValid(raw: String): Boolean = isValidCpf(raw) || isValidCnpj(raw)

    /**
     * Returns digits-only if valid CPF/CNPJ, or `null` otherwise.
     */
    fun sanitizeIfValid(raw: String?): String? {
        val d = raw?.let(::digitsOnly).orEmpty()
        return if (isValidCpf(d) || isValidCnpj(d)) d else null
    }

    fun format(raw: String?): String {
        val d = raw?.let(::digitsOnly).orEmpty()
        return when (d.length) {
            11 -> "${d.substring(0, 3)}.${d.substring(3, 6)}.${d.substring(6, 9)}-${d.substring(9, 11)}"
            14 -> "${d.substring(0, 2)}.${d.substring(2, 5)}.${d.substring(5, 8)}/${d.substring(8, 12)}-${d.substring(12, 14)}"
            else -> raw.orEmpty()
        }
    }

    /**
     * Prefers valid CNPJ first (typical service providers on receipts), then valid CPF.
     */
    fun extractFirstValidCnpjOrCpf(rawText: String): String? {
        if (rawText.isBlank()) return null
        CNPJ_CANDIDATE_REGEX.findAll(rawText).forEach { match ->
            val d = digitsOnly(match.value)
            if (isValidCnpj(d)) return d
        }
        CPF_CANDIDATE_REGEX.findAll(rawText).forEach { match ->
            val d = digitsOnly(match.value)
            if (isValidCpf(d)) return d
        }
        return null
    }

    private fun computeCpfDigit(digits: String, count: Int): Int {
        var sum = 0
        val startWeight = count + 1
        for (i in 0 until count) {
            sum += (digits[i] - '0') * (startWeight - i)
        }
        val rem = sum % 11
        return if (rem < 2) 0 else 11 - rem
    }

    private fun computeMod11(digits: String, weights: IntArray): Int {
        var sum = 0
        for (i in weights.indices) {
            sum += (digits[i] - '0') * weights[i]
        }
        val rem = sum % 11
        return if (rem < 2) 0 else 11 - rem
    }
}
