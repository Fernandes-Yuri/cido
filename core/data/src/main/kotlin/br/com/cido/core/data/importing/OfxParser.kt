package br.com.cido.core.data.importing

import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.normalize.PtBrNormalizer
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime
import java.time.ZoneOffset

data class ImportedTransactionRow(
    val externalId: String?,
    val amountCents: Long,
    val direction: TransactionDirection,
    val occurredAtEpochMs: Long,
    val zoneOffsetMinutes: Int,
    val counterpartyRaw: String,
    val payloadHash: String,
    val rawMetadata: String? = null,
    val accountIdentifier: String? = null,
)

data class OfxParseResult(
    val bankId: String?,
    val accountId: String?,
    val currency: String,
    val rows: List<ImportedTransactionRow>,
    val skippedRows: Int,
)

/**
 * Offline parser for Brazilian `.ofx` bank statements (SGML v1 and XML v2).
 * Uses exact [BigDecimal] -> [Long] cents conversion (zero Float/Double).
 */
object OfxParser {
    private val STMTTRN_BLOCK_REGEX = Regex("<STMTTRN>(.*?)(?:</STMTTRN>|(?=<STMTTRN>)|(?=</BANKTRANLIST>))", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val DTPOSTED_REGEX = Regex("^(\\d{4})(\\d{2})(\\d{2})(?:(\\d{2})(\\d{2})(\\d{2})?)?(?:\\[([+-]?\\d+(?:\\.\\d+)?):?[^]]*])?")
    private val CHARSET_HEADER_REGEX = Regex("^CHARSET:\\s*(\\S+)", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val ENCODING_HEADER_REGEX = Regex("^ENCODING:\\s*(\\S+)", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

    fun decodeBytes(bytes: ByteArray): String {
        val preview = String(bytes.copyOfRange(0, minOf(bytes.size, 512)), StandardCharsets.ISO_8859_1)
        val charset = detectCharset(preview)
        return String(bytes, charset)
    }

    private fun detectCharset(headerPreview: String): Charset {
        val charsetToken = CHARSET_HEADER_REGEX.find(headerPreview)?.groupValues?.get(1)?.uppercase()
        val encodingToken = ENCODING_HEADER_REGEX.find(headerPreview)?.groupValues?.get(1)?.uppercase()
        return when {
            charsetToken == "1252" || charsetToken == "WINDOWS-1252" -> Charset.forName("windows-1252")
            charsetToken == "8859-1" || charsetToken == "ISO-8859-1" -> StandardCharsets.ISO_8859_1
            encodingToken == "USASCII" -> StandardCharsets.ISO_8859_1
            else -> StandardCharsets.UTF_8
        }
    }

    fun parse(content: String, defaultZoneOffsetMinutes: Int = -180, checkCancellation: () -> Unit = {}): OfxParseResult {
        require(content.length <= ImportLimits.MAX_BYTES) { ImportLimits.DESCRIPTION }
        val bankId = extractTag(content, "BANKID")
        val accountId = extractTag(content, "ACCTID")
        val currency = extractTag(content, "CURDEF") ?: "BRL"

        val rows = mutableListOf<ImportedTransactionRow>()
        var skipped = 0

        var recordCount = 0
        STMTTRN_BLOCK_REGEX.findAll(content).forEach { blockMatch ->
            checkCancellation()
            require(++recordCount <= ImportLimits.MAX_RECORDS) { ImportLimits.DESCRIPTION }
            val block = blockMatch.groupValues[1]
            val trnType = extractTag(block, "TRNTYPE").orEmpty().uppercase()
            val dtPostedRaw = extractTag(block, "DTPOSTED")
            val trnAmtRaw = extractTag(block, "TRNAMT")
            val fitId = extractTag(block, "FITID")?.takeIf { it.isNotBlank() }
            val name = extractTag(block, "NAME")
            val memo = extractTag(block, "MEMO")

            val signedCents = trnAmtRaw?.let(::parseOfxAmountCents)
            val parsedDate = dtPostedRaw?.let { parseOfxDate(it, defaultZoneOffsetMinutes) }
            if (signedCents == null || signedCents == 0L || signedCents == Long.MIN_VALUE || parsedDate == null) {
                skipped++
                return@forEach
            }

            val description = listOfNotNull(name, memo)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString(" - ")
                .ifBlank { trnType.ifBlank { "Lançamento OFX" } }

            val direction = when {
                trnType == "XFER" && PtBrNormalizer.stripAccents(description).lowercase().contains("entre minhas contas") ->
                    TransactionDirection.TRANSFER
                signedCents < 0L -> TransactionDirection.EXPENSE
                else -> TransactionDirection.INCOME
            }
            val absCents = kotlin.math.abs(signedCents)
            val hash = CidoRepository.sha256Hex(
                "OFX|${bankId.orEmpty()}|${accountId.orEmpty()}|${fitId.orEmpty()}|" +
                    "${parsedDate.first}|$signedCents|$description",
            )

            rows.add(
                ImportedTransactionRow(
                    externalId = fitId,
                    amountCents = absCents,
                    direction = direction,
                    occurredAtEpochMs = parsedDate.first,
                    zoneOffsetMinutes = parsedDate.second,
                    counterpartyRaw = description,
                    payloadHash = hash,
                    rawMetadata = trnType.takeIf { it.isNotEmpty() },
                ),
            )
        }

        return OfxParseResult(
            bankId = bankId,
            accountId = accountId,
            currency = currency,
            rows = rows,
            skippedRows = skipped,
        )
    }

    private fun extractTag(block: String, tag: String): String? {
        val regex = Regex("<$tag>\\s*([^<\\r\\n]+)", RegexOption.IGNORE_CASE)
        return regex.find(block)?.groupValues?.get(1)?.trim()
    }

    private fun parseOfxAmountCents(raw: String): Long? {
        val cleaned = raw.trim().replace(" ", "")
        if (cleaned.isEmpty()) return null
        val normalized = if (cleaned.contains(',') && !cleaned.contains('.')) {
            cleaned.replace(',', '.')
        } else {
            cleaned.replace(",", "")
        }
        val decimal = normalized.toBigDecimalOrNull() ?: return null
        return runCatching {
            decimal.multiply(BigDecimal.valueOf(100L))
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact()
        }.getOrNull()
    }

    private fun parseOfxDate(raw: String, defaultZoneOffsetMinutes: Int): Pair<Long, Int>? {
        val match = DTPOSTED_REGEX.find(raw.trim()) ?: return null
        val year = match.groupValues[1].toInt()
        val month = match.groupValues[2].toInt()
        val day = match.groupValues[3].toInt()
        val hour = match.groupValues[4].ifEmpty { "12" }.toInt()
        val minute = match.groupValues[5].ifEmpty { "0" }.toInt()
        val second = match.groupValues[6].ifEmpty { "0" }.toInt()
        val offsetToken = match.groupValues[7]
        val offsetMinutes = if (offsetToken.isNotEmpty()) {
            val hours = offsetToken.toBigDecimalOrNull()
                ?.multiply(BigDecimal.valueOf(60L))
                ?.setScale(0, RoundingMode.HALF_UP)
                ?.toInt()
            hours ?: defaultZoneOffsetMinutes
        } else {
            defaultZoneOffsetMinutes
        }
        return runCatching {
            val zone = ZoneOffset.ofTotalSeconds(offsetMinutes * 60)
            val epochMs = LocalDateTime.of(year, month, day, hour, minute, second)
                .toInstant(zone)
                .toEpochMilli()
            epochMs to offsetMinutes
        }.getOrNull()
    }
}
