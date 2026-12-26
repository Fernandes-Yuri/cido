package br.com.cido.reporting

import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.report.FinancialReportData
import br.com.cido.core.domain.report.OfflineCsvReportFormatter
import br.com.cido.core.domain.report.ReportPeriod
import br.com.cido.core.domain.report.TaxDossierBuilder
import br.com.cido.core.domain.report.TaxDossierData
import java.io.OutputStream

/**
 * Native A4 (`595 x 842` pts) offline PDF report generator using Android's [PdfDocument].
 * Zero third-party libraries and zero network calls.
 *
 * Provides dedicated layouts for both standard financial reports ([render]) and the
 * Accountant Fiscal Dossier ([renderTaxDossier]).
 */
object OfflinePdfReportRenderer {
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 36f
    private const val CONTENT_WIDTH = PAGE_WIDTH - (MARGIN * 2f)
    private const val FOOTER_Y = 816f
    private const val CONTENT_BOTTOM = 792f

    fun render(report: FinancialReportData, outputStream: OutputStream) {
        val doc = PdfDocument()
        try {
            val writer = PdfPageWriter(doc, "Cido · ${report.period.labelPtBr}")
            writer.drawTitle("Relatório Financeiro — ${report.period.labelPtBr}")
            writer.drawSubtitle("Gerado em ${OfflineCsvReportFormatter.formatDatePtBr(report.generatedAtEpochMs)} · 100% offline no aparelho")
            writer.advance(14f)

            writer.drawSectionHeading("Resumo do período")
            writer.drawKeyValueRow("Receitas", PtBrNormalizer.formatMoneyCents(report.totalIncomeCents), Color.rgb(27, 127, 75))
            writer.drawKeyValueRow("Despesas", PtBrNormalizer.formatMoneyCents(report.totalExpenseCents), Color.rgb(184, 59, 59))
            writer.drawKeyValueRow("Saldo líquido", PtBrNormalizer.formatMoneyCents(report.netBalanceCents), Color.rgb(17, 22, 29))
            writer.drawKeyValueRow("Transferências", PtBrNormalizer.formatMoneyCents(report.totalTransferCents), Color.rgb(82, 96, 113))
            if (report.totalIncomeCents > 0L) {
                val savingsWhole = report.savingsRateBps / 100L
                val savingsTenths = kotlin.math.abs(report.savingsRateBps % 100L) / 10L
                writer.drawKeyValueRow("Taxa de poupança", "$savingsWhole,$savingsTenths%", Color.rgb(30, 58, 95))
            }
            writer.advance(10f)

            if (report.period is ReportPeriod.Annual) {
                writer.drawSectionHeading("Evolução mês a mês")
                report.monthlyBreakdown.forEach { m ->
                    val label = PtBrNormalizer.formatYearMonthPtBr(m.yearMonth.toString()).take(3) + "/" + m.yearMonth.year
                    val line = "Rec ${PtBrNormalizer.formatMoneyCents(m.incomeCents)}  |  Desp ${PtBrNormalizer.formatMoneyCents(m.expenseCents)}  |  Saldo ${PtBrNormalizer.formatMoneyCents(m.netCents)}"
                    writer.drawCompactRow(label, line)
                }
                writer.advance(10f)
            }

            if (report.categoryBreakdown.isNotEmpty()) {
                writer.drawSectionHeading("Despesas por categoria")
                report.categoryBreakdown.forEach { cat ->
                    val pctWhole = cat.shareBps / 100L
                    val pctTenths = (cat.shareBps % 100L) / 10L
                    writer.drawKeyValueRow(
                        "${cat.categoryName} ($pctWhole,$pctTenths% · ${cat.transactionCount}x)",
                        PtBrNormalizer.formatMoneyCents(cat.totalCents),
                        Color.rgb(17, 22, 29),
                    )
                }
                writer.advance(10f)
            }

            writer.drawSectionHeading("Lançamentos confirmados (${report.transactions.size})")
            if (report.transactions.isEmpty()) {
                writer.drawSubtitle("Nenhum lançamento confirmado neste período.")
            } else {
                report.transactions.forEach { tx ->
                    val date = OfflineCsvReportFormatter.formatDatePtBr(tx.occurredAtEpochMs, tx.zoneOffsetMinutes)
                    val sign = when (tx.direction) {
                        TransactionDirection.INCOME -> "+"
                        TransactionDirection.EXPENSE -> "−"
                        TransactionDirection.TRANSFER -> ""
                    }
                    val color = when (tx.direction) {
                        TransactionDirection.INCOME -> Color.rgb(27, 127, 75)
                        TransactionDirection.EXPENSE -> Color.rgb(184, 59, 59)
                        TransactionDirection.TRANSFER -> Color.rgb(45, 88, 127)
                    }
                    val left = "$date · ${tx.counterpartyRaw} (${tx.categoryName})"
                    writer.drawWrappedKeyValueRow(left, "$sign${PtBrNormalizer.formatMoneyCents(tx.amountCents)}", color)
                }
            }

            writer.finishCurrentPage()
            doc.writeTo(outputStream)
        } finally {
            doc.close()
        }
    }

