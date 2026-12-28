package br.com.cido.ui.cofre

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import br.com.cido.core.designsystem.theme.*
import br.com.cido.core.vault.manager.VaultRestorePreview
import br.com.cido.ui.state.RestoreDataCounts
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun RestoreConfirmation(
    preview: VaultRestorePreview,
    current: RestoreDataCounts,
    dismiss: () -> Unit,
    saveCurrent: () -> Unit,
    confirm: () -> Unit,
) {
    val semantics = CidoTheme.semantics
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Confirmar restauração") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs)) {
                Text("Os dados atuais serão SUBSTITUÍDOS pelos do backup. Não haverá mesclagem.", color = semantics.warning)
                Text("Backup de " + DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale("pt", "BR"))
                    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(preview.header.createdAtEpochMs)))
                Text("Criado no Cido ${preview.header.appVersion} • dados v${preview.header.schemaVersion}", style = CidoTextStyles.monoMeta)
                Text("Atual → após restaurar", style = CidoTextStyles.label)
                Text("Transações: ${current.transactions} → ${preview.transactionCount}")
                Text("Contas: ${current.accounts} → ${preview.accountCount}")
                Text("Categorias: ${current.categories} → ${preview.categoryCount}")
                Text("Listas: ${current.shoppingSessions} → ${preview.shoppingSessionCount}")
                Text("Itens de compra: ${current.shoppingItems} → ${preview.shoppingItemCount}")
                Text("Orçamentos: ${current.budgets} → ${preview.budgetCount}")
                Text("Metas: ${current.goals} → ${preview.goalCount}")
                Text("Apps bancários: ${current.allowlist} → ${preview.allowlistCount}")
                Text("Preferências e autorizações bancárias do backup também substituirão as atuais. Confira-as depois da restauração.", style = CidoTextStyles.label)
                OutlinedButton(onClick = saveCurrent) { Text("Salvar cópia atual primeiro") }
                Text("Salvar uma cópia retorna a esta confirmação; não inicia a restauração.", style = CidoTextStyles.label)
                if (preview.requiresSchemaMigration) {
                    Text(
                        "O backup será atualizado em uma cópia temporária antes da troca.",
                        style = CidoTextStyles.label,
                        color = semantics.warning,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = confirm) { Text("Autorizar e substituir") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancelar") } },
    )
}
