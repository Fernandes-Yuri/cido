package br.com.jotta.core.data.importing

import br.com.jotta.core.domain.model.TransactionDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatementParsersTest {
    @Test
    fun `OfxParser handles SGML v1 statement with debit credit and internal transfer`() {
        val sample = """
            OFXHEADER:100
            DATA:OFXSGML
            VERSION:102
            CHARSET:1252
            <OFX>
            <BANKMSGSRSV1><STMTTRNRS><STMTRS>
            <CURDEF>BRL
            <BANKACCTFROM><BANKID>0260<ACCTID>000001-9</BANKACCTFROM>
            <BANKTRANLIST>
            <STMTTRN>
            <TRNTYPE>DEBIT
            <DTPOSTED>20261205103000[-3:BRT]
            <TRNAMT>-142.85
            <FITID>SYNTH-001
            <MEMO>SUPERMERCADO EXEMPLO
            </STMTTRN>
            <STMTTRN>
            <TRNTYPE>CREDIT
            <DTPOSTED>20261210080000[-3:BRT]
            <TRNAMT>4500.00
            <FITID>SYNTH-002
            <MEMO>SALARIO EMPRESA TESTE
            </STMTTRN>
            <STMTTRN>
            <TRNTYPE>XFER
            <DTPOSTED>20261212150000[-3:BRT]
            <TRNAMT>-500.00
            <FITID>SYNTH-003
            <MEMO>Transferencia entre minhas contas
            </STMTTRN>
            </BANKTRANLIST>
            </STMTRS></STMTTRNRS></BANKMSGSRSV1>
            </OFX>
        """.trimIndent()

        val result = OfxParser.parse(sample)
        assertEquals("0260", result.bankId)
        assertEquals("000001-9", result.accountId)
        assertEquals("BRL", result.currency)
        assertEquals(0, result.skippedRows)
        assertEquals(3, result.rows.size)

        assertEquals("SYNTH-001", result.rows[0].externalId)
        assertEquals(14_285L, result.rows[0].amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.rows[0].direction)

        assertEquals(450_000L, result.rows[1].amountCents)
        assertEquals(TransactionDirection.INCOME, result.rows[1].direction)

        assertEquals(50_000L, result.rows[2].amountCents)
        assertEquals(TransactionDirection.TRANSFER, result.rows[2].direction)
    }

    @Test
    fun `OfxParser handles XML v2 closing tags and skips invalid rows`() {
        val sample = """
            <OFX>
              <BANKTRANLIST>
                <STMTTRN>
                  <TRNTYPE>DEBIT</TRNTYPE>
                  <DTPOSTED>20261221</DTPOSTED>
                  <TRNAMT>-19.99</TRNAMT>
                  <FITID>XML-1</FITID>
                  <NAME>Cafe Central</NAME>
                </STMTTRN>
                <STMTTRN>
                  <TRNTYPE>DEBIT</TRNTYPE>
                  <DTPOSTED>INVALID</DTPOSTED>
                  <TRNAMT>-5.00</TRNAMT>
                </STMTTRN>
              </BANKTRANLIST>
            </OFX>
        """.trimIndent()

        val result = OfxParser.parse(sample)
        assertEquals(1, result.rows.size)
        assertEquals(1, result.skippedRows)
        assertEquals("XML-1", result.rows.first().externalId)
        assertEquals(1_999L, result.rows.first().amountCents)
        assertEquals("Cafe Central", result.rows.first().counterpartyRaw)
    }

    @Test
    fun `CsvParser handles Brazilian semicolon delimiter quoted fields and stable hashes`() {
        val csv = """
            Data;Descricao;Valor;Tipo
            05/12/2026;"Padaria Exemplo; Centro";-24,50;Debito
            10/12/2026;"Reembolso Teste";120,00;Credito
            15/12/2026;"Compra ""Clube"" Mercado";-1.234,56;Debito
        """.trimIndent()
        val mapping = CsvImportMapping(
            dateColumn = 0,
            descriptionColumn = 1,
            amountColumn = 2,
            directionColumn = 3,
            delimiter = ';',
            decimalSeparator = ',',
            dateFormat = "dd/MM/yyyy",
        )

        val result = CsvParser.parse(csv, mapping)
        assertEquals(listOf("Data", "Descricao", "Valor", "Tipo"), result.headers)
        assertEquals(3, result.rows.size)
        assertEquals(0, result.skippedRows)

        assertEquals(2_450L, result.rows[0].amountCents)
        assertEquals("Padaria Exemplo; Centro", result.rows[0].counterpartyRaw)
        assertEquals(TransactionDirection.EXPENSE, result.rows[0].direction)

        assertEquals(12_000L, result.rows[1].amountCents)
        assertEquals(TransactionDirection.INCOME, result.rows[1].direction)

        assertEquals(123_456L, result.rows[2].amountCents)
        assertEquals("Compra \"Clube\" Mercado", result.rows[2].counterpartyRaw)

        // Hash remains identical even when row shifts position in a re-export.
        val shifted = """
            Data;Descricao;Valor;Tipo
            01/12/2026;"Extra";-1,00;Debito
            05/12/2026;"Padaria Exemplo; Centro";-24,50;Debito
        """.trimIndent()
        val shiftedResult = CsvParser.parse(shifted, mapping)
        assertEquals(result.rows[0].payloadHash, shiftedResult.rows[1].payloadHash)
        assertNotEquals(shiftedResult.rows[0].payloadHash, shiftedResult.rows[1].payloadHash)
    }

    @Test
    fun `CsvParser supports US comma delimiter ISO dates and dot decimals`() {
        val csv = """
            date,amount,memo,id
            2026-12-20,-55.40,Streaming Service,CSV-10
        """.trimIndent()
        val result = CsvParser.parse(
            csv,
            CsvImportMapping(
                dateColumn = 0,
                amountColumn = 1,
                descriptionColumn = 2,
                externalIdColumn = 3,
                delimiter = ',',
                decimalSeparator = '.',
                dateFormat = "yyyy-MM-dd",
            ),
        )
        assertEquals(1, result.rows.size)
        assertEquals("CSV-10", result.rows.first().externalId)
        assertEquals(5_540L, result.rows.first().amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.rows.first().direction)
        assertTrue(result.rows.first().payloadHash.length == 64)
    }

    @Test
    fun `CsvParser extracts optional account identifier column and inspects delimiter`() {
        val csvWithAccount = """
            Data;Descricao;Valor;Tipo;Conta
            12/12/2026;"Mercado Teste";-89,90;Debito;1234
        """.trimIndent()
        val inspection = CsvParser.inspect(csvWithAccount)
        assertEquals(';', inspection.delimiter)
        assertEquals(listOf("Data", "Descricao", "Valor", "Tipo", "Conta"), inspection.headers)
        assertEquals(1, inspection.totalLines)

        val parsed = CsvParser.parse(
            csvWithAccount,
            CsvImportMapping(
                dateColumn = 0,
                descriptionColumn = 1,
                amountColumn = 2,
                directionColumn = 3,
                accountIdentifierColumn = 4,
            ),
        )
        assertEquals("1234", parsed.rows.first().accountIdentifier)

        val csvWithoutAccount = """
            Data;Descricao;Valor
            12/12/2026;"Padaria";-10,00
        """.trimIndent()
        val parsedNoAcc = CsvParser.parse(
            csvWithoutAccount,
            CsvImportMapping(dateColumn = 0, descriptionColumn = 1, amountColumn = 2),
        )
        assertEquals(null, parsedNoAcc.rows.first().accountIdentifier)
    }
}
