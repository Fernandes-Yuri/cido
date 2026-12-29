package br.com.cido.ui.contas

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.ui.state.CidoUiFormatters
import br.com.cido.ui.state.PaymentReviewController

@Composable
internal fun PaymentReviewDialog(controller: PaymentReviewController, masked: Boolean) {
    val state by controller.state.collectAsStateWithLifecycle()
    if (!state.open) return
    AlertDialog(onDismissRequest = controller::dismiss, title = { Text(state.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.loading || state.writing) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.writing) Text("Salvando. A operação continua se você sair desta tela.")
                if (state.result != null) Text(state.result.orEmpty()) else {
                    Text("Valor " + PtBrNormalizer.formatMoneyCents(state.amountCents, masked = masked))
                    Text("Conta ou cartão")
                    if (state.accounts.isEmpty() && !state.loading) Text("Cadastre uma conta ativa para continuar.")
                    state.accounts.forEach { account ->
                        OutlinedButton(onClick = { controller.selectAccount(account.id) },
                            enabled = !state.writing && !state.fixedAccount, modifier = Modifier.fillMaxWidth()) {
                            Text((if (state.accountId == account.id) "✓ " else "") + account.name +
                                if (account.accountType == "CREDIT_CARD") " · Cartão" else "")
                        }
                    }
                    if (state.accountId == null) Text("Selecione a conta. Contas arquivadas não são usadas automaticamente.")
                    Text("Vincular a lançamento bancário existente")
                    Text("Até 20 lançamentos da mesma conta, valor e direção, em até 3 dias. Confira a descrição e a data: valores iguais podem ser compras diferentes.")
                    if (!state.requireLink) TextButton(onClick = { controller.selectTransaction(null) }, enabled = !state.writing && !state.loading) {
                        Text((if (state.linkedId == null) "✓ " else "") + "Registrar sem vínculo")
                    }
                    state.candidates.forEach { tx ->
                        OutlinedButton(onClick = { controller.selectTransaction(tx.id) }, enabled = !state.writing && !state.loading,
                            modifier = Modifier.fillMaxWidth()) {
                            Text((if (state.linkedId == tx.id) "✓ " else "") + CidoUiFormatters.formatShortDatePtBr(tx.occurredAtEpochMs) +
                                " · " + tx.counterpartyRaw + if (tx.status == "PENDING_REVIEW") " · Para revisar" else "")
                        }
                    }
                    if (!state.loading && state.candidates.isEmpty() && state.accountId != null) Text("Nenhum lançamento compatível encontrado.")
                    if (state.linkedId != null) Text("Ao confirmar, as origens e os itens ficam ligados a esse lançamento. Nenhum valor será somado novamente. A categoria e a data bancárias serão mantidas.")
                    if (!state.requireLink) Text("Pagamento dividido ou parcelado não é registrado aqui. Para parcelas, use Cartões e faturas. Se o banco registrar depois, use Conciliar pagamento nos detalhes da compra ou Revisar duplicatas no Extrato.")
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            if (state.result != null) TextButton(onClick = controller::dismiss) { Text("Concluir") }
            else TextButton(onClick = controller::confirm,
                enabled = !state.loading && !state.writing && state.accountId != null && (!state.requireLink || state.linkedId != null)) {
                Text(if (state.linkedId == null) "Confirmar registro" else "Confirmar vínculo")
            }
        },
        dismissButton = { if (state.result == null) TextButton(onClick = controller::dismiss, enabled = !state.writing) { Text("Voltar") } },
    )
}
