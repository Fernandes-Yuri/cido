package br.com.cido.ui.contas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import br.com.cido.core.data.importing.ImportLimits
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.domain.account.AccountIdentifierMasker
import br.com.cido.core.domain.account.AccountMatchResult
import br.com.cido.ui.state.CidoUiFormatters
import br.com.cido.ui.state.StatementImportController
import br.com.cido.ui.state.StatementImportPhase
import br.com.cido.ui.state.StatementImportState

@Composable
internal fun StatementImportDialogs(controller: StatementImportController, state: StatementImportState, accounts: List<AccountEntity>) {
    if (state.phase == StatementImportPhase.IDLE) return
    val active = accounts.filterNot { it.isArchived }
    LaunchedEffect(state.phase, state.kind, active) {
        if (state.phase == StatementImportPhase.CONFIGURING && state.kind == "CSV" && state.accountId == null) {
            active.firstOrNull()?.let { controller.setAccount(it.id) }
        }
    }
    val busy = state.phase in setOf(StatementImportPhase.READING, StatementImportPhase.ANALYZING, StatementImportPhase.WRITING)
    val title = when (state.phase) {
        StatementImportPhase.RESUME -> "Retomar importação ${state.kind}"
        StatementImportPhase.CONFIGURING -> "Configurar ${state.kind}"
        StatementImportPhase.READY -> "Prévia da importação ${state.kind}"
        StatementImportPhase.SUCCESS -> "Resultado da importação"
        StatementImportPhase.CANCELLED -> "Importação interrompida"
        StatementImportPhase.ERROR -> "Confira a importação"
        else -> "Processando ${state.kind}"
    }
    AlertDialog(
        onDismissRequest = { if (busy) controller.cancel() else controller.reset() },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                state.message?.let { Text(it) }
                when (state.phase) {
                    StatementImportPhase.RESUME -> Text("A referência e suas escolhas foram preservadas. Releia o arquivo e confira uma nova prévia antes de confirmar. Nenhum conteúdo de extrato foi guardado no estado da tela.")
                    StatementImportPhase.READING -> { Text("Lendo arquivo com limites de tamanho e codificação..."); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    StatementImportPhase.ANALYZING -> { Text("Conferindo datas, contas e duplicatas existentes..."); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    StatementImportPhase.WRITING -> {
                        Text("Processando ${state.processed} de ${state.total} lançamentos...")
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("A gravação é de todo o lote. Se interromper perto da conclusão, confira o extrato antes de repetir.", style = CidoTextStyles.label)
                    }
                    StatementImportPhase.CONFIGURING -> {
                        Text(ImportLimits.DESCRIPTION, style = CidoTextStyles.label)
                        state.ofx?.let { ofx ->
                            Text("${ofx.parsed.rows.size} válidos • ${ofx.parsed.skippedRows} rejeitados • ${ofx.encoding}")
                            val match = ofx.matchResult
                            Text(when (match) {
                                is AccountMatchResult.Matched -> match.reason
                                is AccountMatchResult.Ambiguous -> "${match.reason} Escolha a conta."
                                is AccountMatchResult.Unmatched -> "${match.reason} Escolha a conta de destino."
                            })
                            AccountIdentifierMasker.maskExternalRef(ofx.parsed.accountId)?.let { Text("Identificador: $it") }
                        }
                        ImportChoice("Conta de destino / padrão", state.accountId.orEmpty(),
                            active.map { it.id to formatAccountLabel(it) }, controller::setAccount)
                        if (active.isEmpty()) Text("Cadastre ou reative uma conta antes de importar.")
                        state.csv?.let { csv ->
                            val mapping = state.mapping
                            Text("${csv.inspection.totalLines} registros após a primeira linha • ${csv.encoding}")
                            Text("Confira os nomes das colunas antes de abrir a prévia.", style = CidoTextStyles.label)
                            val columns = csv.inspection.headers.mapIndexed { index, label -> index to "${index + 1} — ${label.take(70)}" }
                            val optional = listOf(-1 to "Não usar") + columns
                            ImportChoice("Coluna da data", mapping.dateColumn, columns) { controller.setMapping(mapping.copy(dateColumn = it)) }
                            ImportChoice("Coluna da descrição", mapping.descriptionColumn, columns) { controller.setMapping(mapping.copy(descriptionColumn = it)) }
                            ImportChoice("Coluna do valor", mapping.amountColumn, columns) { controller.setMapping(mapping.copy(amountColumn = it)) }
                            ImportChoice("Coluna de entrada/saída", mapping.directionColumn ?: -1, optional) { controller.setMapping(mapping.copy(directionColumn = it.takeIf { n -> n >= 0 })) }
                            ImportChoice("Coluna do identificador da operação", mapping.externalIdColumn ?: -1, optional) { controller.setMapping(mapping.copy(externalIdColumn = it.takeIf { n -> n >= 0 })) }
                            ImportChoice("Coluna de conta/cartão", mapping.accountIdentifierColumn ?: -1, optional) { controller.setMapping(mapping.copy(accountIdentifierColumn = it.takeIf { n -> n >= 0 })) }
                            ImportChoice("Registros iniciais para ignorar", mapping.skipRows, (0..100).map { it to "$it" }) {
                                controller.setMapping(mapping.copy(skipRows = it))
                            }
                            ImportChoice("Formato da data", mapping.dateFormat,
                                listOf("dd/MM/yyyy" to "Dia/mês/ano", "yyyy-MM-dd" to "Ano-mês-dia", "MM/dd/yyyy" to "Mês/dia/ano")) {
                                controller.setMapping(mapping.copy(dateFormat = it))
                            }
                            ImportChoice("Separador decimal", mapping.decimalSeparator,
                                listOf(',' to "Vírgula: 45,90", '.' to "Ponto: 45.90")) { controller.setMapping(mapping.copy(decimalSeparator = it)) }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(mapping.hasHeader, { controller.setMapping(mapping.copy(hasHeader = it)) })
                                Text("Primeiro registro é cabeçalho")
                            }
                            Text("Contas ambíguas ou não reconhecidas usam a conta padrão e ficam para revisão.", style = CidoTextStyles.label)
                        }
                    }
                    StatementImportPhase.READY -> state.estimate?.let { estimate ->
                        Text("Período: ${CidoUiFormatters.formatShortDatePtBr(estimate.firstEpochMs)} a ${CidoUiFormatters.formatShortDatePtBr(estimate.lastEpochMs)}")
                        Text("${estimate.validRows} válidos • ${estimate.rejectedRows} rejeitados")
                        Text("${estimate.newCandidates} novos estimados • ${estimate.exactDuplicates} duplicados exatos estimados")
                        Text("${estimate.accountReviews} com conta para revisar • ${estimate.encoding}")
                        estimate.byAccount.forEach { (id, count) ->
                            Text("${accounts.firstOrNull { it.id == id }?.let(::formatAccountLabel) ?: "Conta indisponível"}: $count lançamento(s)")
                        }
                        Text("A prévia é uma estimativa. Duplicatas prováveis e regras são recalculadas ao gravar; outros dados podem mudar até a confirmação.", style = CidoTextStyles.label)
                    }
                    StatementImportPhase.SUCCESS -> state.result?.let { result ->
                        Text("${result.inserted} inseridos")
                        Text("${result.discardedExact} duplicados exatos descartados")
                        Text("${result.skippedInvalid} rejeitados por dados inválidos")
                        Text("${result.probableDuplicates} lançamentos para revisar")
                    }
                    else -> Unit
                }
            }
        },
        confirmButton = {
            when (state.phase) {
                StatementImportPhase.RESUME -> TextButton(onClick = controller::read) { Text("Reler arquivo") }
                StatementImportPhase.CONFIGURING -> TextButton(onClick = controller::analyze,
                    enabled = active.any { it.id == state.accountId }) { Text("Ver prévia") }
                StatementImportPhase.READY -> TextButton(onClick = controller::confirm) { Text("Confirmar importação") }
                StatementImportPhase.ERROR -> {
                    if (state.csv != null || state.ofx != null) TextButton(onClick = controller::backToConfiguration) { Text("Rever escolhas") }
                    else TextButton(onClick = controller::read) { Text("Tentar ler novamente") }
                }
                StatementImportPhase.SUCCESS, StatementImportPhase.CANCELLED -> TextButton(onClick = controller::reset) { Text("Fechar") }
                else -> Unit
            }
        },
        dismissButton = {
            if (busy) TextButton(onClick = controller::cancel) { Text("Cancelar") }
            else if (state.phase == StatementImportPhase.READY) TextButton(onClick = controller::backToConfiguration) { Text("Voltar às escolhas") }
            else if (state.phase != StatementImportPhase.SUCCESS && state.phase != StatementImportPhase.CANCELLED) {
                TextButton(onClick = controller::reset) { Text("Cancelar") }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> ImportChoice(label: String, selected: T, options: List<Pair<T, String>>, change: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded, { expanded = it }) {
        OutlinedTextField(value = options.firstOrNull { it.first == selected }?.second ?: "Selecione",
            onValueChange = {}, readOnly = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable))
        ExposedDropdownMenu(expanded, { expanded = false }) {
            options.forEach { (value, title) -> DropdownMenuItem(text = { Text(title) }, onClick = { change(value); expanded = false }) }
        }
    }
}
