package br.com.jotta.ui.contas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import br.com.jotta.core.data.importing.CsvImportMapping
import br.com.jotta.core.data.local.entity.AccountEntity
import br.com.jotta.core.designsystem.theme.JotaSpacing
import br.com.jotta.core.designsystem.theme.JotaTextStyles
import br.com.jotta.core.designsystem.theme.JotaTheme
import br.com.jotta.core.domain.account.AccountIdentifierMasker
import br.com.jotta.core.domain.account.AccountMatchResult
import br.com.jotta.core.domain.model.AccountType
import br.com.jotta.core.domain.notification.BrazilianBankCatalog
import br.com.jotta.ui.state.PendingCsvImport
import br.com.jotta.ui.state.PendingOfxImport

fun formatAccountLabel(account: AccountEntity): String {
    val maskedCard = AccountIdentifierMasker.maskLastFour(account.lastFour)
    val maskedRef = AccountIdentifierMasker.maskExternalRef(account.externalAccountRef)
    val suffix = listOfNotNull(maskedCard, if (maskedCard == null) maskedRef else null).joinToString(" ")
    val archivedTag = if (account.isArchived) " (Arquivada)" else ""
    return listOfNotNull(
        account.name + archivedTag,
        suffix.takeIf { it.isNotEmpty() },
    ).joinToString(" · ")
}

