package br.com.cido.ui.consultor

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.designsystem.components.CidoSurfaceCard
import br.com.cido.core.designsystem.components.MoneyText
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.model.AdaptiveMetrics
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.report.FinancialReportBuilder
import br.com.cido.core.domain.report.OfflineCsvReportFormatter
import br.com.cido.core.domain.report.ReportPeriod
import br.com.cido.core.domain.report.TaxDossierBuilder
import br.com.cido.core.domain.tax.DeductibleExpenseRecord
import br.com.cido.core.domain.tax.IncomeTaxabilityClassifier
import br.com.cido.core.domain.tax.IncomeTaxabilityKind
import br.com.cido.core.domain.tax.IrpfModel
import br.com.cido.core.domain.tax.IrpfModelResult
import br.com.cido.core.domain.tax.IrpfSimulatorEngine
import br.com.cido.core.domain.tax.IrpfTaxTable
import br.com.cido.core.domain.tax.TaxDeductibleEligibility
import br.com.cido.core.domain.tax.TaxDeductibleKind
import br.com.cido.core.domain.tax.TaxYearProfileInput
import br.com.cido.reporting.OfflinePdfReportRenderer
import br.com.cido.reporting.SharedReportFiles
import br.com.cido.ui.state.ConsultorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.irpfItems(
    taxYear: Int,
    onSelectTaxYear: (Int) -> Unit,
    appState: ConsultorViewModel,
    categories: List<CategoryEntity>,
    accounts: List<AccountEntity>,
    hideBalances: Boolean,
) {
    item {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs)) {
            IrpfTaxTable.SUPPORTED_YEARS.forEach { year ->
                FilterChip(
                    selected = taxYear == year,
                    onClick = { onSelectTaxYear(year) },
                    label = { Text("IRPF $year (ex. ${year + 1})") },
                )
            }
        }
    }

    item {
        IrpfContentCard(
            taxYear = taxYear,
            appState = appState,
            categories = categories,
            accounts = accounts,
            hideBalances = hideBalances,
        )
    }
}

