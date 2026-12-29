package br.com.cido.ui.extrato

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.repository.Purchase
import br.com.cido.core.data.repository.PurchaseEdit
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.price.FreshProduceCatalog
import br.com.cido.core.domain.price.ProductIdentityParser
import br.com.cido.core.domain.price.ProductNameConfidence
import br.com.cido.ui.state.PurchaseItemDraft
import br.com.cido.core.domain.receipt.ParsedFullReceipt
import br.com.cido.core.domain.receipt.StitchWarning
import java.math.BigDecimal
import kotlinx.coroutines.launch

private val modes = mapOf("REGULAR" to "Varejo", "WHOLESALE" to "Atacado", "CLUB" to "Clube", "STORE_CARD" to "Cartão")
private fun decimal(value: Long, scale: Int) = BigDecimal.valueOf(value, scale).toPlainString().replace('.', ',')
private fun milli(text: String) = runCatching {
    BigDecimal(text.replace(',', '.')).movePointRight(3).longValueExact()
}.getOrNull()?.takeIf { it in 1L..999999999L }

@Composable
internal fun PurchaseDialog(
    initial: Purchase,
    masked: Boolean,
    onChangePurchase: suspend (Purchase, String?, PurchaseEdit?) -> Unit,
    onReloadPurchase: suspend (String) -> Purchase?,
    close: () -> Unit,
    onSyncReceipt: (String) -> Unit,
    onReconcilePayment: (String) -> Unit,
) {
    var purchase by remember(initial) { mutableStateOf(initial) }
    val session = purchase.session
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<ShoppingSessionItemEntity?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    fun money(n: Long) = PtBrNormalizer.formatMoneyCents(n, masked = masked)
    fun change(edit: PurchaseEdit?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                onChangePurchase(purchase, target?.id, edit)
                purchase = requireNotNull(onReloadPurchase(requireNotNull(session.transactionId)))
                editing = false
                error = false
            } catch (_: Exception) {
                error = true
            } finally {
                busy = false
            }
        }
    }
    if (editing) {
        ItemEditor(target, busy, error, session.reconciledAt != null, purchase.items.size > 1,
            { editing = false; error = false }, ::change)
        return
    }
    AlertDialog(onDismissRequest = close, title = { Text(session.storeName ?: "Compra de mercado") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Subtotal " + money(session.subtotalCents ?: session.totalCents))
                Text("Descontos " + money(session.totalDiscountCents))
                Text("Valor pago " + money(session.paidTotalCents ?: session.totalCents), style = MaterialTheme.typography.titleMedium)
                Text(when (session.reconciliationStatus) {
                    "MATCHED" -> "Conferida"
                    "ADJUSTED" -> "Ajustada pela nota"
                    "DISCREPANCY" -> "Divergência na nota"
                    else -> "Sem conciliação"
                })
                Button(onClick = {
                    val txId = session.transactionId
                    close()
                    if (txId != null) onSyncReceipt(txId)
                }) { Text("Sincronizar com nota fiscal") }
                TextButton(onClick = {
                    session.transactionId?.let(onReconcilePayment)
                    close()
                }) { Text("Conciliar pagamento") }
                TextButton(onClick = { target = null; editing = true }) { Text("Adicionar item manualmente") }
                purchase.items.forEach { item ->
                    HorizontalDivider()
                    Text(item.label, style = MaterialTheme.typography.titleSmall)
                    item.brandRaw?.let { Text(it) }
                    if (item.nameConfidence == "LOW_CONFIDENCE") {
                        Text("Revisar nome", color = MaterialTheme.colorScheme.error)
                        Text(
                            "Sigla nova neste mercado — toque para nomear para próximas compras",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { target = item; editing = true },
                        )
                    }
                    Text((modes[item.priceKind] ?: "Varejo") + (item.programName?.let { " · $it" } ?: ""))
                    Text(br.com.cido.core.domain.price.formatQuantity(item.quantityMilli, item.isPerKg) +
                        " × " + money(item.unitPriceCents) + " = " + money(item.lineTotalCents))
                    Text(stateLabel(item.reconciliationState))
                    TextButton(onClick = { target = item; editing = true }) { Text("Editar item") }
                }
            }
        }, confirmButton = { TextButton(onClick = close) { Text("Fechar") } })
}

