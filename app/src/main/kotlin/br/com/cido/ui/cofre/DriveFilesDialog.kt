package br.com.cido.ui.cofre

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.vault.provider.BackupRemoteRef
import br.com.cido.ui.state.CidoAppState

@Composable
internal fun DriveFilesDialog(refs: List<BackupRemoteRef>, dismiss: () -> Unit, choose: (BackupRemoteRef) -> Unit) {
    val neutrals = CidoTheme.neutrals
        AlertDialog(
            onDismissRequest = { dismiss() },
            title = { Text("Backups no Google Drive") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs)) {
                    refs.forEach { ref ->
                        val dateLabel = ref.modifiedAtEpochMs?.let(CidoAppState::formatShortDatePtBr) ?: "Data desconhecida"
                        val sizeKb = ref.byteSize?.let { "${it / 1024L} KB" }.orEmpty()
                        OutlinedButton(
                            onClick = {
                                dismiss()
                                choose(ref)
                            },
                            shape = CidoShapes.control,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = CidoSpacing.minTouchTarget),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(ref.fileName, style = CidoTextStyles.body, maxLines = 1)
                                Text(
                                    listOfNotNull(dateLabel, sizeKb.takeIf { it.isNotEmpty() }).joinToString(" • "),
                                    style = CidoTextStyles.label,
                                    color = neutrals.textSecondary,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { dismiss() }) { Text("Fechar") }
            },
        )
}