@Composable
private fun IrpfContentCard(
    taxYear: Int,
    appState: ConsultorViewModel,
    categories: List<CategoryEntity>,
    accounts: List<AccountEntity>,
    hideBalances: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    val storedProfile by appState.observeTaxYearProfile(taxYear).collectAsStateWithLifecycle(initialValue = null)
    val transactions by remember(appState, taxYear) {
        appState.observeYearTransactions(taxYear)
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    val yearTxs = remember(transactions, taxYear) {
        transactions.filter { tx ->
            tx.status == TransactionStatus.CONFIRMED.name &&
                FinancialReportBuilder.competenceYearMonth(tx.occurredAtEpochMs, tx.zoneOffsetMinutes).year == taxYear
        }
    }
    val incomeEntries = remember(yearTxs) {
        yearTxs.filter { it.direction == TransactionDirection.INCOME.name }
    }
    val classifiedIncome = remember(incomeEntries) {
        incomeEntries.groupBy {
            IncomeTaxabilityClassifier.classify(it.categoryId, it.subcategoryId, it.counterpartyRaw, it.notes)
        }
    }
    val potentiallyTaxableIncomeCents = remember(classifiedIncome) {
        classifiedIncome[IncomeTaxabilityKind.POTENTIALLY_TAXABLE_ANNUAL].orEmpty().sumOf { it.amountCents }
    }
    val nonTaxableOrExclusiveIncomeCents = remember(classifiedIncome) {
        classifiedIncome[IncomeTaxabilityKind.NON_TAXABLE_OR_EXCLUSIVE].orEmpty().sumOf { it.amountCents }
    }
    val recordedIncomeCents = potentiallyTaxableIncomeCents
    val deductibles = remember(yearTxs) {
        yearTxs.mapNotNull { tx ->
            if (!TaxDeductibleEligibility.isEligibleRaw(tx.direction, tx.status, tx.taxDeductibleKind)) {
                return@mapNotNull null
            }
            val kind = TaxDeductibleKind.fromStored(tx.taxDeductibleKind) ?: return@mapNotNull null
            DeductibleExpenseRecord(
                transactionId = tx.id,
                occurredAtEpochMs = tx.occurredAtEpochMs,
                amountCents = tx.amountCents,
                kind = kind,
                counterpartyRaw = tx.counterpartyRaw,
                providerTaxId = tx.providerTaxId,
                beneficiaryName = tx.taxBeneficiaryName,
                direction = TransactionDirection.EXPENSE,
                status = TransactionStatus.CONFIRMED,
            )
        }
    }

    var useRecordedIncome by remember(taxYear, storedProfile?.updatedAt) {
        mutableStateOf(storedProfile?.useRecordedIncome ?: true)
    }
    var manualIncomeText by remember(taxYear, storedProfile?.updatedAt) {
        mutableStateOf(
            storedProfile?.taxableIncomeCents?.takeIf { it > 0L }
                ?.let { PtBrNormalizer.formatMoneyCents(it, includeSymbol = false) }.orEmpty(),
        )
    }
    var withheldText by remember(taxYear, storedProfile?.updatedAt) {
        mutableStateOf(
            storedProfile?.withheldTaxCents?.takeIf { it > 0L }
                ?.let { PtBrNormalizer.formatMoneyCents(it, includeSymbol = false) }.orEmpty(),
        )
    }
    var dependentsText by remember(taxYear, storedProfile?.updatedAt) {
        mutableStateOf((storedProfile?.dependentsCount ?: 0).toString())
    }
    var inssText by remember(taxYear, storedProfile?.updatedAt) {
        mutableStateOf(
            storedProfile?.inssOfficialContributionCents?.takeIf { it > 0L }
                ?.let { PtBrNormalizer.formatMoneyCents(it, includeSymbol = false) }.orEmpty(),
        )
    }

    val effectiveGrossIncome = if (useRecordedIncome) {
        recordedIncomeCents
    } else {
        PtBrNormalizer.parsePositiveMoneyCents(manualIncomeText) ?: 0L
    }
    val withheldCents = PtBrNormalizer.parsePositiveMoneyCents(withheldText) ?: 0L
    val dependentsCount = dependentsText.toIntOrNull()?.coerceIn(0, 50) ?: 0
    val inssCents = PtBrNormalizer.parsePositiveMoneyCents(inssText) ?: 0L

    val simulation = remember(taxYear, effectiveGrossIncome, withheldCents, dependentsCount, inssCents, deductibles) {
        IrpfSimulatorEngine.simulate(
            profile = TaxYearProfileInput(
                taxYear = taxYear,
                taxableIncomeCents = effectiveGrossIncome,
                withheldTaxCents = withheldCents,
                dependentsCount = dependentsCount,
                inssOfficialContributionCents = inssCents,
            ),
            deductibles = deductibles,
        )
    }

    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val dossier = appState.buildTaxDossier(taxYear, effectiveGrossIncome)
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            OfflinePdfReportRenderer.renderTaxDossier(dossier, out)
                        } ?: error("Não foi possível salvar o arquivo.")
                    }
                }
                appState.showMessage(
                    if (ok.isSuccess) "Dossiê IRPF $taxYear (PDF) salvo." else "Falha ao salvar dossiê.",
                )
            }
        }
    }

    val saveCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val dossier = appState.buildTaxDossier(taxYear, effectiveGrossIncome)
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(OfflineCsvReportFormatter.formatTaxDossier(dossier).toByteArray(Charsets.UTF_8))
                        } ?: error("Não foi possível salvar o arquivo.")
                    }
                }
                appState.showMessage(
                    if (ok.isSuccess) "Dossiê IRPF $taxYear (CSV) salvo." else "Falha ao salvar dossiê.",
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.md)) {
        // Level 1: Organizer & Accountant Dossier
        CidoSurfaceCard {
            Text("Organizador de Deduções ($taxYear)", style = CidoTextStyles.title, color = neutrals.textPrimary)
            TaxDeductibleKind.entries.forEach { kind ->
                val total = deductibles.filter { it.kind == kind }.sumOf { it.amountCents }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(kind.labelPtBr, style = CidoTextStyles.body, color = neutrals.textSecondary)
                    MoneyText(total, hideBalances, style = CidoTextStyles.moneyRow)
                }
            }
            if (simulation.missingTaxIdCount > 0) {
                Text(
                    "${simulation.missingTaxIdCount} lançamento(s) dedutível(is) sem CPF/CNPJ válido do prestador.",
                    style = CidoTextStyles.label,
                    color = semantics.warning,
                )
            }
            Text(
                "Marque gastos dedutíveis e informe CPF/CNPJ ao criar ou editar um lançamento.",
                style = CidoTextStyles.label,
                color = neutrals.textSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                OutlinedButton(
                    onClick = { savePdfLauncher.launch("cido-dossie-irpf-$taxYear.pdf") },
                    shape = CidoShapes.control,
                    modifier = Modifier.weight(1f).heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Dossiê PDF") }
                OutlinedButton(
                    onClick = { saveCsvLauncher.launch("cido-dossie-irpf-$taxYear.csv") },
                    shape = CidoShapes.control,
                    modifier = Modifier.weight(1f).heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Dossiê CSV") }
            }
            OutlinedButton(
                onClick = {
                    scope.launch {
                        val intent = withContext(Dispatchers.IO) {
                            val dossier = appState.buildTaxDossier(taxYear, effectiveGrossIncome)
                            val file = SharedReportFiles.prepareFile(context, "cido-dossie-irpf-$taxYear.pdf")
                            file.outputStream().use { out -> OfflinePdfReportRenderer.renderTaxDossier(dossier, out) }
                            SharedReportFiles.buildShareIntent(context, file, "application/pdf", "Dossiê IRPF $taxYear")
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(intent, "Compartilhar Dossiê IRPF"))
                        }.onFailure { appState.showMessage("Nenhum app disponível para compartilhar.") }
                    }
                },
                shape = CidoShapes.control,
                modifier = Modifier.fillMaxWidth().heightIn(min = CidoSpacing.minTouchTarget),
            ) { Text("Compartilhar Dossiê (PDF)") }
        }

        // Level 2: Deterministic Simulator Profile
        CidoSurfaceCard {
            Text("Simulador Completa × Simplificada", style = CidoTextStyles.title, color = neutrals.textPrimary)
            Text(simulation.table.vigenciaLabelPtBr, style = CidoTextStyles.label, color = neutrals.textSecondary)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Usar entradas potencialmente tributáveis", style = CidoTextStyles.body, modifier = Modifier.weight(1f))
                Switch(checked = useRecordedIncome, onCheckedChange = { useRecordedIncome = it })
            }
            if (!useRecordedIncome) {
                OutlinedTextField(
                    value = manualIncomeText,
                    onValueChange = { manualIncomeText = it },
                    label = { Text("Rendimentos tributáveis no ano (BRL)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Entradas tributáveis estimadas", style = CidoTextStyles.label, color = neutrals.textSecondary)
                    MoneyText(recordedIncomeCents, hideBalances, style = CidoTextStyles.moneyRow)
                }
                if (nonTaxableOrExclusiveIncomeCents > 0L) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Excluídas (isentas/reembolsos/rend.)", style = CidoTextStyles.label, color = neutrals.textSecondary)
                        MoneyText(nonTaxableOrExclusiveIncomeCents, hideBalances, style = CidoTextStyles.label)
                    }
                }
                Text(
                    "Classificação automática orientativa: confirme no informe de rendimentos antes de declarar.",
                    style = CidoTextStyles.label,
                    color = neutrals.textSecondary,
                )
            }
            OutlinedTextField(
                value = withheldText,
                onValueChange = { withheldText = it },
                label = { Text("IR retido na fonte no ano (opcional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = inssText,
                onValueChange = { inssText = it },
                label = { Text("INSS oficial pago no ano (opcional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = dependentsText,
                onValueChange = { dependentsText = it.filter(Char::isDigit).take(2) },
                label = { Text("Nº de dependentes") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    scope.launch {
                        appState.saveTaxYearProfile(
                            taxYear = taxYear,
                            taxableIncomeCents = if (useRecordedIncome) recordedIncomeCents else effectiveGrossIncome,
                            useRecordedIncome = useRecordedIncome,
                            withheldTaxCents = withheldCents,
                            dependentsCount = dependentsCount,
                            inssOfficialContributionCents = inssCents,
                        )
                    }
                },
                shape = CidoShapes.control,
                modifier = Modifier.fillMaxWidth().heightIn(min = CidoSpacing.minTouchTarget),
            ) { Text("Salvar perfil fiscal $taxYear") }
        }

        // Comparison Result
        CidoSurfaceCard {
            val recommendedColor = if (simulation.savingsCents > 0L) semantics.income else neutrals.textPrimary
            Text(
                text = "Mais vantajosa: ${simulation.recommendedModel.labelPtBr}",
                style = CidoTextStyles.title,
                color = recommendedColor,
            )
            if (simulation.savingsCents > 0L) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Economia estimada", style = CidoTextStyles.label, color = neutrals.textSecondary)
                    MoneyText(simulation.savingsCents, hideBalances, style = CidoTextStyles.moneyRow, color = semantics.income)
                }
            }
            HorizontalDivider(color = neutrals.borderHairline)
            ModelSummaryBlock(simulation.complete, simulation.recommendedModel == IrpfModel.COMPLETE, hideBalances)
            HorizontalDivider(color = neutrals.borderHairline)
            ModelSummaryBlock(simulation.simplified, simulation.recommendedModel == IrpfModel.SIMPLIFIED, hideBalances)
            HorizontalDivider(color = neutrals.borderHairline)
            Text("Por quê?", style = CidoTextStyles.title, color = neutrals.textPrimary)
            simulation.explanationsPtBr.forEach { line ->
                Text(
                    text = if (hideBalances) PtBrNormalizer.maskMonetaryAmountsInText(line) else line,
                    style = CidoTextStyles.body,
                    color = neutrals.textSecondary,
                )
            }
            Text(
                IrpfSimulatorEngine.DISCLAIMER_PT_BR,
                style = CidoTextStyles.label,
                color = neutrals.textDisabled,
            )
        }
    }
}

