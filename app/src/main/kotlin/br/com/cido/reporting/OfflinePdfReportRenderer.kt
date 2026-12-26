package br.com.cido.reporting

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.report.FinancialReportData
import br.com.cido.core.domain.report.OfflineCsvReportFormatter
import br.com.cido.core.domain.report.ReportPeriod
import java.io.OutputStream

/**
 * Native A4 (`595 x 842` pts) offline PDF report generator using Android's [PdfDocument].
 * Zero third-party libraries and zero network calls.
 */
object OfflinePdfReportRenderer {
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 36f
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
                    val left = "$date · ${tx.counterpartyRaw.take(36)} (${tx.categoryName.take(18)})"
                    writer.drawKeyValueRow(left, "$sign${PtBrNormalizer.formatMoneyCents(tx.amountCents)}", color)
                }
            }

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
            textSize = 18f
            isFakeBoldText = true
        }
        private val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 58, 95)
            textSize = 12f
            isFakeBoldText = true
        }
        private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(17, 22, 29)
            textSize = 9.5f
        }
        private val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(82, 96, 113)
            textSize = 8.5f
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
            ensureSpace(14f)
            page!!.canvas.drawText(text, MARGIN, y + 10f, mutedPaint)
            y += 14f
        }

        fun drawSectionHeading(text: String) {
            ensureSpace(22f)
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
