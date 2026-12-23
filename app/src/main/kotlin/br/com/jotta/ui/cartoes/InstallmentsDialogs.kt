package br.com.jotta.ui.cartoes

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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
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
import br.com.jotta.core.data.local.entity.AccountEntity
import br.com.jotta.core.data.local.entity.CategoryEntity
import br.com.jotta.core.data.local.entity.InstallmentEntryEntity
import br.com.jotta.core.data.local.entity.InstallmentPlanEntity
import br.com.jotta.core.data.local.entity.TransactionEntity
import br.com.jotta.core.designsystem.components.MoneyText
import br.com.jotta.core.designsystem.theme.JotaShapes
import br.com.jotta.core.designsystem.theme.JotaSpacing
import br.com.jotta.core.designsystem.theme.JotaTextStyles
import br.com.jotta.core.designsystem.theme.JotaTheme
import br.com.jotta.core.domain.card.CardBillingConfig
import br.com.jotta.core.domain.card.InstallmentEngine
import br.com.jotta.core.domain.card.InstallmentEntrySnapshot
import br.com.jotta.core.domain.card.InstallmentEntryStatus
import br.com.jotta.core.domain.model.AccountType
import br.com.jotta.core.domain.model.CategoryKind
import br.com.jotta.core.domain.normalize.PtBrNormalizer
import br.com.jotta.ui.contas.formatAccountLabel
import br.com.jotta.ui.state.JotaAppState
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstallmentPurchaseDialog(
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onConfirm: (
        accountId: String,
        categoryId: String,
        description: String,
        totalAmountCents: Long,
        purchaseDate: LocalDate,
        totalInstallments: Int,
        startingInstallment: Int,
        amountIsRemainingOnly: Boolean,
    ) -> Unit,
) {
    val creditCards = remember(accounts) {
        accounts.filter { !it.isArchived && it.accountType == AccountType.CREDIT.name }
    }
    val expenseCategories = remember(categories) {
        categories.filter { it.parentId == null && it.kind == CategoryKind.EXPENSE.name }
    }

    var selectedCard by remember(creditCards) { mutableStateOf(creditCards.firstOrNull()) }
    var selectedCategory by remember(expenseCategories) { mutableStateOf(expenseCategories.firstOrNull()) }
    var description by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var totalCountText by remember { mutableStateOf("1") }
    var startingText by remember { mutableStateOf("1") }
    var dateText by remember { mutableStateOf(LocalDate.now(ZoneOffset.ofHours(-3)).toString()) }
    var amountIsRemaining by remember { mutableStateOf(false) }
    var cardExpanded by remember { mutableStateOf(false) }
    var catExpanded by remember { mutableStateOf(false) }

    val amountCents = PtBrNormalizer.parsePositiveMoneyCents(amountText)
    val totalCount = totalCountText.toIntOrNull()?.coerceIn(1, 60)
    val starting = startingText.toIntOrNull()
    val purchaseDate = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()

    val billingConfig = selectedCard?.let { card ->
        CardBillingConfig(
            closingDay = card.closingDay ?: 25,
            dueDay = card.dueDay ?: 5,
            closingDayGoesToNextInvoice = card.closingDayGoesToNextInvoice,
        )
    }

    val previewSchedule = remember(amountCents, totalCount, starting, purchaseDate, billingConfig, amountIsRemaining) {
        if (amountCents != null && totalCount != null && starting != null &&
            starting in 1..totalCount && purchaseDate != null && billingConfig != null
        ) {
            runCatching {
                InstallmentEngine.generateSchedule(
                    totalAmountCents = amountCents,
                    purchaseDate = purchaseDate,
                    totalInstallments = totalCount,
                    startingInstallment = starting,
                    config = billingConfig,
                    amountIsRemainingOnly = amountIsRemaining,
                )
            }.getOrNull().orEmpty()
        } else {
            emptyList()
        }
    }

    val canConfirm = selectedCard != null &&
        selectedCategory != null &&
        description.isNotBlank() &&
        previewSchedule.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Compra parcelada") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                if (creditCards.isEmpty()) {
                    Text(
                        "Cadastre um cartão de crédito em Cofre → Contas e cartões para registrar parcelamentos.",
                        style = JotaTextStyles.body,
                        color = JotaTheme.semantics.warning,
                    )
                } else {
                    ExposedDropdownMenuBox(expanded = cardExpanded, onExpandedChange = { cardExpanded = it }) {
                        OutlinedTextField(
                            value = selectedCard?.let(::formatAccountLabel) ?: "Selecione o cartão",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Cartão") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = cardExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(expanded = cardExpanded, onDismissRequest = { cardExpanded = false }) {
                            creditCards.forEach { card ->
                                DropdownMenuItem(
                                    text = { Text(formatAccountLabel(card)) },
                                    onClick = {
                                        selectedCard = card
                                        cardExpanded = false
                                    },
                                )
                            }
                        }
                    }
                    billingConfig?.let { cfg ->
                        val ruleLabel = if (cfg.closingDayGoesToNextInvoice) {
                            "Compra no dia ${cfg.closingDay} vai para a próxima fatura."
                        } else {
                            "Compra no dia ${cfg.closingDay} entra na fatura atual."
                        }
                        Text(
                            "Fecha dia ${cfg.closingDay} • Vence dia ${cfg.dueDay}. $ruleLabel",
                            style = JotaTextStyles.label,
                            color = JotaTheme.neutrals.textSecondary,
                        )
                    }
                }

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Descrição") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Valor total (ex.: 100,00)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
                    OutlinedTextField(
                        value = totalCountText,
                        onValueChange = { totalCountText = it.filter(Char::isDigit).take(2) },
                        label = { Text("Parcelas") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = startingText,
                        onValueChange = { startingText = it.filter(Char::isDigit).take(2) },
                        label = { Text("Parcela inicial") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                if ((starting ?: 1) > 1) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = amountIsRemaining, onCheckedChange = { amountIsRemaining = it })
                        Text("O valor informado é apenas o saldo restante", style = JotaTextStyles.label)
                    }
                }
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text("Data da compra / 1ª parcela (AAAA-MM-DD)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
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
                if (previewSchedule.isNotEmpty()) {
                    Text("Prévia por fatura", style = JotaTextStyles.label, color = JotaTheme.neutrals.textPrimary)
                    previewSchedule.take(6).forEach { item ->
                        Text(
                            "${item.installmentNumber}/${item.totalInstallments} • Fatura ${PtBrNormalizer.formatYearMonthPtBr(item.invoiceYearMonth.toString())} • " +
                                "${PtBrNormalizer.formatMoneyCents(item.amountCents)} (fecha ${item.closingDate.dayOfMonth}/${item.closingDate.monthValue}, vence ${item.dueDate.dayOfMonth}/${item.dueDate.monthValue})",
                            style = JotaTextStyles.monoMeta,
                            color = JotaTheme.neutrals.textSecondary,
                        )
                    }
                    if (previewSchedule.size > 6) {
                        Text(
                            "+ ${previewSchedule.size - 6} parcela(s) futura(s)",
                            style = JotaTextStyles.label,
                            color = JotaTheme.neutrals.textSecondary,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canConfirm,
                onClick = {
                    val card = selectedCard ?: return@TextButton
                    val cat = selectedCategory ?: return@TextButton
                    val cents = amountCents ?: return@TextButton
                    val date = purchaseDate ?: return@TextButton
                    val count = totalCount ?: return@TextButton
                    val start = starting ?: 1
                    onConfirm(card.id, cat.id, description.trim(), cents, date, count, start, amountIsRemaining)
                },
            ) { Text("Confirmar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InvoicesOverviewSection(
    yearMonth: String,
    hideBalances: Boolean,
    accounts: List<AccountEntity>,
    plans: List<InstallmentPlanEntity>,
    entries: List<InstallmentEntryEntity>,
    transactions: List<TransactionEntity>,
    onNewInstallment: () -> Unit,
    onMarkInvoicePaid: (accountId: String, existingTxId: String?) -> Unit,
    onReconcileEntry: (entryId: String, txId: String) -> Unit,
    onEditFuture: (planId: String, newAmountCents: Long) -> Unit,
    onCancelFuture: (planId: String) -> Unit,
) {
    val neutrals = JotaTheme.neutrals
    val semantics = JotaTheme.semantics
    val planMap = remember(plans) { plans.associateBy { it.id } }
    val creditCards = remember(accounts) { accounts.filter { it.accountType == AccountType.CREDIT.name } }
    val monthEntriesByCard = remember(entries, yearMonth) {
        entries.filter { it.invoiceYearMonth == yearMonth && it.status != InstallmentEntryStatus.CANCELED.name }
            .groupBy { it.accountId }
    }
    var reconcileTarget by remember { mutableStateOf<Pair<String, String?>?>(null) } // accountId to entryId?
    var editPlanTarget by remember { mutableStateOf<InstallmentPlanEntity?>(null) }
    var cancelPlanTarget by remember { mutableStateOf<InstallmentPlanEntity?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Cartões e faturas", style = JotaTextStyles.title, color = neutrals.textPrimary)
            TextButton(onClick = onNewInstallment) { Text("Parcelar") }
        }

        if (creditCards.isEmpty()) {
            Text(
                "Nenhum cartão cadastrado. Adicione em Cofre → Contas e cartões.",
                style = JotaTextStyles.label,
                color = neutrals.textSecondary,
            )
        } else {
            creditCards.forEach { card ->
                val cardEntries = monthEntriesByCard[card.id].orEmpty()
                val plannedCents = cardEntries.filter { it.status == InstallmentEntryStatus.OPEN.name }.sumOf { it.amountCents }
                val paidCents = cardEntries.filter { it.status == InstallmentEntryStatus.PAID.name }.sumOf { it.amountCents }
                val futureCents = entries.filter {
                    it.accountId == card.id &&
                        it.status == InstallmentEntryStatus.OPEN.name &&
                        it.invoiceYearMonth > yearMonth
                }.sumOf { it.amountCents }
                val closingDay = card.closingDay ?: 25
                val dueDay = card.dueDay ?: 5

                Surface(
                    shape = JotaShapes.card,
                    color = neutrals.bgSurface,
                    border = BorderStroke(1.dp, neutrals.borderHairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(JotaSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    ) {
                        Text(formatAccountLabel(card), style = JotaTextStyles.body, color = neutrals.textPrimary)
                        Text(
                            "Fecha dia $closingDay • Vence dia $dueDay",
                            style = JotaTextStyles.label,
                            color = neutrals.textSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text("Previsto", style = JotaTextStyles.label, color = semantics.warning)
                                MoneyText(plannedCents, hideBalances, color = semantics.warning)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Realizado", style = JotaTextStyles.label, color = semantics.income)
                                MoneyText(paidCents, hideBalances, color = semantics.income)
                            }
                        }
                        if (futureCents > 0L) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Compromissos futuros", style = JotaTextStyles.label, color = neutrals.textSecondary)
                                MoneyText(futureCents, hideBalances, style = JotaTextStyles.label, color = neutrals.textSecondary)
                            }
                        }
                        cardEntries.forEach { entry ->
                            val plan = planMap[entry.planId]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "${plan?.description ?: "Parcela"} (${entry.installmentNumber}/${entry.totalInstallments})",
                                        style = JotaTextStyles.label,
                                        color = neutrals.textPrimary,
                                    )
                                    Text(
                                        if (entry.status == InstallmentEntryStatus.PAID.name) "Liquidada" else "Aberta",
                                        style = JotaTextStyles.label,
                                        color = if (entry.status == InstallmentEntryStatus.PAID.name) semantics.income else semantics.warning,
                                    )
                                }
                                MoneyText(entry.amountCents, hideBalances, style = JotaTextStyles.label)
                            }
                            if (plan != null && entry.status == InstallmentEntryStatus.OPEN.name) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(JotaSpacing.xs)) {
                                    TextButton(onClick = { reconcileTarget = card.id to entry.id }) { Text("Conciliar") }
                                    TextButton(onClick = { editPlanTarget = plan }) { Text("Editar futuras") }
                                    TextButton(onClick = { cancelPlanTarget = plan }) {
                                        Text("Cancelar futuras", color = semantics.expense)
                                    }
                                }
                            }
                        }
                        if (plannedCents > 0L) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(JotaSpacing.xs)) {
                                TextButton(onClick = { onMarkInvoicePaid(card.id, null) }) { Text("Pagar fatura") }
                                TextButton(onClick = { reconcileTarget = card.id to null }) { Text("Conciliar fatura") }
                            }
                        }
                    }
                }
            }
        }
    }

    reconcileTarget?.let { (accountId, entryId) ->
        val candidates = remember(transactions) {
            transactions.filter { it.status == "CONFIRMED" }.take(20)
        }
        AlertDialog(
            onDismissRequest = { reconcileTarget = null },
            title = { Text("Conciliar com lançamento existente") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    if (candidates.isEmpty()) {
                        Text("Nenhum lançamento confirmado disponível para conciliação.")
                    } else {
                        candidates.forEach { tx ->
                            TextButton(
                                onClick = {
                                    reconcileTarget = null
                                    if (entryId != null) {
                                        onReconcileEntry(entryId, tx.id)
                                    } else {
                                        onMarkInvoicePaid(accountId, tx.id)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    "${tx.counterpartyRaw} • ${PtBrNormalizer.formatMoneyCents(tx.amountCents)} • ${JotaAppState.formatShortDatePtBr(tx.occurredAtEpochMs)}",
                                    style = JotaTextStyles.label,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { reconcileTarget = null }) { Text("Fechar") }
            },
        )
    }

    editPlanTarget?.let { plan ->
        val planEntries = remember(entries, plan.id) {
            entries.filter { it.planId == plan.id }.map {
                InstallmentEntrySnapshot(
                    status = runCatching { InstallmentEntryStatus.valueOf(it.status) }.getOrDefault(InstallmentEntryStatus.OPEN),
                    amountCents = it.amountCents,
                )
            }
        }
        var newAmountText by remember(plan.id) { mutableStateOf("") }
        val newCents = PtBrNormalizer.parsePositiveMoneyCents(newAmountText)
        val impact = newCents?.let { InstallmentEngine.computeEditImpact(planEntries, it) }

        AlertDialog(
            onDismissRequest = { editPlanTarget = null },
            title = { Text("Editar parcelas futuras") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
                    Text(plan.description, style = JotaTextStyles.body)
                    OutlinedTextField(
                        value = newAmountText,
                        onValueChange = { newAmountText = it },
                        label = { Text("Novo valor por parcela aberta") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (impact != null) {
                        Text(
                            "Preservadas (pagas): ${impact.preservedPaidCount} (${PtBrNormalizer.formatMoneyCents(impact.preservedPaidCents)})\n" +
                                "Futuras alteradas: ${impact.affectedFutureCount} " +
                                "(${PtBrNormalizer.formatMoneyCents(impact.previousFutureCents)} → ${PtBrNormalizer.formatMoneyCents(impact.newFutureCents)})",
                            style = JotaTextStyles.label,
                            color = neutrals.textSecondary,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newCents != null,
                    onClick = {
                        val cents = newCents ?: return@TextButton
                        editPlanTarget = null
                        onEditFuture(plan.id, cents)
                    },
                ) { Text("Aplicar") }
            },
            dismissButton = { TextButton(onClick = { editPlanTarget = null }) { Text("Cancelar") } },
        )
    }

    cancelPlanTarget?.let { plan ->
        val planEntries = remember(entries, plan.id) {
            entries.filter { it.planId == plan.id }.map {
                InstallmentEntrySnapshot(
                    status = runCatching { InstallmentEntryStatus.valueOf(it.status) }.getOrDefault(InstallmentEntryStatus.OPEN),
                    amountCents = it.amountCents,
                )
            }
        }
        val impact = remember(planEntries) { InstallmentEngine.computeEditImpact(planEntries, null) }

        AlertDialog(
            onDismissRequest = { cancelPlanTarget = null },
            title = { Text("Cancelar parcelas futuras?") },
            text = {
                Text(
                    "Parcelas já liquidadas preservadas: ${impact.preservedPaidCount} (${PtBrNormalizer.formatMoneyCents(impact.preservedPaidCents)}).\n" +
                        "Parcelas abertas canceladas: ${impact.affectedFutureCount} (${PtBrNormalizer.formatMoneyCents(impact.previousFutureCents)}).",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        cancelPlanTarget = null
                        onCancelFuture(plan.id)
                    },
                ) { Text("Confirmar", color = semantics.expense) }
            },
            dismissButton = { TextButton(onClick = { cancelPlanTarget = null }) { Text("Voltar") } },
        )
    }
}