@Composable
private fun ModelSummaryBlock(result: IrpfModelResult, highlighted: Boolean, hideBalances: Boolean) {
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            result.model.labelPtBr + if (highlighted) " · Recomendada" else "",
            style = CidoTextStyles.body,
            color = if (highlighted) MaterialTheme.colorScheme.primary else neutrals.textPrimary,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Deduções / desconto", style = CidoTextStyles.label, color = neutrals.textSecondary)
            MoneyText(result.totalDeductionCents, hideBalances, style = CidoTextStyles.label)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Base de cálculo", style = CidoTextStyles.label, color = neutrals.textSecondary)
            MoneyText(result.taxableBaseCents, hideBalances, style = CidoTextStyles.label)
        }
        if (result.annualReductionCents > 0L) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Imposto pela tabela progressiva", style = CidoTextStyles.label, color = neutrals.textSecondary)
                MoneyText(result.progressiveTaxCents, hideBalances, style = CidoTextStyles.label)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Redução anual (Lei 15.270/2025)", style = CidoTextStyles.label, color = semantics.income)
                MoneyText(result.annualReductionCents, hideBalances, signPrefix = "−", style = CidoTextStyles.label, color = semantics.income)
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Imposto devido", style = CidoTextStyles.label, color = neutrals.textSecondary)
            MoneyText(result.taxDueCents, hideBalances, style = CidoTextStyles.moneyRow)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                if (result.taxBalanceCents < 0L) "Estimativa a restituir" else "Estimativa a pagar",
                style = CidoTextStyles.label,
                color = if (result.taxBalanceCents < 0L) semantics.income else neutrals.textSecondary,
            )
            MoneyText(kotlin.math.abs(result.taxBalanceCents), hideBalances, style = CidoTextStyles.label)
        }
        val rateWhole = result.effectiveRateBps / 100L
        val rateTenths = (result.effectiveRateBps % 100L) / 10L
        Text(
            "Alíquota efetiva: $rateWhole,$rateTenths%",
            style = CidoTextStyles.label,
            color = neutrals.textSecondary,
        )
    }
}
