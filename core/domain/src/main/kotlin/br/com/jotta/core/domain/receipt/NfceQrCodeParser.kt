package br.com.jotta.core.domain.receipt

import br.com.jotta.core.domain.normalize.PtBrNormalizer

/**
 * Pure Kotlin offline parser for Brazilian NFC-e / NF-e QR Code URLs (v1/v2/v3 `?p=` or `chNFe=`).
 *
 * Validates the 44-digit SEFAZ access key structure, all 27 IBGE UF codes, model (`65`/`55`),
 * emission month/year, and Mod-11 check digit — zero network access required (#28).
 */
data class ParsedNfceQrCode(
    val accessKey: String,
    val ufCode: String,
    val ufSigla: String,
    val yearMonth: String,
    val cnpj: String,
    val model: String,
    val series: String,
    val number: String,
    val totalValueCents: Long? = null,
    val qrVersion: String? = null,
    val rawUrl: String,
)

object NfceQrCodeParser {
    val UF_BY_IBGE: Map<String, String> = mapOf(
        "11" to "RO",
        "12" to "AC",
        "13" to "AM",
        "14" to "RR",
        "15" to "PA",
        "16" to "AP",
        "17" to "TO",
        "21" to "MA",
        "22" to "PI",
        "23" to "CE",
        "24" to "RN",
        "25" to "PB",
        "26" to "PE",
        "27" to "AL",
        "28" to "SE",
        "29" to "BA",
        "31" to "MG",
        "32" to "ES",
        "33" to "RJ",
        "35" to "SP",
        "41" to "PR",
        "42" to "SC",
        "43" to "RS",
        "50" to "MS",
        "51" to "MT",
        "52" to "GO",
        "53" to "DF",
    )

    private val P_PARAM_REGEX = Regex("[?&]p=([^&\\s]+)", RegexOption.IGNORE_CASE)
    private val CH_NFE_PARAM_REGEX = Regex("[?&]chNFe=(\\d{44})(?:[&\\s]|$)", RegexOption.IGNORE_CASE)
    private val RAW_KEY_REGEX = Regex("\\b(\\d{44})\\b")
    private val VNF_PARAM_REGEX = Regex("[?&]vNF=([\\d.,]+)", RegexOption.IGNORE_CASE)

    fun parse(rawContent: String): ParsedNfceQrCode? {
        val trimmed = rawContent.trim()
        if (trimmed.isEmpty()) return null

        val pValue = P_PARAM_REGEX.find(trimmed)?.groupValues?.get(1)
        val pParts = pValue?.split("|")
        val candidateKey = when {
            pParts != null && pParts.isNotEmpty() -> pParts[0].filter(Char::isDigit)
            else -> CH_NFE_PARAM_REGEX.find(trimmed)?.groupValues?.get(1)
                ?: RAW_KEY_REGEX.find(trimmed.replace(" ", ""))?.groupValues?.get(1)
                ?: return null
        }

        if (!isValidAccessKey(candidateKey)) return null

        val ufCode = candidateKey.substring(0, 2)
        val ufSigla = UF_BY_IBGE[ufCode] ?: return null
        val aa = candidateKey.substring(2, 4)
        val mm = candidateKey.substring(4, 6)
        val cnpj = candidateKey.substring(6, 20)
        val model = candidateKey.substring(20, 22)
        val series = candidateKey.substring(22, 25)
        val number = candidateKey.substring(25, 34)

        val qrVersion = pParts?.getOrNull(1)?.takeIf { it.all(Char::isDigit) && it.length in 1..2 }
        // In v1/v2 SEFAZ URLs, vNF can appear as a query param or (rarely) pipe field #5 (when >= 6 parts and decimal).
        val vnfQuery = VNF_PARAM_REGEX.find(trimmed)?.groupValues?.get(1)
        val vnfPipe = pParts?.getOrNull(4)?.takeIf { it.contains('.') || it.contains(',') }
        val totalCents = (vnfQuery ?: vnfPipe)?.let { parseDecimalAmountCents(it) }

        return ParsedNfceQrCode(
            accessKey = candidateKey,
            ufCode = ufCode,
            ufSigla = ufSigla,
            yearMonth = "20$aa-$mm",
            cnpj = cnpj,
            model = model,
            series = series,
            number = number,
            totalValueCents = totalCents,
            qrVersion = qrVersion,
            rawUrl = trimmed,
        )
    }

    fun isValidAccessKey(key: String): Boolean {
        if (key.length != 44 || !key.all(Char::isDigit)) return false
        val uf = key.substring(0, 2)
        if (!UF_BY_IBGE.containsKey(uf)) return false
        val month = key.substring(4, 6).toIntOrNull() ?: return false
        if (month !in 1..12) return false
        val model = key.substring(20, 22)
        if (model != "65" && model != "55") return false
        val expectedDv = computeMod11CheckDigit(key.substring(0, 43))
        val actualDv = key[43].digitToInt()
        return expectedDv == actualDv
    }

    /**
     * Standard SEFAZ Mod-11 check digit over the first 43 digits using weights 2..9 right-to-left.
     */
    fun computeMod11CheckDigit(first43Digits: String): Int {
        require(first43Digits.length == 43 && first43Digits.all(Char::isDigit)) {
            "Expected exactly 43 digits for Mod-11 check digit"
        }
        var weight = 2
        var sum = 0
        for (i in 42 downTo 0) {
            sum += first43Digits[i].digitToInt() * weight
            weight = if (weight == 9) 2 else weight + 1
        }
        val rem = sum % 11
        return if (rem < 2) 0 else 11 - rem
    }

    private fun parseDecimalAmountCents(raw: String): Long? {
        val clean = raw.trim()
        // SEFAZ URLs use dot decimal (e.g. 123.45).
        val normalized = if (clean.contains('.') && !clean.contains(',')) {
            clean.replace('.', ',')
        } else {
            clean
        }
        return PtBrNormalizer.parsePositiveMoneyCents(normalized)
    }
}
