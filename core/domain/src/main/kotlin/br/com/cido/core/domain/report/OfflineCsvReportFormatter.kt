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

    /**
     * Semantic fiscal dossier CSV (`;` delimiter, UTF-8, PT-BR dates/amounts) matching
     * [TaxDossierData] rendered in the Accountant PDF Dossier.
     */
    fun formatTaxDossier(dossier: TaxDossierData, includeBom: Boolean = true): String = buildString {
        if (includeBom) append('\uFEFF')
        appendLine("Ano_Calendario;Exercicio;Data;Natureza_Fiscal;Prestador;CPF_CNPJ_Prestador;Status_Documento;Beneficiario;Valor_Registrado_BRL;Categoria;Conta;Notas")
        for (item in dossier.items) {
            val amountStr = PtBrNormalizer.formatMoneyCents(item.amountCents, includeSymbol = false)
                .replace(".", "")
            val docValue = item.providerTaxIdFormatted.orEmpty()
            val docStatus = if (item.isMissingDocument) TaxDossierBuilder.MISSING_DOC_LABEL else "DOCUMENTO INFORMADO"
            appendLine(
                listOf(
                    dossier.calendarYear.toString(),
                    dossier.exerciseYear.toString(),
                    item.datePtBr,
                    escapeSafe(item.kind.labelPtBr),
                    escapeSafe(item.providerName),
                    escapeSafe(docValue),
                    escapeSafe(docStatus),
                    escapeSafe(item.beneficiaryName),
                    amountStr,
                    escapeSafe(item.categoryName),
                    escapeSafe(item.accountName),
                    escapeSafe(item.notes.orEmpty()),
                ).joinToString(";"),
            )
        }
        appendLine()
        appendLine("Resumo_Natureza;Qtd;Total_Registrado_BRL;Dedutivel_Estimado_BRL;Limite_Legal;Docs_Pendentes")
        for (summary in dossier.kindSummaries) {
            appendLine(
                listOf(
                    escapeSafe(summary.kind.labelPtBr),
                    summary.expenseCount.toString(),
                    PtBrNormalizer.formatMoneyCents(summary.registeredTotalCents, includeSymbol = false).replace(".", ""),
                    PtBrNormalizer.formatMoneyCents(summary.estimatedDeductibleCents, includeSymbol = false).replace(".", ""),
                    escapeSafe(summary.legalLimitLabelPtBr),
                    summary.missingDocumentCount.toString(),
                ).joinToString(";"),
            )
        }
        appendLine(
            listOf(
                "TOTAL_GERAL",
                dossier.items.size.toString(),
                PtBrNormalizer.formatMoneyCents(dossier.totalRegisteredCents, includeSymbol = false).replace(".", ""),
                PtBrNormalizer.formatMoneyCents(dossier.totalEstimatedDeductibleCents, includeSymbol = false).replace(".", ""),
                escapeSafe("Excedente não dedutível: ${PtBrNormalizer.formatMoneyCents(dossier.nonDeductibleExcessCents)}"),
                dossier.missingDocumentCount.toString(),
            ).joinToString(";"),
        )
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
