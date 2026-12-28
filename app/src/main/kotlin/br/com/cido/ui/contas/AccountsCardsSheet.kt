package br.com.cido.ui.contas

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.domain.model.AccountType
import br.com.cido.core.designsystem.components.CidoSurfaceCard
import br.com.cido.core.designsystem.theme.*
import br.com.cido.ui.state.ResumoViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AccountsCardsSheet(viewModel: ResumoViewModel, allAccounts: List<AccountEntity>, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val neutrals = CidoTheme.neutrals
    var showAccountEditor by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<AccountEntity?>(null) }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Contas e cartões", style = CidoTextStyles.title, color = neutrals.textPrimary)
                        TextButton(onClick = {
                            editingAccount = null
                            showAccountEditor = true
                        }) { Text("Adicionar") }
                    }
                    Text(
                        "Cadastro 100% offline. Identificadores aparecem mascarados e o histórico é preservado ao arquivar.",
                        style = CidoTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                }
            }

            items(allAccounts, key = { "acc_${it.id}" }) { account ->
                val parentName = account.parentAccountId?.let { pid -> allAccounts.firstOrNull { it.id == pid }?.name }
                val typeLabel = runCatching { accountTypeLabel(AccountType.valueOf(account.accountType)) }.getOrDefault("Conta")
                CidoSurfaceCard {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    ) {
                        Text(
                            formatAccountLabel(account),
                            style = CidoTextStyles.body,
                            color = if (account.isArchived) neutrals.textSecondary else neutrals.textPrimary,
                        )
                        val subtitle = listOfNotNull(
                            typeLabel,
                            parentName?.let { "Vinculado a $it" },
                        ).joinToString(" • ")
                        Text(subtitle, style = CidoTextStyles.label, color = neutrals.textSecondary)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                        ) {
                            TextButton(onClick = {
                                editingAccount = account
                                showAccountEditor = true
                            }) { Text("Editar") }
                            TextButton(onClick = {
                                scope.launch { viewModel.setAccountArchived(account.id, !account.isArchived) }
                            }) { Text(if (account.isArchived) "Reativar" else "Arquivar") }
                        }
                    }
                }
            }

        }
    }
    if (showAccountEditor) {
        AccountEditorDialog(
            existing = editingAccount,
            availableParents = allAccounts,
            onDismiss = {
                showAccountEditor = false
                editingAccount = null
            },
            onSave = { name, type, bankId, bankCode, extRef, lastFour, parentId, closingDay, dueDay, closingGoesNext ->
                val targetId = editingAccount?.id
                showAccountEditor = false
                editingAccount = null
                scope.launch {
                    runCatching {
                        viewModel.saveAccount(
                            existingId = targetId,
                            name = name,
                            accountType = type,
                            bankId = bankId,
                            bankCode = bankCode,
                            externalAccountRef = extRef,
                            lastFour = lastFour,
                            parentAccountId = parentId,
                            closingDay = closingDay,
                            dueDay = dueDay,
                            closingDayGoesToNextInvoice = closingGoesNext,
                        )
                    }.onFailure { err ->
                        viewModel.showMessage(err.message ?: "Não foi possível salvar a conta.")
                    }
                }
            },
        )
    }

}
