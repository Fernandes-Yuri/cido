package br.com.cido.core.domain.report

import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.normalize.PtBrNormalizer
import java.time.Instant
import java.time.ZoneOffset

/**
 * Pure Kotlin CSV report formatter (`;` delimiter, UTF-8, PT-BR dates/amounts).
 *
 * Sanitizes free-text cells against CSV formula injection (prefixing values starting with
 * `=`, `+`, `-`, `@`, `\t`, or `\r` with a single quote `'`).
 */
object OfflineCsvReportFormatter {
    private val FORMULA_PREFIX_CHARS = setOf('=', '+', '-', '@', '\t', '\r')

    fun format(report: FinancialReportData, includeBom: Boolean = true): String = buildString {
        if (includeBom) append('\uFEFF')
        appendLine("Data;Tipo;Valor_BRL;Estabelecimento;Categoria;Subcategoria;Conta;Notas;Dedutivel_IRPF;CPF_CNPJ_Prestador;Beneficiario")
        for (tx in report.transactions) {
            val date = formatDatePtBr(tx.occurredAtEpochMs, tx.zoneOffsetMinutes)
            val kind = when (tx.direction) {
                TransactionDirection.INCOME -> "Receita"
                TransactionDirection.EXPENSE -> "Despesa"
                TransactionDirection.TRANSFER -> "Transferência"
            }
            val signedCents = if (tx.direction == TransactionDirection.EXPENSE) -tx.amountCents else tx.amountCents
            val amountStr = PtBrNormalizer.formatMoneyCents(signedCents, includeSymbol = false)
                .replace(".", "")
                .replace("−", "-")
            appendLine(
                listOf(
                    date,
                    kind,
                    amountStr,
                    escapeSafe(tx.counterpartyRaw),
                    escapeSafe(tx.categoryName),
                    escapeSafe(tx.subcategoryName.orEmpty()),
                    escapeSafe(tx.accountName),
                    escapeSafe(tx.notes.orEmpty()),
                    escapeSafe(tx.taxDeductibleKind.orEmpty()),
                    escapeSafe(tx.providerTaxId.orEmpty()),
                    escapeSafe(tx.taxBeneficiaryName.orEmpty()),
                ).joinToString(";"),
            )
        }
    }

    fun formatDatePtBr(epochMs: Long, zoneOffsetMinutes: Int = -180): String {
        val date = Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.ofTotalSeconds(zoneOffsetMinutes * 60)).toLocalDate()
        return "${date.dayOfMonth.toString().padStart(2, '0')}/${date.monthValue.toString().padStart(2, '0')}/${date.year}"
    }

    internal fun sanitizeFormulaInjection(value: String): String {
        if (value.isEmpty()) return value
        return if (value.first() in FORMULA_PREFIX_CHARS) "'$value" else value
    }

    internal fun escapeSafe(raw: String): String {
        val cleaned = raw.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        val sanitized = sanitizeFormulaInjection(cleaned)
        return if (sanitized.contains(';') || sanitized.contains('"')) {
            "\"${sanitized.replace("\"", "\"\"")}\""
        } else {
            sanitized
        }
    }
}
