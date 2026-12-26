package br.com.cido.ui.consultor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.report.FinancialReportBuilder
import br.com.cido.core.domain.report.FinancialReportData
import br.com.cido.core.domain.report.OfflineCsvReportFormatter
import br.com.cido.core.domain.report.ReportPeriod
import br.com.cido.core.domain.report.ReportTransactionInput
import br.com.cido.reporting.OfflinePdfReportRenderer
import br.com.cido.reporting.SharedReportFiles
import java.io.OutputStream
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ReportFormat(val label: String, val extension: String, val mimeType: String) {
    PDF("PDF (A4)", "pdf", "application/pdf"),
    CSV("CSV (;)", "csv", "text/csv"),
}

private enum class ReportScope(val label: String) {
    MONTHLY("Mensal"),
    ANNUAL("Anual"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportReportSheet(
    yearMonthIso: String,
    transactions: List<TransactionEntity>,
    categories: List<CategoryEntity>,
    accounts: List<AccountEntity>,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val ym = remember(yearMonthIso) { YearMonth.parse(yearMonthIso) }
    var reportScope by remember { mutableStateOf(ReportScope.MONTHLY) }
    var format by remember { mutableStateOf(ReportFormat.PDF) }
    var busy by remember { mutableStateOf(false) }

    val period = remember(reportScope, ym) {
        when (reportScope) {
            ReportScope.MONTHLY -> ReportPeriod.Monthly(ym)
            ReportScope.ANNUAL -> ReportPeriod.Annual(ym.year)
        }
    }
    val suggestedFileName = "cido-relatorio-${period.fileSlug}.${format.extension}"

    val reportData = remember(period, transactions, categories, accounts) {
        buildReportData(period, transactions, categories, accounts)
    }

    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(format.mimeType),
    ) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            writeReport(reportData, format, out)
                        } ?: error("Não foi possível gravar o arquivo.")
                    }
                }
                busy = false
                if (ok.isSuccess) {
                    onMessage("Relatório ${format.extension.uppercase()} salvo no aparelho.")
                    onDismiss()
                } else {
                    onMessage(ok.exceptionOrNull()?.message ?: "Falha ao salvar relatório.")
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CidoTheme.neutrals.bgSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CidoSpacing.lg)
                .padding(bottom = CidoSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(CidoSpacing.md),
        ) {
            Text("Relatórios offline", style = CidoTextStyles.title, color = CidoTheme.neutrals.textPrimary)
            Text(
                "Gerado 100% no seu aparelho com lançamentos confirmados (${reportData.transactions.size} no período).",
                style = CidoTextStyles.body,
                color = CidoTheme.neutrals.textSecondary,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                ReportScope.entries.forEach { option ->
                    FilterChip(
                        selected = reportScope == option,
                        onClick = { reportScope = option },
                        label = {
                            Text(
                                when (option) {
                                    ReportScope.MONTHLY -> "${option.label} ($yearMonthIso)"
                                    ReportScope.ANNUAL -> "${option.label} (${ym.year})"
                                },
                            )
                        },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                ReportFormat.entries.forEach { option ->
                    FilterChip(
                        selected = format == option,
                        onClick = { format = option },
                        label = { Text(option.label) },
                    )
                }
            }

            Button(
                enabled = !busy,
                onClick = { saveLauncher.launch(suggestedFileName) },
                shape = CidoShapes.control,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = CidoSpacing.minTouchTarget),
            ) { Text("Salvar no aparelho") }

            OutlinedButton(
                enabled = !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        val shareResult = withContext(Dispatchers.IO) {
                            runCatching {
                                val file = SharedReportFiles.prepareFile(context, suggestedFileName)
                                file.outputStream().use { out -> writeReport(reportData, format, out) }
                                SharedReportFiles.buildShareIntent(
                                    context = context,
                                    file = file,
                                    mimeType = format.mimeType,
                                    title = "Relatório Cido — ${period.labelPtBr}",
                                )
                            }
                        }
                        busy = false
                        shareResult.onSuccess { intent ->
                            runCatching {
                                context.startActivity(
                                    android.content.Intent.createChooser(intent, "Compartilhar relatório"),
                                )
                            }.onFailure {
                                onMessage("Nenhum app disponível para compartilhar.")
                            }
                            onDismiss()
                        }.onFailure { err ->
                            onMessage(err.message ?: "Falha ao preparar relatório.")
                        }
                    }
                },
                shape = CidoShapes.control,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = CidoSpacing.minTouchTarget),
            ) { Text("Compartilhar") }

            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.End)
                    .heightIn(min = CidoSpacing.minTouchTarget),
            ) { Text("Fechar") }
        }
    }
}

internal fun buildReportData(
    period: ReportPeriod,
    transactions: List<TransactionEntity>,
    categories: List<CategoryEntity>,
    accounts: List<AccountEntity>,
): FinancialReportData {
    val categoryMap = categories.associateBy { it.id }
    val accountMap = accounts.associateBy { it.id }
    val inputs = transactions.map { tx ->
        ReportTransactionInput(
            id = tx.id,
            occurredAtEpochMs = tx.occurredAtEpochMs,
            zoneOffsetMinutes = tx.zoneOffsetMinutes,
            amountCents = tx.amountCents,
            direction = runCatching { TransactionDirection.valueOf(tx.direction) }.getOrDefault(TransactionDirection.EXPENSE),
            status = runCatching { TransactionStatus.valueOf(tx.status) }.getOrDefault(TransactionStatus.CONFIRMED),
            counterpartyRaw = tx.counterpartyRaw,
            categoryName = categoryMap[tx.categoryId]?.name ?: "Outros",
            subcategoryName = tx.subcategoryId?.let { categoryMap[it]?.name },
            accountName = accountMap[tx.accountId]?.name ?: "Conta Principal",
            notes = tx.notes,
            taxDeductibleKind = tx.taxDeductibleKind,
            providerTaxId = tx.providerTaxId,
            taxBeneficiaryName = tx.taxBeneficiaryName,
        )
    }
    return FinancialReportBuilder.build(period, inputs)
}

private fun writeReport(data: FinancialReportData, format: ReportFormat, out: OutputStream) {
    when (format) {
        ReportFormat.PDF -> OfflinePdfReportRenderer.render(data, out)
        ReportFormat.CSV -> out.write(OfflineCsvReportFormatter.format(data).toByteArray(Charsets.UTF_8))
    }
}