fun accountTypeLabel(type: AccountType): String = when (type) {
    AccountType.CHECKING -> "Conta"
    AccountType.CREDIT -> "Cartão"
    AccountType.CASH -> "Dinheiro"
    AccountType.WALLET -> "Carteira"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AccountEditorDialog(
    existing: AccountEntity?,
    availableParents: List<AccountEntity>,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        accountType: AccountType,
        bankId: String?,
        bankCode: String?,
        externalAccountRef: String?,
        lastFour: String?,
        parentAccountId: String?,
        closingDay: Int?,
        dueDay: Int?,
        closingDayGoesToNextInvoice: Boolean,
    ) -> Unit,
) {
    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var accountType by remember(existing?.id) {
        mutableStateOf(
            existing?.accountType?.let { runCatching { AccountType.valueOf(it) }.getOrNull() }
                ?: AccountType.CHECKING,
        )
    }
    var selectedBankId by remember(existing?.id) { mutableStateOf(existing?.bankId) }
    var bankCode by remember(existing?.id) { mutableStateOf(existing?.bankCode.orEmpty()) }
    var externalRef by remember(existing?.id) { mutableStateOf(existing?.externalAccountRef.orEmpty()) }
    var lastFour by remember(existing?.id) { mutableStateOf(existing?.lastFour.orEmpty()) }
    var parentId by remember(existing?.id) { mutableStateOf(existing?.parentAccountId) }
    var closingDayText by remember(existing?.id) { mutableStateOf(existing?.closingDay?.toString().orEmpty()) }
    var dueDayText by remember(existing?.id) { mutableStateOf(existing?.dueDay?.toString().orEmpty()) }
    var closingGoesNext by remember(existing?.id) { mutableStateOf(existing?.closingDayGoesToNextInvoice ?: true) }
    var bankMenuExpanded by remember { mutableStateOf(false) }
    var parentMenuExpanded by remember { mutableStateOf(false) }

    val digitsOnlyLastFour = lastFour.filter { it.isDigit() }
    val lastFourValid = lastFour.isBlank() || digitsOnlyLastFour.length == 4
    val parsedClosingDay = closingDayText.toIntOrNull()?.takeIf { it in 1..31 }
    val parsedDueDay = dueDayText.toIntOrNull()?.takeIf { it in 1..31 }
    val billingValid = accountType != AccountType.CREDIT ||
        ((closingDayText.isBlank() || parsedClosingDay != null) && (dueDayText.isBlank() || parsedDueDay != null))
    val canSave = name.isNotBlank() && lastFourValid && billingValid
    val selectedBankLabel = BrazilianBankCatalog.ALL.firstOrNull { it.id == selectedBankId }?.displayName ?: "Nenhum"
    val eligibleParents = remember(availableParents, existing?.id) {
        availableParents.filter {
            !it.isArchived && it.id != existing?.id && it.accountType != AccountType.CREDIT.name
        }
    }
    val selectedParentLabel = eligibleParents.firstOrNull { it.id == parentId }?.name ?: "Nenhuma"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Nova conta ou cartão" else "Editar conta ou cartão") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                Text(
                    "Tudo fica salvo localmente. Nunca informe número completo do cartão, CVV ou senha bancária.",
                    style = JotaTextStyles.label,
                    color = JotaTheme.neutrals.textSecondary,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    AccountType.entries.forEach { type ->
                        FilterChip(
                            selected = accountType == type,
                            onClick = { accountType = type },
                            label = { Text(accountTypeLabel(type)) },
                        )
                    }
                }
                ExposedDropdownMenuBox(expanded = bankMenuExpanded, onExpandedChange = { bankMenuExpanded = it }) {
                    OutlinedTextField(
                        value = selectedBankLabel,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Banco (opcional)") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = bankMenuExpanded) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(expanded = bankMenuExpanded, onDismissRequest = { bankMenuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Nenhum") },
                            onClick = {
                                selectedBankId = null
                                bankMenuExpanded = false
                            },
                        )
                        BrazilianBankCatalog.ALL.forEach { bank ->
                            DropdownMenuItem(
                                text = { Text(bank.displayName) },
                                onClick = {
                                    selectedBankId = bank.id
                                    bankMenuExpanded = false
                                },
                            )
                        }
                    }
                }
                if (accountType == AccountType.CREDIT) {
                    OutlinedTextField(
                        value = lastFour,
                        onValueChange = { raw -> lastFour = raw.filter { it.isDigit() }.take(4) },
                        label = { Text("Final do cartão (4 dígitos)") },
                        singleLine = true,
                        isError = !lastFourValid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        supportingText = {
                            if (!lastFourValid) Text("Informe exatamente 4 dígitos ou deixe em branco.")
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
                        OutlinedTextField(
                            value = closingDayText,
                            onValueChange = { raw -> closingDayText = raw.filter { it.isDigit() }.take(2) },
                            label = { Text("Fechamento (1–31)") },
                            singleLine = true,
                            isError = closingDayText.isNotBlank() && parsedClosingDay == null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = dueDayText,
                            onValueChange = { raw -> dueDayText = raw.filter { it.isDigit() }.take(2) },
                            label = { Text("Vencimento (1–31)") },
                            singleLine = true,
                            isError = dueDayText.isNotBlank() && parsedDueDay == null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(checked = closingGoesNext, onCheckedChange = { closingGoesNext = it })
                        Text(
                            "Compra no dia do fechamento entra na próxima fatura",
                            style = JotaTextStyles.label,
                        )
                    }
                    if (eligibleParents.isNotEmpty()) {
                        ExposedDropdownMenuBox(
                            expanded = parentMenuExpanded,
                            onExpandedChange = { parentMenuExpanded = it },
                        ) {
                            OutlinedTextField(
                                value = selectedParentLabel,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Conta vinculada (opcional)") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = parentMenuExpanded) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                            )
                            ExposedDropdownMenu(
                                expanded = parentMenuExpanded,
                                onDismissRequest = { parentMenuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Nenhuma") },
                                    onClick = {
                                        parentId = null
                                        parentMenuExpanded = false
                                    },
                                )
                                eligibleParents.forEach { parent ->
                                    DropdownMenuItem(
                                        text = { Text(parent.name) },
                                        onClick = {
                                            parentId = parent.id
                                            parentMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = bankCode,
                        onValueChange = { raw -> bankCode = raw.filter { it.isDigit() }.take(4) },
                        label = { Text("Código do banco (OFX, ex.: 341)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = externalRef,
                        onValueChange = { externalRef = it },
                        label = { Text("Identificador da conta (OFX/CSV, opcional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    onSave(
                        name.trim(),
                        accountType,
                        selectedBankId,
                        bankCode.takeIf { it.isNotBlank() },
                        externalRef.takeIf { it.isNotBlank() },
                        digitsOnlyLastFour.takeIf { it.length == 4 },
                        parentId,
                        if (accountType == AccountType.CREDIT) parsedClosingDay else null,
                        if (accountType == AccountType.CREDIT) parsedDueDay else null,
                        closingGoesNext,
                    )
                },
            ) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfxImportReviewDialog(
    preview: PendingOfxImport,
    activeAccounts: List<AccountEntity>,
    onDismiss: () -> Unit,
    onConfirm: (accountId: String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var selectedAccount by remember(preview) {
        mutableStateOf(
            preview.suggestedAccountId?.let { id -> activeAccounts.firstOrNull { it.id == id } }
                ?: if (preview.matchResult is AccountMatchResult.Matched) activeAccounts.firstOrNull() else null,
        )
    }
    val maskedRef = AccountIdentifierMasker.maskExternalRef(preview.parsed.accountId)
    val statusText = when (val match = preview.matchResult) {
        is AccountMatchResult.Matched -> match.reason
        is AccountMatchResult.Ambiguous -> "${match.reason} Escolha a conta antes de confirmar."
        is AccountMatchResult.Unmatched -> "${match.reason} Escolha a conta de destino."
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Confirmar importação OFX") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
                Text("${preview.parsed.rows.size} lançamentos encontrados.", style = JotaTextStyles.body)
                if (!preview.parsed.bankId.isNullOrBlank() || maskedRef != null) {
                    Text(
                        listOfNotNull(
                            preview.parsed.bankId?.let { "Banco: $it" },
                            maskedRef?.let { "Conta: $it" },
                        ).joinToString(" • "),
                        style = JotaTextStyles.monoMeta,
                        color = JotaTheme.neutrals.textSecondary,
                    )
                }
                Text(
                    statusText,
                    style = JotaTextStyles.label,
                    color = if (preview.matchResult is AccountMatchResult.Matched) {
                        JotaTheme.semantics.income
                    } else {
                        JotaTheme.semantics.warning
                    },
                )
                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                    OutlinedTextField(
                        value = selectedAccount?.let(::formatAccountLabel) ?: "Selecione a conta",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Conta de destino") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        activeAccounts.forEach { acc ->
                            DropdownMenuItem(
                                text = { Text(formatAccountLabel(acc)) },
                                onClick = {
                                    selectedAccount = acc
                                    expanded = false
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selectedAccount != null,
                onClick = { selectedAccount?.let { onConfirm(it.id) } },
            ) { Text("Importar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CsvImportReviewDialog(
    preview: PendingCsvImport,
    activeAccounts: List<AccountEntity>,
    onDismiss: () -> Unit,
    onConfirm: (mapping: CsvImportMapping, fallbackAccountId: String) -> Unit,
) {
    val headers = preview.inspection.headers
    var accountExpanded by remember { mutableStateOf(false) }
    var colExpanded by remember { mutableStateOf(false) }
    var selectedAccount by remember(preview) { mutableStateOf(activeAccounts.firstOrNull()) }
    var accountColumn by remember(preview) { mutableStateOf<Int?>(null) }

    val selectedColLabel = accountColumn?.let { idx ->
        headers.getOrNull(idx)?.let { "$idx — $it" } ?: "Coluna $idx"
    } ?: "Nenhuma (usar conta selecionada)"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Confirmar importação CSV") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                Text(
                    "${preview.inspection.totalLines} linha(s) encontrada(s) • separador '${preview.inspection.delimiter}'.",
                    style = JotaTextStyles.body,
                )
                if (headers.isNotEmpty()) {
                    ExposedDropdownMenuBox(expanded = colExpanded, onExpandedChange = { colExpanded = it }) {
                        OutlinedTextField(
                            value = selectedColLabel,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Coluna de conta/cartão (opcional)") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = colExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(expanded = colExpanded, onDismissRequest = { colExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text("Nenhuma (usar conta selecionada)") },
                                onClick = {
                                    accountColumn = null
                                    colExpanded = false
                                },
                            )
                            headers.forEachIndexed { idx, label ->
                                DropdownMenuItem(
                                    text = { Text("$idx — $label") },
                                    onClick = {
                                        accountColumn = idx
                                        colExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                ExposedDropdownMenuBox(expanded = accountExpanded, onExpandedChange = { accountExpanded = it }) {
                    OutlinedTextField(
                        value = selectedAccount?.let(::formatAccountLabel) ?: "Selecione a conta",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Conta padrão (se não identificada)") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = accountExpanded) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(expanded = accountExpanded, onDismissRequest = { accountExpanded = false }) {
                        activeAccounts.forEach { acc ->
                            DropdownMenuItem(
                                text = { Text(formatAccountLabel(acc)) },
                                onClick = {
                                    selectedAccount = acc
                                    accountExpanded = false
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selectedAccount != null,
                onClick = {
                    val acc = selectedAccount ?: return@TextButton
                    onConfirm(
                        CsvImportMapping(
                            dateColumn = 0,
                            descriptionColumn = 1,
                            amountColumn = 2,
                            directionColumn = 3.takeIf { headers.size > 3 },
                            accountIdentifierColumn = accountColumn,
                            delimiter = preview.inspection.delimiter,
                            decimalSeparator = if (preview.inspection.delimiter == ';') ',' else '.',
                            dateFormat = "dd/MM/yyyy",
                        ),
                        acc.id,
                    )
                },
            ) { Text("Importar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
