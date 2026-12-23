package br.com.cido.ui.cofre

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import br.com.cido.core.designsystem.theme.*
import br.com.cido.core.vault.manager.PreparedVaultRestore

@Composable
internal fun RestoreConfirmation(prepared: PreparedVaultRestore, dismiss: () -> Unit, confirm: () -> Unit) {
    val semantics = CidoTheme.semantics
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Confirmar restauração") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs)) {
                Text("Backup validado com sucesso.")
                Text("Transações: ${prepared.preview.transactionCount}")
                Text("Listas / Itens de compra: ${prepared.preview.shoppingSessionCount} / ${prepared.preview.shoppingItemCount}")
                Text("Orçamentos / Metas: ${prepared.preview.budgetCount} / ${prepared.preview.goalCount}")
                Text("Notificações de bancos: ${prepared.preview.allowlistCount}")
                Text("Contas: ${prepared.preview.accountCount} • Categorias: ${prepared.preview.categoryCount}")
                Text("Versão dos dados: ${prepared.preview.header.schemaVersion}", style = CidoTextStyles.monoMeta)
                if (prepared.preview.requiresSchemaMigration) {
                    Text(
                        "O backup será atualizado em uma cópia temporária antes da troca.",
                        style = CidoTextStyles.label,
                        color = semantics.warning,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = confirm) { Text("Restaurar agora") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancelar") } },
    )
}
