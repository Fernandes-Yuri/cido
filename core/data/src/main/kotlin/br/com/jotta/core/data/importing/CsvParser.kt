package br.com.jotta.core.data.importing

import br.com.jotta.core.data.repository.JotaRepository
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.normalize.PtBrNormalizer
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class CsvImportMapping(
    val dateColumn: Int,
    val amountColumn: Int,
    val descriptionColumn: Int,
    val directionColumn: Int? = null,
    val externalIdColumn: Int? = null,
    val accountIdentifierColumn: Int? = null,
    val delimiter: Char = ';',
    val decimalSeparator: Char = ',',
    val dateFormat: String = "dd/MM/yyyy",
    val hasHeader: Boolean = true,
    val skipRows: Int = 0,
)

data class CsvInspection(
    val delimiter: Char,
    val headers: List<String>,
    val sampleRows: List<List<String>>,
    val totalLines: Int,
)

data class CsvParseResult(
    val headers: List<String>,
    val rows: List<ImportedTransactionRow>,
    val skippedRows: Int,
)

/**
 * Offline RFC-4180-compatible CSV bank statement parser driven by [CsvImportMapping].
 * Zero floating-point arithmetic is used for monetary amounts.
 */
object CsvParser {
    fun inspect(content: String): CsvInspection {
        val lines = content
            .removePrefix("\uFEFF")
            .split(Regex("\\r?\\n"))
            .filter { it.isNotBlank() }
        if (lines.isEmpty()) {
            return CsvInspection(delimiter = ';', headers = emptyList(), sampleRows = emptyList(), totalLines = 0)
        }
        val first = lines.first()
        val delimiter = if (first.count { it == ';' } >= first.count { it == ',' }) ';' else ','
        val headers = splitCsvLine(first, delimiter).map { it.trim() }
        val samples = lines.drop(1).take(3).map { line -> splitCsvLine(line, delimiter).map { it.trim() } }
        return CsvInspection(
            delimiter = delimiter,
            headers = headers,
            sampleRows = samples,
            totalLines = (lines.size - 1).coerceAtLeast(0),
        )
    }

    fun parse(
        content: String,
        mapping: CsvImportMapping,
        defaultZoneOffsetMinutes: Int = -180,
    ): CsvParseResult {
        val rawLines = content
            .removePrefix("\uFEFF")
            .split(Regex("\\r?\\n"))
            .drop(mapping.skipRows)
            .filter { it.isNotBlank() }

        if (rawLines.isEmpty()) {
            return CsvParseResult(headers = emptyList(), rows = emptyList(), skippedRows = 0)
        }

        val headers = if (mapping.hasHeader) {
            splitCsvLine(rawLines.first(), mapping.delimiter)
        } else {
            emptyList()
        }
        val dataLines = if (mapping.hasHeader) rawLines.drop(1) else rawLines
        val dateFormatter = DateTimeFormatter.ofPattern(mapping.dateFormat)
        val zoneOffset = ZoneOffset.ofTotalSeconds(defaultZoneOffsetMinutes * 60)

        val rows = mutableListOf<ImportedTransactionRow>()
        var skipped = 0

        for (line in dataLines) {
            val cols = splitCsvLine(line, mapping.delimiter)
            val dateRaw = cols.getOrNull(mapping.dateColumn)?.trim()
            val amountRaw = cols.getOrNull(mapping.amountColumn)?.trim()
            val descRaw = cols.getOrNull(mapping.descriptionColumn)?.trim().orEmpty()
            val directionRaw = mapping.directionColumn?.let { cols.getOrNull(it)?.trim() }
            val externalId = mapping.externalIdColumn?.let { cols.getOrNull(it)?.trim()?.takeIf(String::isNotEmpty) }
            val accountIdentifier = mapping.accountIdentifierColumn?.let {
                cols.getOrNull(it)?.trim()?.takeIf(String::isNotEmpty)
            }

            val epochMs = dateRaw?.let { parseDate(it, dateFormatter, zoneOffset, defaultZoneOffsetMinutes) }
            val signedCents = amountRaw?.let { parseAmountCents(it, mapping.decimalSeparator) }

            if (epochMs == null || signedCents == null || signedCents == 0L) {
                skipped++
                continue
            }

            val direction = resolveDirection(signedCents, directionRaw)
            val absCents = kotlin.math.abs(signedCents)
            val description = descRaw.ifBlank { "Lançamento CSV" }
            val hash = JotaRepository.sha256Hex(
                "CSV|${externalId.orEmpty()}|$epochMs|$signedCents|$description",
            )

            rows.add(
                ImportedTransactionRow(
                    externalId = externalId,
                    amountCents = absCents,
                    direction = direction,
                    occurredAtEpochMs = epochMs,
                    zoneOffsetMinutes = defaultZoneOffsetMinutes,
                    counterpartyRaw = description,
                    payloadHash = hash,
                    accountIdentifier = accountIdentifier,
                ),
            )
        }

        return CsvParseResult(
            headers = headers,
            rows = rows,
            skippedRows = skipped,
        )
    }

    internal fun splitCsvLine(line: String, delimiter: Char): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
                    current.append('"')
                    i++
                }
                ch == '"' -> inQuotes = !inQuotes
                ch == delimiter && !inQuotes -> {
                    result.add(current.toString())
                    current.clear()
                }
                else -> current.append(ch)
            }
            i++
        }
        result.add(current.toString())
        return result
    }

    private fun parseDate(
        raw: String,
        formatter: DateTimeFormatter,
        zoneOffset: ZoneOffset,
        defaultZoneOffsetMinutes: Int,
    ): Long? {
        runCatching {
            LocalDateTime.parse(raw, formatter).toInstant(zoneOffset).toEpochMilli()
        }.getOrNull()?.let { return it }

        runCatching {
            LocalDate.parse(raw, formatter).atTime(12, 0).toInstant(zoneOffset).toEpochMilli()
        }.getOrNull()?.let { return it }

        return PtBrNormalizer.parseDatePtBr(raw, defaultZoneOffsetMinutes)?.epochMs
    }

    private fun parseAmountCents(raw: String, decimalSeparator: Char): Long? {
        val cleaned = raw
            .replace("R$", "", ignoreCase = true)
            .replace('\u00A0', ' ')
            .replace("−", "-")
            .trim()
        if (cleaned.isEmpty()) return null

        val normalized = if (decimalSeparator == ',') {
            cleaned.replace(".", "").replace(',', '.')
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

    private fun resolveDirection(signedCents: Long, directionRaw: String?): TransactionDirection {
        if (!directionRaw.isNullOrBlank()) {
            val norm = PtBrNormalizer.stripAccents(directionRaw).lowercase()
            return when {
                norm.contains("transf") -> TransactionDirection.TRANSFER
                norm == "c" || norm.contains("cred") || norm.contains("entrada") || norm.contains("receb") ->
                    TransactionDirection.INCOME
                norm == "d" || norm.contains("deb") || norm.contains("saida") || norm.contains("desp") ->
                    TransactionDirection.EXPENSE
                else -> if (signedCents < 0L) TransactionDirection.EXPENSE else TransactionDirection.INCOME
            }
        }
        return if (signedCents < 0L) TransactionDirection.EXPENSE else TransactionDirection.INCOME
    }
}
