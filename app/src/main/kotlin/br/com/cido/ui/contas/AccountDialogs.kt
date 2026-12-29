package br.com.cido.ui.contas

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
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.account.AccountIdentifierMasker
import br.com.cido.core.domain.model.AccountType
import br.com.cido.core.domain.notification.BrazilianBankCatalog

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
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                Text(
                    "Tudo fica salvo localmente. Nunca informe número completo do cartão, CVV ou senha bancária.",
                    style = CidoTextStyles.label,
                    color = CidoTheme.neutrals.textSecondary,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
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
                    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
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
                            style = CidoTextStyles.label,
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
