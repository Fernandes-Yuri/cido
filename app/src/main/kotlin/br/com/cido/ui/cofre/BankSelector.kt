package br.com.cido.ui.cofre

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.domain.notification.BrazilianBankCatalog
import br.com.cido.core.domain.notification.BrazilianBankDescriptor

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddAllowlistAppDialog(
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
    onSaveBank: (BrazilianBankDescriptor) -> Unit,
) {
    var packageName by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    var selectedBank by remember { mutableStateOf<BrazilianBankDescriptor?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adicionar app bancário") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Buscar por nome") },
                    singleLine = true,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    BrazilianBankCatalog.ALL.filter { it.displayName.contains(search.trim(), ignoreCase = true) }.forEach { bank ->
                        FilterChip(
                            selected = selectedBank?.id == bank.id,
                            onClick = {
                                advanced = false
                                selectedBank = bank
                                label = bank.displayName
                                packageName = bank.primaryPackage
                            },
                            label = { Text(bank.displayName) },
                        )
                    }
                }
                TextButton(onClick = {
                    advanced = !advanced
                    selectedBank = null
                    label = ""
                    packageName = ""
                }) { Text("Não encontrou seu banco?") }
                if (advanced) {
                    OutlinedTextField(
                        value = label,
                        onValueChange = {
                            label = it
                            selectedBank = null
                        },
                        label = { Text("Nome (ex.: Meu Banco)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = packageName,
                        onValueChange = {
                            packageName = it
                            selectedBank = null
                        },
                        label = { Text("Pacote (ex.: br.com.banco.app)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = packageName.isNotBlank() && label.isNotBlank(),
                onClick = {
                    val bank = selectedBank
                    if (bank != null) {
                        onSaveBank(bank)
                    } else {
                        onSave(packageName.trim(), label.trim())
                    }
                },
            ) {
                Text("Salvar")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
