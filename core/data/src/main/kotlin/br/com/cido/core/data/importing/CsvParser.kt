package br.com.cido.core.data.importing

import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.normalize.PtBrNormalizer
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
    val suggestedSkipRows: Int = 0,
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
    fun inspect(content: String, checkCancellation: () -> Unit = {}): CsvInspection {
        val lines = records(content, checkCancellation).filter { it.isNotBlank() }
        if (lines.isEmpty()) {
            return CsvInspection(delimiter = ';', headers = emptyList(), sampleRows = emptyList(), totalLines = 0)
        }
        val candidate = lines.take(101).mapIndexedNotNull { index, line ->
            checkCancellation()
            val semicolon = splitCsvLine(line, ';')
            val comma = splitCsvLine(line, ',')
            val delimiter = if (semicolon.size >= comma.size) ';' else ','
            val columns = if (delimiter == ';') semicolon else comma
            if (columns.size >= 3) Triple(index, delimiter, columns) else null
        }.firstOrNull()
        val skip = candidate?.first ?: 0
        val delimiter = candidate?.second ?: ';'
        val headers = (candidate?.third ?: splitCsvLine(lines.first(), delimiter)).map { it.trim() }
        val samples = lines.drop(skip + 1).take(3).map { line -> splitCsvLine(line, delimiter).map { it.trim() } }
        return CsvInspection(
            delimiter = delimiter,
            headers = headers,
            sampleRows = samples,
            totalLines = (lines.size - skip - 1).coerceAtLeast(0),
            suggestedSkipRows = skip,
        )
    }

    fun parse(
        content: String,
        mapping: CsvImportMapping,
        defaultZoneOffsetMinutes: Int = -180,
        checkCancellation: () -> Unit = {},
    ): CsvParseResult {
        require(mapping.skipRows in 0..100) { "Informe entre 0 e 100 linhas iniciais para ignorar." }
        val rawLines = records(content, checkCancellation).drop(mapping.skipRows).filter { it.isNotBlank() }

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

        require(dataLines.size <= ImportLimits.MAX_RECORDS) { ImportLimits.DESCRIPTION }
        for (line in dataLines) {
            checkCancellation()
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

            if (epochMs == null || signedCents == null || signedCents == 0L || signedCents == Long.MIN_VALUE) {
                skipped++
                continue
            }

            val direction = resolveDirection(signedCents, directionRaw)
            val absCents = kotlin.math.abs(signedCents)
            val description = descRaw.ifBlank { "Lançamento CSV" }
            val hash = CidoRepository.sha256Hex(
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

    /** RFC-4180 records may include quoted newlines; bound records before allocating columns. */
    internal fun records(content: String, checkCancellation: () -> Unit = {}): List<String> {
        require(content.length <= ImportLimits.MAX_BYTES) { ImportLimits.DESCRIPTION }
        val input = content.removePrefix("\uFEFF")
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var quoted = false
        var index = 0
        while (index < input.length) {
            if (index % 1024 == 0) checkCancellation()
            val char = input[index]
            if (char == '"') {
                current.append(char)
                if (quoted && index + 1 < input.length && input[index + 1] == '"') {
                    current.append('"'); index++
                } else quoted = !quoted
            } else if ((char == '\n' || char == '\r') && !quoted) {
                if (current.isNotBlank()) result.add(current.toString())
                current.clear()
                if (char == '\r' && index + 1 < input.length && input[index + 1] == '\n') index++
                require(result.size <= ImportLimits.MAX_RECORDS + 101) { ImportLimits.DESCRIPTION }
            } else current.append(char)
            require(current.length <= ImportLimits.MAX_CSV_RECORD_CHARS) { "Uma linha CSV excede 64 mil caracteres. Exporte um arquivo menor." }
            index++
        }
        require(!quoted) { "CSV com aspas sem fechamento. Exporte novamente o arquivo ou corrija as aspas." }
        if (current.isNotBlank()) result.add(current.toString())
        require(result.size <= ImportLimits.MAX_RECORDS + 101) { ImportLimits.DESCRIPTION }
        return result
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
        require(!inQuotes) { "CSV com aspas sem fechamento." }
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