    /**
     * Renders a dedicated Accountant Fiscal Dossier (`Dossiê do Contador`) A4 PDF with:
     * calendar year / exercise header, privacy warning, registered vs legal deductible totals,
     * breakdown by deduction nature and beneficiary, pending documents alert, and wrapped
     * line-by-line expense listing with CPF/CNPJ and beneficiary.
     */
    fun renderTaxDossier(dossier: TaxDossierData, outputStream: OutputStream) {
        val doc = PdfDocument()
        try {
            val header = "Cido · Dossiê Fiscal IRPF — Ano-calendário ${dossier.calendarYear} / Exercício ${dossier.exerciseYear}"
            val writer = PdfPageWriter(doc, header)

            writer.drawTitle("Dossiê Fiscal IRPF — ${dossier.calendarYear}")
            writer.drawSubtitle("Ano-calendário ${dossier.calendarYear} · Exercício ${dossier.exerciseYear} · ${dossier.legalReferencePtBr}")
            writer.drawSubtitle("Gerado em ${OfflineCsvReportFormatter.formatDatePtBr(dossier.generatedAtEpochMs)} · 100% offline no aparelho")
            writer.advance(8f)

            writer.drawNoticeBox(
                text = dossier.privacyNoticePtBr,
                bgColor = Color.rgb(245, 247, 250),
                borderColor = Color.rgb(180, 194, 212),
                textColor = Color.rgb(45, 62, 82),
            )
            writer.advance(8f)

            writer.drawSectionHeading("Resumo fiscal consolidado")
            writer.drawKeyValueRow(
                "Total anual registrado (${dossier.items.size} despesa(s))",
                PtBrNormalizer.formatMoneyCents(dossier.totalRegisteredCents),
                Color.rgb(17, 22, 29),
            )
            writer.drawKeyValueRow(
                "Total dedutível estimado (após limites legais)",
                PtBrNormalizer.formatMoneyCents(dossier.totalEstimatedDeductibleCents),
                Color.rgb(27, 127, 75),
            )
            if (dossier.nonDeductibleExcessCents > 0L) {
                writer.drawKeyValueRow(
                    "Excedente acima do limite legal",
                    PtBrNormalizer.formatMoneyCents(dossier.nonDeductibleExcessCents),
                    Color.rgb(184, 114, 24),
                )
            }
            if (dossier.taxableIncomeReferenceCents > 0L) {
                writer.drawKeyValueRow(
                    "Renda tributável de referência (limite PGBL 12%)",
                    PtBrNormalizer.formatMoneyCents(dossier.taxableIncomeReferenceCents),
                    Color.rgb(82, 96, 113),
                )
            }
            writer.drawKeyValueRow(
                "Despesas sem CPF/CNPJ válido informado",
                "${dossier.missingDocumentCount} (${PtBrNormalizer.formatMoneyCents(dossier.missingDocumentTotalCents)})",
                if (dossier.missingDocumentCount > 0) Color.rgb(184, 59, 59) else Color.rgb(27, 127, 75),
            )
            writer.advance(8f)

            writer.drawSectionHeading("Totais por natureza da dedução")
            dossier.kindSummaries.forEach { s ->
                val titleLine = "${s.kind.labelPtBr} · ${s.expenseCount}x · ${s.legalLimitLabelPtBr}"
                val valueLine = "Reg. ${PtBrNormalizer.formatMoneyCents(s.registeredTotalCents)} | Ded. ${PtBrNormalizer.formatMoneyCents(s.estimatedDeductibleCents)}"
                writer.drawTwoLineSummaryRow(
                    title = titleLine,
                    subtitle = if (s.missingDocumentCount > 0) "${s.missingDocumentCount} despesa(s) com documento pendente" else "Documentação informada",
                    rightValue = valueLine,
                    subtitleColor = if (s.missingDocumentCount > 0) Color.rgb(184, 59, 59) else Color.rgb(82, 96, 113),
                )
            }
            writer.advance(8f)

            if (dossier.beneficiarySummaries.isNotEmpty()) {
                writer.drawSectionHeading("Resumo por beneficiário")
                dossier.beneficiarySummaries.forEach { b ->
                    val eduNote = if (b.educationRegisteredCents > 0L) {
                        " · Educação reg. ${PtBrNormalizer.formatMoneyCents(b.educationRegisteredCents)} / ded. ${PtBrNormalizer.formatMoneyCents(b.educationDeductibleCents)}"
                    } else {
                        ""
                    }
                    writer.drawWrappedKeyValueRow(
                        "${b.beneficiaryName} (${b.expenseCount}x)$eduNote",
                        PtBrNormalizer.formatMoneyCents(b.totalRegisteredCents),
                        Color.rgb(17, 22, 29),
                    )
                }
                writer.advance(8f)
            }

            if (dossier.missingDocumentCount > 0) {
                writer.drawNoticeBox(
                    text = "Atenção: há ${dossier.missingDocumentCount} despesa(s) (${PtBrNormalizer.formatMoneyCents(dossier.missingDocumentTotalCents)}) sem CPF/CNPJ válido do prestador. Complete o documento antes da declaração oficial.",
                    bgColor = Color.rgb(254, 246, 238),
                    borderColor = Color.rgb(230, 175, 110),
                    textColor = Color.rgb(142, 74, 18),
                )
                writer.advance(8f)
            }

            writer.drawSectionHeading("Relação analítica de despesas dedutíveis (${dossier.items.size})")
            if (dossier.items.isEmpty()) {
                writer.drawSubtitle("Nenhuma despesa dedutível confirmada registrada para o ano-calendário ${dossier.calendarYear}.")
            } else {
                dossier.items.forEach { item ->
                    val docLabel = item.providerTaxIdFormatted ?: "[${TaxDossierBuilder.MISSING_DOC_LABEL}]"
                    val primary = "${item.datePtBr} · ${item.kind.labelPtBr} · ${item.providerName}"
                    val secondary = "CPF/CNPJ: $docLabel · Beneficiário: ${item.beneficiaryName} · ${item.categoryName}"
                    writer.drawFiscalExpenseRow(
                        primaryText = primary,
                        secondaryText = secondary,
                        amountText = PtBrNormalizer.formatMoneyCents(item.amountCents),
                        missingDoc = item.isMissingDocument,
                    )
                }
            }

            writer.advance(10f)
            writer.drawWrappedMuted(dossier.disclaimerPtBr)
            writer.finishCurrentPage()
            doc.writeTo(outputStream)
        } finally {
            doc.close()
        }
    }

