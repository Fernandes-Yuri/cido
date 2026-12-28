package br.com.cido.core.data.importing

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class BoundedStatementInputTest {
    private val csv = "Data;Descrição;Valor\n01/12/2026;Café sintético;-12,34"
    private val mapping = CsvImportMapping(0, 2, 1)

    @Test
    fun utf8BomUtf16AndWindows1252PreserveAccentsAndExposeEncoding() {
        val inputs = listOf(
            (byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + csv.toByteArray()) to "UTF-8",
            (byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + csv.toByteArray(Charsets.UTF_16LE)) to "UTF-16LE",
            csv.toByteArray(Charset.forName("windows-1252")) to "windows-1252",
        )
        inputs.forEach { (bytes, encoding) ->
            val read = BoundedImportReader.read(ByteArrayInputStream(bytes), false)
            assertEquals(encoding, read.encoding)
            assertEquals("Café sintético", CsvParser.parse(read.content, mapping).rows.single().counterpartyRaw)
        }
    }

    @Test
    fun bankPreambleIsDetectedBeforeConfiguringColumns() {
        val source = "Extrato sintético\nPeríodo de teste\n" + csv
        val inspection = CsvParser.inspect(source)
        assertEquals(2, inspection.suggestedSkipRows)
        assertEquals(listOf("Data", "Descrição", "Valor"), inspection.headers)
        assertEquals(1, CsvParser.parse(source, mapping.copy(skipRows = inspection.suggestedSkipRows)).rows.size)
    }

    @Test
    fun untrustedStreamCannotExceedByteLimitEvenWithoutReportedSize() {
        val input = object : InputStream() {
            var remaining = ImportLimits.MAX_BYTES + 1
            override fun read(): Int = if (remaining-- > 0) 'x'.code else -1
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                if (remaining <= 0) return -1
                val count = minOf(length, remaining)
                bytes.fill('x'.code.toByte(), offset, offset + count)
                remaining -= count
                return count
            }
        }
        assertThrows(IllegalArgumentException::class.java) { BoundedImportReader.read(input, false) }
    }

    @Test
    fun binaryEmptyAndInvalidOfxInputsAreRejectedBeforeParsing() {
        for ((bytes, ofx) in listOf(byteArrayOf(0, 1, 2) to false, byteArrayOf() to false,
                "not an OFX statement".toByteArray() to true)) {
            assertThrows(IllegalArgumentException::class.java) { BoundedImportReader.read(ByteArrayInputStream(bytes), ofx) }
        }
    }

    @Test
    fun quotedMultilineDescriptionIsOneRecordAndUnterminatedQuotesAreActionable() {
        val parsed = CsvParser.parse("Data;Descrição;Valor\n01/12/2026;\"Café\nCentro\";-12,34", mapping)
        assertEquals(1, parsed.rows.size)
        assertEquals("Café\nCentro", parsed.rows.single().counterpartyRaw)
        assertThrows(IllegalArgumentException::class.java) { CsvParser.inspect("Data;Descrição;Valor\n01/12/2026;\"Broken;-12,34") }
    }

    @Test
    fun longRecordsAndTooManyTransactionsAreBounded() {
        val longRecord = "Data;Descrição;Valor\n01/12/2026;" + "x".repeat(ImportLimits.MAX_CSV_RECORD_CHARS) + ";-1,00"
        assertThrows(IllegalArgumentException::class.java) { CsvParser.parse(longRecord, mapping) }
        val excessive = "Data;Descrição;Valor\n" + "01/12/2026;Synthetic;-1,00\n".repeat(ImportLimits.MAX_RECORDS + 1)
        assertThrows(IllegalArgumentException::class.java) { CsvParser.parse(excessive, mapping) }
    }

    @Test
    fun minimumSignedLongCannotOverflowIntoANegativeExpense() {
        val parsed = CsvParser.parse("Data;Descrição;Valor\n01/12/2026;Synthetic;-92233720368547758,08", mapping)
        assertTrue(parsed.rows.isEmpty())
        assertEquals(1, parsed.skippedRows)
    }

    @Test
    fun parsingChecksCancellationWithoutPublishingPartialResults() {
        var checks = 0
        assertThrows(CancellationException::class.java) {
            CsvParser.parse("Data;Descrição;Valor\n" + "01/12/2026;Synthetic;-1,00\n".repeat(1000), mapping,
                checkCancellation = { if (++checks == 10) throw CancellationException("Synthetic cancellation") })
        }
        assertEquals(10, checks)
    }
}
