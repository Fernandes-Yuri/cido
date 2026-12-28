package br.com.cido.ui.recorrencias

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.RecurringBillEntity
import br.com.cido.core.data.local.entity.RecurringOccurrenceEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.designsystem.components.MoneyText
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.model.CategoryKind
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.recurring.FreeBalanceBreakdown
import br.com.cido.core.domain.recurring.OccurrenceStatus
import br.com.cido.core.domain.recurring.RecurrenceFrequency
import br.com.cido.core.domain.recurring.RecurrenceSeriesStatus
import br.com.cido.ui.contas.formatAccountLabel
import br.com.cido.ui.state.CidoUiFormatters
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
fun FreeBalanceCard(
    breakdown: FreeBalanceBreakdown,
    hideBalances: Boolean,
) {
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    val valueColor = if (breakdown.freeBalanceCents >= 0L) neutrals.textPrimary else semantics.expense

    Surface(
        shape = CidoShapes.card,
        color = neutrals.bgSurface,
        border = BorderStroke(1.dp, neutrals.borderHairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(CidoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
        ) {
            Text("Saldo livre real", style = CidoTextStyles.label, color = neutrals.textSecondary)
            MoneyText(
                amountCents = breakdown.freeBalanceCents,
                masked = hideBalances,
                style = CidoTextStyles.moneyHero,
                color = valueColor,
            )
            Text(
                if (hideBalances) {
                    "Saldo atual menos contas fixas e parcelas pendentes do mês."
                } else {
                    "Saldo atual (${PtBrNormalizer.formatMoneyCents(breakdown.currentBalanceCents)}) " +
                        "− Contas fixas pendentes (${PtBrNormalizer.formatMoneyCents(breakdown.pendingRecurringCents)}) " +
                        "− Parcelas pendentes (${PtBrNormalizer.formatMoneyCents(breakdown.pendingInstallmentsCents)})"
                },
                style = CidoTextStyles.label,
                color = neutrals.textSecondary,
            )
            if (breakdown.freeBalanceCents < 0L) {
                Text(
                    "Os compromissos pendentes do mês superam o saldo atual.",
                    style = CidoTextStyles.label,
                    color = semantics.neutralInfo,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecurringBillEditorDialog(
    existing: RecurringBillEntity?,
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onSave: (
        existingId: String?,
        name: String,
        accountId: String,
        categoryId: String,
        amountCents: Long,
        frequency: RecurrenceFrequency,
        dueDay: Int,
        startDate: LocalDate,
        reminderDaysBefore: Int?,
    ) -> Unit,
) {
    val activeAccounts = remember(accounts) { accounts.filterNot { it.isArchived } }
    val expenseCategories = remember(categories) {
        categories.filter { it.parentId == null && it.kind == CategoryKind.EXPENSE.name }
    }
    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var amountText by remember(existing?.id) {
        mutableStateOf(existing?.let { PtBrNormalizer.formatMoneyCents(it.amountCents, includeSymbol = false) }.orEmpty())
    }
    var dueDayText by remember(existing?.id) { mutableStateOf(existing?.dueDay?.toString() ?: "10") }
    var startDateText by remember(existing?.id) {
        mutableStateOf(existing?.startDateIso ?: br.com.cido.core.domain.time.SystemClockProvider.today().toString())
    }
    var frequency by remember(existing?.id) {
        mutableStateOf(
            existing?.frequency?.let { runCatching { RecurrenceFrequency.valueOf(it) }.getOrNull() }
                ?: RecurrenceFrequency.MONTHLY,
        )
    }
    var reminderText by remember(existing?.id) { mutableStateOf(existing?.reminderDaysBefore?.toString().orEmpty()) }
    var selectedAccount by remember(existing?.id, activeAccounts) {
        mutableStateOf(
            existing?.accountId?.let { id -> activeAccounts.firstOrNull { it.id == id } }
                ?: activeAccounts.firstOrNull(),
        )
    }
    var selectedCategory by remember(existing?.id, expenseCategories) {
        mutableStateOf(
            existing?.categoryId?.let { id -> expenseCategories.firstOrNull { it.id == id } }
                ?: expenseCategories.firstOrNull(),
        )
    }
    var accExpanded by remember { mutableStateOf(false) }
    var catExpanded by remember { mutableStateOf(false) }

    val amountCents = PtBrNormalizer.parsePositiveMoneyCents(amountText)
    val dueDay = dueDayText.toIntOrNull()?.takeIf { it in 1..31 }
    val startDate = runCatching { LocalDate.parse(startDateText.trim()) }.getOrNull()
    val reminderDays = reminderText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()?.takeIf { it in 0..30 }
    val reminderValid = reminderText.isBlank() || reminderDays != null
    val canSave = name.isNotBlank() &&
        amountCents != null &&
        dueDay != null &&
        startDate != null &&
        selectedAccount != null &&
        selectedCategory != null &&
        reminderValid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Nova conta fixa" else "Editar conta fixa") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome (ex.: Aluguel, Internet)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Valor (ex.: 800,00)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    RecurrenceFrequency.entries.forEach { freq ->
                        FilterChip(
                            selected = frequency == freq,
                            onClick = { frequency = freq },
                            label = { Text(freq.label) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                    OutlinedTextField(
                        value = dueDayText,
                        onValueChange = { dueDayText = it.filter(Char::isDigit).take(2) },
                        label = { Text("Dia venc. (1–31)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = reminderText,
                        onValueChange = { reminderText = it.filter(Char::isDigit).take(2) },
                        label = { Text("Avisar (dias antes)") },
                        singleLine = true,
                        isError = !reminderValid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = startDateText,
                    onValueChange = { startDateText = it },
                    label = { Text("Início (AAAA-MM-DD)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (activeAccounts.isNotEmpty()) {
                    ExposedDropdownMenuBox(expanded = accExpanded, onExpandedChange = { accExpanded = it }) {
                        OutlinedTextField(
                            value = selectedAccount?.let(::formatAccountLabel) ?: "Selecione a conta",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Conta vinculada") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = accExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(expanded = accExpanded, onDismissRequest = { accExpanded = false }) {
                            activeAccounts.forEach { acc ->
                                DropdownMenuItem(
                                    text = { Text(formatAccountLabel(acc)) },
                                    onClick = {
                                        selectedAccount = acc
                                        accExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                if (selectedCategory != null) {
                    ExposedDropdownMenuBox(expanded = catExpanded, onExpandedChange = { catExpanded = it }) {
                        OutlinedTextField(
                            value = selectedCategory!!.name,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Categoria") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = catExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(expanded = catExpanded, onDismissRequest = { catExpanded = false }) {
                            expenseCategories.forEach { cat ->
                                DropdownMenuItem(
                                    text = { Text(cat.name) },
                                    onClick = {
                                        selectedCategory = cat
                                        catExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                Text(
                    "O lembrete é local e opcional. Mesmo sem permissão de notificação, tudo funciona offline e a tela bloqueada nunca mostra valores.",
                    style = CidoTextStyles.label,
                    color = CidoTheme.neutrals.textSecondary,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    val cents = amountCents ?: return@TextButton
                    val day = dueDay ?: return@TextButton
                    val date = startDate ?: return@TextButton
                    val acc = selectedAccount ?: return@TextButton
                    val cat = selectedCategory ?: return@TextButton
                    onSave(existing?.id, name.trim(), acc.id, cat.id, cents, frequency, day, date, reminderDays)
                },
            ) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecurringBillsSection(
    yearMonth: String,
    hideBalances: Boolean,
    bills: List<RecurringBillEntity>,
    occurrences: List<RecurringOccurrenceEntity>,
    transactions: List<TransactionEntity>,
    onNewBill: () -> Unit,
    onEditBill: (RecurringBillEntity) -> Unit,
    onTogglePauseBill: (RecurringBillEntity) -> Unit,
    onEndBill: (RecurringBillEntity) -> Unit,
    onPayOccurrence: (occurrenceId: String, existingTxId: String?) -> Unit,
) {
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    val billMap = remember(bills) { bills.associateBy { it.id } }
    val monthOccurrences = remember(occurrences, yearMonth) {
        occurrences.filter { it.yearMonth == yearMonth && it.status != OccurrenceStatus.CANCELED.name }
    }
    var reconcileOccurrenceId by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Contas fixas", style = CidoTextStyles.title, color = neutrals.textPrimary)
            TextButton(onClick = onNewBill) { Text("Adicionar") }
        }

        if (monthOccurrences.isEmpty() && bills.isEmpty()) {
            Text(
                "Nenhuma conta recorrente cadastrada.",
                style = CidoTextStyles.label,
                color = neutrals.textSecondary,
            )
        } else {
            monthOccurrences.forEach { occ ->
                val bill = billMap[occ.billId]
                val isPaid = occ.status == OccurrenceStatus.PAID.name
                Surface(
                    shape = CidoShapes.card,
                    color = neutrals.bgSurface,
                    border = BorderStroke(1.dp, neutrals.borderHairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(CidoSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(bill?.name ?: "Conta fixa", style = CidoTextStyles.body, color = neutrals.textPrimary)
                                Text(
                                    "Vencimento: ${occ.dueDateIso} • ${if (isPaid) "Paga" else "Pendente"}",
                                    style = CidoTextStyles.label,
                                    color = if (isPaid) semantics.income else semantics.warning,
                                )
                            }
                            MoneyText(occ.expectedAmountCents, hideBalances)
                        }
                        if (!isPaid) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs)) {
                                TextButton(onClick = { onPayOccurrence(occ.id, null) }) { Text("Marcar paga") }
                                TextButton(onClick = { reconcileOccurrenceId = occ.id }) { Text("Conciliar") }
                                if (bill != null) {
                                    TextButton(onClick = { onEditBill(bill) }) { Text("Editar") }
                                    TextButton(onClick = { onTogglePauseBill(bill) }) {
                                        Text(
                                            if (bill.status == RecurrenceSeriesStatus.PAUSED.name) "Retomar" else "Pausar",
                                        )
                                    }
                                    TextButton(onClick = { onEndBill(bill) }) {
                                        Text("Encerrar", color = semantics.expense)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Show paused/ended series without current pending occurrence so user can resume/inspect.
            bills.filter { bill -> monthOccurrences.none { it.billId == bill.id } }.forEach { bill ->
                Surface(
                    shape = CidoShapes.card,
                    color = neutrals.bgSurfaceMuted,
                    border = BorderStroke(1.dp, neutrals.borderHairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(CidoSpacing.md),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(bill.name, style = CidoTextStyles.body, color = neutrals.textPrimary)
                            Text(
                                runCatching { RecurrenceSeriesStatus.valueOf(bill.status).label }.getOrDefault(bill.status),
                                style = CidoTextStyles.label,
                                color = neutrals.textSecondary,
                            )
                        }
                        if (bill.status == RecurrenceSeriesStatus.PAUSED.name) {
                            TextButton(onClick = { onTogglePauseBill(bill) }) { Text("Retomar") }
                        }
                    }
                }
            }
        }
    }

    reconcileOccurrenceId?.let { occId ->
        val candidates = remember(transactions) {
            transactions.filter { it.status == "CONFIRMED" }.take(20)
        }
        AlertDialog(
            onDismissRequest = { reconcileOccurrenceId = null },
            title = { Text("Conciliar conta fixa") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    if (candidates.isEmpty()) {
                        Text("Nenhum lançamento confirmado disponível.")
                    } else {
                        candidates.forEach { tx ->
                            TextButton(
                                onClick = {
                                    reconcileOccurrenceId = null
                                    onPayOccurrence(occId, tx.id)
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    "${tx.counterpartyRaw} • ${PtBrNormalizer.formatMoneyCents(tx.amountCents)} • ${CidoUiFormatters.formatShortDatePtBr(tx.occurredAtEpochMs)}",
                                    style = CidoTextStyles.label,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { reconcileOccurrenceId = null }) { Text("Fechar") }
            },
        )
    }
}