    private class PdfPageWriter(
        private val doc: PdfDocument,
        private val runningHeader: String,
    ) {
        private var pageNumber = 0
        private var page: PdfDocument.Page? = null
        private var y = MARGIN

        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(17, 22, 29)
            textSize = 17f
            isFakeBoldText = true
        }
        private val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 58, 95)
            textSize = 11.5f
            isFakeBoldText = true
        }
        private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(17, 22, 29)
            textSize = 9.2f
        }
        private val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(82, 96, 113)
            textSize = 8.0f
        }
        private val warningTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(142, 74, 18)
            textSize = 8.0f
        }
        private val linePaint = Paint().apply {
            color = Color.rgb(217, 223, 231)
            strokeWidth = 0.8f
        }

        init {
            startPage()
        }

        private fun startPage() {
            pageNumber++
            val info = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
            page = doc.startPage(info)
            y = MARGIN
            if (pageNumber > 1) {
                page!!.canvas.drawText(runningHeader, MARGIN, y, mutedPaint)
                y += 16f
            }
        }

        private fun ensureSpace(height: Float) {
            if (y + height > CONTENT_BOTTOM) {
                finishCurrentPage()
                startPage()
            }
        }

        fun advance(delta: Float) {
            y += delta
        }

        fun drawTitle(text: String) {
            ensureSpace(24f)
            page!!.canvas.drawText(text, MARGIN, y + 16f, titlePaint)
            y += 26f
        }

        fun drawSubtitle(text: String) {
            val lines = wrapText(text, mutedPaint, CONTENT_WIDTH)
            ensureSpace(lines.size * 11f + 3f)
            lines.forEach { line ->
                page!!.canvas.drawText(line, MARGIN, y + 9f, mutedPaint)
                y += 11f
            }
            y += 2f
        }

        fun drawWrappedMuted(text: String) {
            val lines = wrapText(text, mutedPaint, CONTENT_WIDTH)
            ensureSpace(lines.size * 11f + 4f)
            lines.forEach { line ->
                page!!.canvas.drawText(line, MARGIN, y + 9f, mutedPaint)
                y += 11f
            }
        }

        fun drawNoticeBox(text: String, bgColor: Int, borderColor: Int, textColor: Int) {
            val paint = Paint(mutedPaint).apply { color = textColor }
            val lines = wrapText(text, paint, CONTENT_WIDTH - 16f)
            val boxHeight = lines.size * 11.5f + 12f
            ensureSpace(boxHeight + 4f)
            val rect = RectF(MARGIN, y, PAGE_WIDTH - MARGIN, y + boxHeight)
            page!!.canvas.drawRoundRect(rect, 4f, 4f, Paint().apply { color = bgColor })
            page!!.canvas.drawRoundRect(
                rect,
                4f,
                4f,
                Paint().apply {
                    color = borderColor
                    style = Paint.Style.STROKE
                    strokeWidth = 0.8f
                },
            )
            var ty = y + 14f
            lines.forEach { line ->
                page!!.canvas.drawText(line, MARGIN + 8f, ty, paint)
                ty += 11.5f
            }
            y += boxHeight + 4f
        }

        fun drawSectionHeading(text: String) {
            ensureSpace(24f)
            page!!.canvas.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, linePaint)
            y += 14f
            page!!.canvas.drawText(text, MARGIN, y, sectionPaint)
            y += 12f
        }

        fun drawKeyValueRow(label: String, value: String, valueColor: Int) {
            ensureSpace(14f)
            val canvas = page!!.canvas
            canvas.drawText(label, MARGIN, y + 9f, bodyPaint)
            val rightPaint = Paint(bodyPaint).apply {
                color = valueColor
                textAlign = Paint.Align.RIGHT
                isFakeBoldText = true
            }
            canvas.drawText(value, PAGE_WIDTH - MARGIN, y + 9f, rightPaint)
            y += 14f
        }

        fun drawWrappedKeyValueRow(label: String, value: String, valueColor: Int) {
            val rightPaint = Paint(bodyPaint).apply {
                color = valueColor
                textAlign = Paint.Align.RIGHT
                isFakeBoldText = true
            }
            val reservedRight = rightPaint.measureText(value) + 12f
            val maxLeftWidth = (CONTENT_WIDTH - reservedRight).coerceAtLeast(180f)
            val lines = wrapText(label, bodyPaint, maxLeftWidth)
            val rowHeight = (lines.size * 11.5f) + 3f
            ensureSpace(rowHeight)
            val canvas = page!!.canvas
            var ly = y + 9f
            lines.forEach { line ->
                canvas.drawText(line, MARGIN, ly, bodyPaint)
                ly += 11.5f
            }
            canvas.drawText(value, PAGE_WIDTH - MARGIN, y + 9f, rightPaint)
            y += rowHeight
        }

        fun drawTwoLineSummaryRow(title: String, subtitle: String, rightValue: String, subtitleColor: Int) {
            val rightPaint = Paint(bodyPaint).apply {
                color = Color.rgb(17, 22, 29)
                textAlign = Paint.Align.RIGHT
                isFakeBoldText = true
                textSize = 8.4f
            }
            val reservedRight = rightPaint.measureText(rightValue) + 10f
            val maxLeft = (CONTENT_WIDTH - reservedRight).coerceAtLeast(160f)
            val titleLines = wrapText(title, bodyPaint, maxLeft)
            val subPaint = Paint(mutedPaint).apply { color = subtitleColor }
            val height = (titleLines.size * 11f) + 13f
            ensureSpace(height)
            val canvas = page!!.canvas
            var ly = y + 9f
            titleLines.forEach { line ->
                canvas.drawText(line, MARGIN, ly, bodyPaint)
                ly += 11f
            }
            canvas.drawText(subtitle, MARGIN, ly, subPaint)
            canvas.drawText(rightValue, PAGE_WIDTH - MARGIN, y + 9f, rightPaint)
            y += height
        }

        fun drawFiscalExpenseRow(primaryText: String, secondaryText: String, amountText: String, missingDoc: Boolean) {
            val rightPaint = Paint(bodyPaint).apply {
                color = Color.rgb(17, 22, 29)
                textAlign = Paint.Align.RIGHT
                isFakeBoldText = true
            }
            val reservedRight = rightPaint.measureText(amountText) + 12f
            val maxLeft = (CONTENT_WIDTH - reservedRight).coerceAtLeast(180f)
            val primaryLines = wrapText(primaryText, bodyPaint, maxLeft)
            val subPaint = if (missingDoc) warningTextPaint else mutedPaint
            val secondaryLines = wrapText(secondaryText, subPaint, maxLeft)
            val height = (primaryLines.size * 11f) + (secondaryLines.size * 10f) + 6f
            ensureSpace(height)
            val canvas = page!!.canvas
            var ly = y + 9f
            primaryLines.forEach { line ->
                canvas.drawText(line, MARGIN, ly, bodyPaint)
                ly += 11f
            }
            secondaryLines.forEach { line ->
                canvas.drawText(line, MARGIN, ly, subPaint)
                ly += 10f
            }
            canvas.drawText(amountText, PAGE_WIDTH - MARGIN, y + 9f, rightPaint)
            canvas.drawLine(MARGIN, y + height - 2f, PAGE_WIDTH - MARGIN, y + height - 2f, Paint().apply {
                color = Color.rgb(235, 239, 244)
                strokeWidth = 0.5f
            })
            y += height
        }

        fun drawCompactRow(label: String, details: String) {
            ensureSpace(13f)
            val canvas = page!!.canvas
            canvas.drawText(label, MARGIN, y + 9f, bodyPaint)
            val rightPaint = Paint(mutedPaint).apply {
                textAlign = Paint.Align.RIGHT
            }
            canvas.drawText(details, PAGE_WIDTH - MARGIN, y + 9f, rightPaint)
            y += 13f
        }

        private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
            val cleaned = text.replace('\n', ' ').trim()
            if (cleaned.isEmpty()) return listOf("")
            if (paint.measureText(cleaned) <= maxWidth) return listOf(cleaned)
            val words = cleaned.split(Regex("\\s+"))
            val result = mutableListOf<String>()
            var current = StringBuilder()
            for (word in words) {
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (paint.measureText(candidate) <= maxWidth) {
                    current = StringBuilder(candidate)
                } else {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current = StringBuilder()
                    }
                    if (paint.measureText(word) <= maxWidth) {
                        current.append(word)
                    } else {
                        // Break very long tokens (e.g., unbroken identifiers/names) cleanly
                        var chunk = StringBuilder()
                        for (ch in word) {
                            if (paint.measureText("$chunk$ch") > maxWidth && chunk.isNotEmpty()) {
                                result.add(chunk.toString())
                                chunk = StringBuilder()
                            }
                            chunk.append(ch)
                        }
                        if (chunk.isNotEmpty()) current.append(chunk)
                    }
                }
            }
            if (current.isNotEmpty()) result.add(current.toString())
            return result
        }

        fun finishCurrentPage() {
            val current = page ?: return
            current.canvas.drawLine(MARGIN, FOOTER_Y - 12f, PAGE_WIDTH - MARGIN, FOOTER_Y - 12f, linePaint)
            current.canvas.drawText("Gerado 100% offline no seu aparelho · Cido", MARGIN, FOOTER_Y, mutedPaint)
            val pagePaint = Paint(mutedPaint).apply { textAlign = Paint.Align.RIGHT }
            current.canvas.drawText("Página $pageNumber", PAGE_WIDTH - MARGIN, FOOTER_Y, pagePaint)
            doc.finishPage(current)
            page = null
        }
    }
}