private fun stateLabel(state: String) = when (state) {
    "MATCHED" -> "Preço conferido"
    "ADDED_FROM_RECEIPT" -> "Adicionado pela nota"
    "DISCOUNTED_AT_SUBTOTAL" -> "Desconto no subtotal"
    "PRICE_DISCREPANCY" -> "Preço maior no caixa. Confira a etiqueta e a ativação do CPF ou app."
    else -> "Não conferido"
}

@Composable
internal fun ReconciliationDialog(
    purchase: Purchase,
    original: ParsedFullReceipt,
    key: String?,
    masked: Boolean,
    onApplyReceipt: suspend (Purchase, ParsedFullReceipt, String?) -> Unit,
    close: () -> Unit,
    applied: () -> Unit,
    stitchWarnings: List<StitchWarning> = emptyList(),
    onCaptureNextSegment: (() -> Unit)? = null,
) {
    var receipt by remember(original) { mutableStateOf(original) }
    val matches = remember(receipt) { purchase.preview(receipt) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    fun money(n: Long) = PtBrNormalizer.formatMoneyCents(n, masked = masked)
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("Conferir nota fiscal") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(purchase.session.storeName.orEmpty())
                Text("Registrado " + money(purchase.session.totalCents))
                Text("Subtotal " + money(receipt.subtotalCents))
                Text("Descontos nos produtos " + money(receipt.itemDiscountsTotalCents))
                Text("Desconto no subtotal " + money(receipt.subtotalDiscountCents))
                receipt.payableTotalCents?.let { paid ->
                    val delta = paid - purchase.session.totalCents
                    Text(when {
                        masked -> "Diferença oculta"
                        delta == 0L -> "Mesmo valor da compra"
                        delta > 0L -> money(delta) + " a mais no caixa"
                        else -> money(-delta) + " a menos no caixa"
                    }, style = MaterialTheme.typography.titleMedium)
                }
                Text(receipt.payableTotalCents?.let { "Valor a pagar " + money(it) } ?: "Total ausente. Escaneie novamente.")
                if (!receipt.isTotalReconciled) {
                    Text("A soma dos itens difere do total da nota.", color = MaterialTheme.colorScheme.error)
                }
                stitchWarnings.forEach { warning ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = warning.message,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
                if (onCaptureNextSegment != null) {
                    OutlinedButton(onClick = onCaptureNextSegment, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text("+ Fotografar próximo trecho")
                    }
                }
                matches.forEachIndexed { index, match ->
                    val line = match.line
                    HorizontalDivider()
                    if (ProductNameConfidence.evaluate(line.rawDescription, line.identity.brandRaw) == ProductNameConfidence.LOW_CONFIDENCE) {
                        Text("Revisar nome", color = MaterialTheme.colorScheme.error)
                        Text(
                            "Sigla nova neste mercado — toque para nomear para próximas compras",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    OutlinedTextField(line.rawDescription, { title ->
                        val items = receipt.items.toMutableList()
                        items[index] = line.copy(
                            rawDescription = title, originalKey = line.originalKey ?: line.identity.canonicalProductKey,
                            identity = ProductIdentityParser.parse(title, isPerKgHint = line.isPerKg),
                        )
                        receipt = receipt.copy(items = items)
                    }, label = { Text("Produto") })
                    val shelf = purchase.items.firstOrNull { it.id == match.itemId }
                    if (shelf != null) Text("Etiqueta " + money(shelf.lineTotalCents))
                    if (line.discountCents > 0) Text("Desconto " + money(line.discountCents))
                    val net = line.lineTotalCents - line.discountCents
                    Text("Nota " + money(net))
                    if (shelf != null && !masked && net != shelf.lineTotalCents) {
                        Text("Diferença " + money(net - shelf.lineTotalCents))
                    }
                    Text(stateLabel(match.state))
                }
                purchase.items.filter { item -> matches.none { it.itemId == item.id } }.forEach {
                    Text("Sem correspondência na nota · " + it.label + " · " + money(it.lineTotalCents))
                }
                if (error) Text("Não foi possível aplicar a nota. Reabra a compra e tente novamente.")
            }
        }, confirmButton = {
            TextButton(enabled = !busy && (receipt.payableTotalCents ?: 0L) > 0L &&
                receipt.items.isNotEmpty() && receipt.items.none { it.rawDescription.isBlank() },
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            onApplyReceipt(purchase, receipt, key)
                            applied()
                        } catch (_: Exception) {
                            error = true
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Aplicar valor da nota") }
        }, dismissButton = { TextButton(enabled = !busy, onClick = close) { Text("Cancelar") } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ItemEditor(
    item: ShoppingSessionItemEntity?, busy: Boolean, error: Boolean, reconciled: Boolean, deletable: Boolean,
    close: () -> Unit, change: (PurchaseEdit?) -> Unit,
) {
    var draft by remember(item?.id) { mutableStateOf(PurchaseItemDraft.from(item)) }
    ControlledItemEditor(item, busy, error, reconciled, deletable, draft, { draft = it }, close, change)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ControlledItemEditor(
    item: ShoppingSessionItemEntity?, busy: Boolean, error: Boolean, reconciled: Boolean, deletable: Boolean,
    draft: PurchaseItemDraft, update: (PurchaseItemDraft) -> Unit, close: () -> Unit, change: (PurchaseEdit?) -> Unit,
) {
    val title = draft.title
    val brand = draft.brand
    val qty = draft.quantity
    val price = draft.price
    val kind = draft.kind
    val kg = draft.perKg
    val program = draft.program
    val minimum = draft.minimum
    var deleting by remember { mutableStateOf(false) }
    val amount = PtBrNormalizer.parsePositiveMoneyCents(price)
    val units = milli(qty)
    val threshold = if (kind == "WHOLESALE") milli(minimum)?.takeIf { it >= 2000L } else 1000L
    fun cancel() { if (!busy) close() }
    AlertDialog(onDismissRequest = ::cancel, title = { Text(if (item == null) "Adicionar item" else "Editar item") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Salvando item...")
                }
                OutlinedTextField(title, { update(draft.copy(title = it)) }, label = { Text("Produto") })
                val produceSuggestions = remember(title) {
                    if (title.length >= 2) {
                        FreshProduceCatalog.suggest(title, limit = 4)
                            .filterNot { it.displayName.equals(title.trim(), ignoreCase = true) }
                    } else {
                        emptyList()
                    }
                }
                if (produceSuggestions.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        produceSuggestions.forEach { suggestion ->
                            SuggestionChip(
                                onClick = {
                                    update(draft.copy(title = suggestion.displayName, perKg = kg || suggestion.defaultPerKg))
                                },
                                label = { Text(suggestion.displayName) },
                            )
                        }
                    }
                }
                OutlinedTextField(brand, { update(draft.copy(brand = it)) }, label = { Text("Marca (opcional)") })
                OutlinedTextField(qty, { update(draft.copy(quantity = it)) }, label = { Text(if (kg) "Peso em kg" else "Quantidade") })
                Row { Checkbox(kg, { update(draft.copy(perKg = it)) }); Text("Preço por quilo", Modifier.padding(top = 12.dp)) }
                OutlinedTextField(price, { update(draft.copy(price = it)) }, label = { Text(if (kg) "Preço por kg (R$)" else "Preço unitário (R$)") })
                modes.forEach { (key, name) ->
                    FilterChip(kind == key, { update(draft.copy(kind = key)) }, { Text(name) })
                }
                if (kind == "WHOLESALE") OutlinedTextField(minimum, { update(draft.copy(minimum = it)) }, label = { Text("Mínimo") })
                if (kind == "CLUB" || kind == "STORE_CARD") {
                    OutlinedTextField(program, { update(draft.copy(program = it)) }, label = { Text("Programa") })
                }
                if (reconciled) Text("Ao alterar os itens, confira a nota novamente. O valor será a soma dos itens.")
                if (item != null && deletable) {
                    TextButton(enabled = !busy, onClick = { if (deleting) change(null) else deleting = true }) {
                        Text(if (deleting) "Confirmar exclusão" else "Excluir item")
                    }
                }
                if (error) Text("Não foi possível salvar. Confira os valores ou reabra a compra.")
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && title.isNotBlank() && amount != null && units != null && threshold != null,
                onClick = {
                    change(PurchaseEdit(title.trim(), brand.trim().ifBlank { null }, units!!, amount!!, kind,
                        program.takeIf { it.isNotBlank() && kind in listOf("CLUB", "STORE_CARD") }, kg, threshold!!))
                }) { Text("Salvar") }
        }, dismissButton = { TextButton(onClick = ::cancel) { Text("Cancelar") } })
}
