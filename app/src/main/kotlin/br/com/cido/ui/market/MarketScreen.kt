package br.com.cido.ui.market

import android.view.HapticFeedbackConstants
import android.view.SoundEffectConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import br.com.cido.core.designsystem.theme.LocalCidoVisualStyle
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.repository.PurchaseEdit
import br.com.cido.core.data.repository.RemovedItem
import br.com.cido.core.designsystem.components.CidoIcons
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.model.ExactMoneyMath
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.price.*
import br.com.cido.ui.cofre.LocalTour
import br.com.cido.ui.consultor.MarketSubTab
import br.com.cido.ui.extrato.ItemEditor
import br.com.cido.ui.ocr.ShoppingCartDialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.cido.ui.state.MarketScannerViewModel
import br.com.cido.ui.state.PriceHistoryContext
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class Page(val label: String) { CART("Cupom"), PLAN("Lista"), MORE("Opções") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MarketScreen(
    viewModel: MarketScannerViewModel, profile: LocalProfileEntity,
    review: Boolean, consumeReview: () -> Unit, back: () -> Unit, scan: (Boolean) -> Unit, compare: (MarketSubTab) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val tour = LocalTour.current
    fun leave() {
        viewModel.setCheckoutOpen(false)
        tour.advance("")
        back()
    }
    BackHandler { leave() }
    val masked = profile.hideBalancesDefault
    fun money(value: Long) = PtBrNormalizer.formatMoneyCents(value, masked = masked)
    val categories by viewModel.categories.collectAsStateWithLifecycle(emptyList())
    val current by viewModel.openShoppingSession.collectAsStateWithLifecycle(null)
    val cancelled by viewModel.cancelledShoppingSession.collectAsStateWithLifecycle(null)
    val rows by viewModel.openShoppingItems.collectAsStateWithLifecycle(emptyList())
    val pageName by viewModel.marketPageName.collectAsStateWithLifecycle()
    val page = remember(pageName) { runCatching { Page.valueOf(pageName) }.getOrDefault(Page.CART) }
    val checkout by viewModel.checkoutOpen.collectAsStateWithLifecycle()
    val session = current
    val cart = rows.filter { it.sessionId == session?.id }
    val prefs = remember(profile.marketPreferencesJson) {
        parseMarketPreferences(profile.marketPreferencesJson)
    }
    val plan = remember(session?.plannedItemsJson) { parsePlan(session?.plannedItemsJson ?: "[]") }
    var draft by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf<SpokenItem?>(null) }
    var editor by remember { mutableStateOf<ShoppingSessionItemEntity?>(null) }
    var manual by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf(false) }
    var nickname by remember { mutableStateOf<ShoppingSessionItemEntity?>(null) }
    var budget by remember { mutableStateOf(false) }
    var confirmCancel by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(PriceHistoryContext()) }
    var removed by remember { mutableStateOf<RemovedItem?>(null) }
    var added by remember { mutableStateOf<String?>(null) }
    val total = session?.totalCents ?: 0L
    val units = cart.filterNot { it.isPerKg }.sumOf { it.quantityMilli }
    val weight = cart.filter { it.isPerKg }.sumOf { it.quantityMilli }
    val contents = listOfNotNull(
        if (units > 0) formatQuantity(units, false) else null,
        if (weight > 0) formatQuantity(weight, true) else null,
    ).joinToString(" · ")
    val limit = session?.budgetCents
    val blocked = manual || question != null || editor != null || nickname != null || budget || confirmCancel || checkout
    val planning = page == Page.PLAN
    val list = androidx.compose.foundation.lazy.rememberLazyListState()

    fun change(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                editError = true
                feedback = "Não consegui salvar. Confira a compra e tente novamente."
            } finally {
                busy = false
            }
        }
    }
    fun preferences(update: (MarketPreferences) -> MarketPreferences) = change {
        viewModel.updateProfile { old ->
            old.copy(marketPreferencesJson = update(parseMarketPreferences(old.marketPreferencesJson)).encode())
        }
    }
    fun savePlan(next: List<Planned>) = change {
        viewModel.planPurchase(session?.id ?: viewModel.getOrCreateOpenShoppingSession(), next.encode())
        draft = ""
        feedback = "Lista atualizada"
    }
    fun remove(row: ShoppingSessionItemEntity) = change {
        removed = viewModel.removeDraftItem(row)
        added = null
        feedback = "Removido · " + row.label
    }
    fun add(item: SpokenItem) = change {
        val product = prefs.resolveName(item.title)
        val line = ExactMoneyMath.lineTotalCents(item.cents, item.quantity)
        require(line > 0L)
        added = viewModel.addShoppingSessionItem(
            sessionId = session?.id ?: viewModel.getOrCreateOpenShoppingSession(), label = product,
            unitPriceCents = item.cents, quantityMilli = item.quantity, priceKind = item.kind,
            identity = ProductIdentityParser.parse(product, isPerKgHint = item.perKg),
        )
        removed = null
        draft = ""
        feedback = "Anotado no cupom"
        if (prefs.vibrate) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (prefs.sound) view.playSoundEffect(SoundEffectConstants.CLICK)
    }
    fun submit(text: String): Boolean {
        if (busy || blocked || text.isBlank()) return false
        feedback = ""
        if (planning) {
            val entries = text.split(Regex("""[,;\n]|\s+e\s+""")).map { it.trim() }.filter { it.isNotBlank() }
            savePlan((plan + entries.map { Planned(it) }).distinctBy { MarketSpeech.key(it.name) })
            return true
        }
        fun reject(message: String): Boolean { feedback = message; return false }
        fun matches(title: String, query: String): Boolean {
            val label = MarketSpeech.key(title)
            val key = MarketSpeech.key(prefs.resolveName(query))
            return label == key || label.startsWith("$key ")
        }
        val cmd = MarketCommand.parse(text)
        when (cmd) {
            is MarketCommand.Add -> {
                if (cmd.item.basis == PriceBasis.ASK) { question = cmd.item; return false }
                add(cmd.item.resolved())
            }
            MarketCommand.RemoveLast -> remove(cart.lastOrNull() ?: return reject("Cupom vazio."))
            is MarketCommand.Correct -> {
                val row = cart.singleOrNull { matches(it.label, cmd.product) }
                    ?: return reject("Escolha o produto no cupom para evitar corrigir o item errado.")
                if (row.isPerKg && cmd.quantity != null) return reject("Edite o peso diretamente no cupom.")
                change {
                    viewModel.editDraftItem(row, PurchaseEdit(row.label, row.brandRaw,
                        cmd.quantity ?: row.quantityMilli, cmd.price ?: row.unitPriceCents, row.priceKind,
                        row.programName, row.isPerKg, row.minQtyMilli))
                    feedback = row.label + " atualizado"
                }
            }
            MarketCommand.Subtotal -> feedback = "Subtotal " + money(total)
            is MarketCommand.Remaining -> {
                val target = cmd.target ?: limit ?: return reject("Defina um limite primeiro.")
                feedback = if (total <= target) "Faltam " + money(target - total) else "Passou " + money(total - target)
            }
            is MarketCommand.History -> change {
                val last = viewModel.loadPriceHistoryContext().history.filter { it.wasPurchased && matches(it.label, cmd.product) }
                    .maxByOrNull { it.recordedAtEpochMs }
                feedback = last?.let { it.label + " · " + it.tierLabel + " · " + money(it.unitPriceCents) }
                    ?: "Nenhuma compra anterior encontrada."
            }
            null -> return reject("Informe um produto e o preço. Para várias unidades, diga “cada” ou “no total”.")
        }
        if (cmd !is MarketCommand.Add) draft = ""
        return true
    }

    LaunchedEffect(review, cart.isNotEmpty()) {
        if (review && cart.isNotEmpty()) {
            history = viewModel.loadPriceHistoryContext()
            viewModel.setCheckoutOpen(true)
            consumeReview()
        }
    }
    LaunchedEffect(checkout) {
        if (checkout) history = viewModel.loadPriceHistoryContext()
    }
    val style = LocalCidoVisualStyle.current
    val ink = style.heroOnContent
    Surface(Modifier.fillMaxSize(), color = CidoTheme.neutrals.bgCanvas) {
        Column(Modifier.systemBarsPadding().imePadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ leave() }) { Text("‹ Voltar") }
                Text("Mercado", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton({ budget = true }) { Text("Limite") }
            }
            Column(Modifier.fillMaxWidth().background(Brush.linearGradient(style.heroColors), RoundedCornerShape(20.dp))
                .padding(horizontal = 18.dp, vertical = 12.dp)) {
                Text(if (contents.isEmpty()) "Nova compra" else "Subtotal · $contents",
                    color = ink, style = MaterialTheme.typography.labelLarge)
                Text(money(total), color = ink, style = MaterialTheme.typography.headlineMedium)
                if (limit != null && !masked) {
                    val level = BudgetLevel.forTotal(total, limit)
                    Text(level.message + " · " + if (limit >= total) "restam " + money(limit - total)
                        else "excedeu " + money(total - limit), color = ink)
                    Text("Limite " + money(limit), color = ink, style = MaterialTheme.typography.labelMedium)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Page.entries.forEach { tab ->
                    FilterChip(page == tab, {
                        tour.advance("")
                        scope.launch { list.scrollToItem(0) }
                        viewModel.setMarketPageName(tab.name)
                        draft = ""
                        feedback = ""
                    }, label = { Text(tab.label) })
                }
            }
            LazyColumn(Modifier.weight(1f).testTag("market-list"), state = list, verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp)) {
                if (page != Page.MORE) {
                    item(key = "input-" + page.name) {
                        MarketInput(planning, blocked || list.firstVisibleItemIndex != 0, busy, draft,
                            { draft = it }, ::submit, { feedback = it }, { manual = true; editError = false })
                    }
                }
                if (feedback.isNotEmpty() || (page == Page.CART && (added != null || removed != null))) item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(feedback, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                        val restore = removed
                        val last = cart.find { it.id == added }
                        if (page == Page.CART && (restore != null || last != null)) TextButton({
                            if (restore != null) change {
                                viewModel.undoRemoveDraftItem(restore)
                                removed = null
                                feedback = "Item recuperado"
                            } else if (last != null) remove(last)
                        }, enabled = !busy) { Text("Desfazer") }
                    }
                }
                when (page) {
                    Page.CART -> {
                        if (cart.isEmpty()) item {
                            Column {
                                Text("Fale ou digite o produto e o preço. Se levar mais de um, diga “cada” ou “no total”.",
                                    style = MaterialTheme.typography.bodyMedium)
                                if (session == null) cancelled?.let { previous ->
                                    TextButton({ change { viewModel.restoreCancelledSession(previous.id) } }, enabled = !busy) {
                                        Text("Recuperar compra cancelada · " + money(previous.totalCents))
                                    }
                                }
                            }
                        }
                        items(cart.asReversed(), key = { it.id }) { row ->
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(row.label, style = MaterialTheme.typography.titleMedium)
                                    if (row.nameConfidence == "LOW_CONFIDENCE") {
                                        Text(
                                            "Sigla nova neste mercado — toque para nomear para próximas compras",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.clickable { editor = row; editError = false },
                                        )
                                    }
                                    Text(formatQuantity(row.quantityMilli, row.isPerKg) + " × " + money(row.unitPriceCents) +
                                        (if (row.isPerKg) "/kg" else "") + " = " + money(row.lineTotalCents))
                                    val kind = when (row.priceKind) {
                                        "CLUB" -> "Clube"
                                        "STORE_CARD" -> "Cartão"
                                        "WHOLESALE" -> "Atacado"
                                        else -> "Varejo"
                                    }
                                    Text(listOfNotNull(kind, row.brandRaw, row.programName).joinToString(" · "),
                                        style = MaterialTheme.typography.labelMedium)
                                    FlowRow {
                                        TextButton({ editor = row; editError = false }) { Text("Editar") }
                                        TextButton({ nickname = row }) { Text("Apelido") }
                                        TextButton({ remove(row) }, enabled = !busy) { Text("Remover") }
                                    }
                                }
                            }
                        }
                    }
                    Page.PLAN -> {
                        item { Text("Separe os produtos por vírgulas. O Cido marca nomes iguais aos do cupom. Toque para corrigir.") }
                        items(plan.size) { index ->
                            val row = plan[index]
                            val auto = remember(cart, row, prefs) {
                                PlanMatcher.bought(row.name, cart.map { it.label to it.quantityMilli }, prefs::resolveName)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(row.checked ?: auto, { checked ->
                                    savePlan(plan.toMutableList().apply { set(index, row.copy(checked = checked)) })
                                })
                                Text(row.name, Modifier.weight(1f))
                                TextButton({ savePlan(plan - row) }) { Text("Excluir") }
                            }
                        }
                    }
                    Page.MORE -> item {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Comparar compras", style = MaterialTheme.typography.titleMedium)
                            OutlinedButton({ compare(MarketSubTab.HISTORY) }) { Text("Histórico de preços") }
                            OutlinedButton({ compare(MarketSubTab.CHEAPEST) }) { Text("Onde foi mais barato?") }
                            if (cart.isEmpty()) OutlinedButton({ scan(true) }) { Text("Ler nota fiscal") }
                            else Text("Finalize a compra e abra o lançamento no Extrato para conferir a nota sem duplicar a despesa.")
                            HorizontalDivider()
                            Text("Comandos de voz e texto", style = MaterialTheme.typography.titleMedium)
                            Text("Diga o produto e o preço. Use “cada” ou “no total” para várias unidades. Para produtos a granel, informe o peso e o preço por quilo.")
                            Text("“Quanto está dando a compra?”\n“Quanto falta?”\n“Tira o último item.”")
                            HorizontalDivider()
                            Text("Ao anotar um item", style = MaterialTheme.typography.titleMedium)
                            for ((key, label) in listOf("vibrate" to "Vibrar", "sound" to "Tocar som")) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    val checked = if (key == "vibrate") prefs.vibrate else prefs.sound
                                    Switch(checked, { next ->
                                        preferences {
                                            if (key == "vibrate") it.copy(vibrate = next) else it.copy(sound = next)
                                        }
                                    })
                                    Text(label, Modifier.padding(start = 10.dp))
                                }
                            }
                            if (session != null) TextButton({ confirmCancel = true }) { Text("Cancelar compra") }
                        }
                    }
                }
            }
            if (page == Page.CART) Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ tour.advance(""); scan(false) }, Modifier.weight(1f), enabled = !busy) {
                    Icon(CidoIcons.Scan, null)
                    Text("Etiqueta", Modifier.padding(start = 6.dp))
                }
                Button({
                    tour.advance("")
                    change { history = viewModel.loadPriceHistoryContext(); viewModel.setCheckoutOpen(true) }
                }, Modifier.weight(1f), enabled = !busy && cart.isNotEmpty()) { Text("Conferir") }
            }
        }
    }

    question?.let { pending ->
        AlertDialog(onDismissRequest = { question = null },
            title = { Text("Preço de cada um ou do lote?") },
            text = { Text(pending.title + " · " + formatQuantity(pending.quantity, false) + " · " + money(pending.cents)) },
            confirmButton = { TextButton({ question = null; add(pending.resolved(PriceBasis.EACH)) }) { Text("Cada um") } },
            dismissButton = { TextButton({ question = null; add(pending.resolved(PriceBasis.LOT)) }) { Text("Total do lote") } })
    }
    if (budget) {
        var amount by remember { mutableStateOf(limit?.let { BigDecimal.valueOf(it, 2).toPlainString().replace('.', ',') }.orEmpty()) }
        val parsed = MarketSpeech.money(amount)
        AlertDialog(onDismissRequest = { budget = false }, title = { Text("Limite da compra") },
            text = { OutlinedTextField(amount, { amount = it }, label = { Text("Quanto quer gastar (R$)?") }) },
            confirmButton = { TextButton({
                change {
                    viewModel.setPurchaseBudget(session?.id ?: viewModel.getOrCreateOpenShoppingSession(), parsed)
                    budget = false
                }
            }, enabled = !busy && parsed != null) { Text("Salvar limite") } },
            dismissButton = { TextButton({
                if (limit != null && session != null) change { viewModel.setPurchaseBudget(session.id, null) }
                budget = false
            }) { Text(if (limit != null) "Remover limite" else "Voltar") } })
    }
    if (manual) {
        ItemEditor(null, busy, editError, false, false, { manual = false }) { edit ->
            if (edit != null) change {
                added = viewModel.addDraftItem(session?.id ?: viewModel.getOrCreateOpenShoppingSession(), edit)
                manual = false
                draft = ""
                removed = null
                feedback = "Anotado no cupom"
                list.scrollToItem(0)
            }
        }
    }
    editor?.let { row ->
        ItemEditor(row, busy, editError, false, false, { editor = null }) { edit ->
            if (edit != null) change {
                viewModel.editDraftItem(row, edit)
                editor = null
                feedback = "Item atualizado"
                added = null
            }
        }
    }
    nickname?.let { row ->
        val previous = prefs.aliases.entries.firstOrNull { it.value == row.label }?.key.orEmpty()
        var name by remember { mutableStateOf(previous) }
        AlertDialog(onDismissRequest = { nickname = null }, title = { Text("Apelido neste aparelho") },
            text = { OutlinedTextField(name, { name = it.take(80) }, label = { Text(row.label) }) },
            confirmButton = { TextButton({
                preferences {
                    val base = if (previous.isNotBlank()) it.withNickname(previous, "") else it
                    base.withNickname(name, row.label)
                }
                nickname = null
            }, enabled = name.isNotBlank() && !busy) { Text("Salvar") } },
            dismissButton = { TextButton({
                if (previous.isNotBlank()) preferences { it.withNickname(previous, "") }
                nickname = null
            }) { Text(if (previous.isBlank()) "Voltar" else "Esquecer apelido") } })
    }
    if (confirmCancel && session != null) {
        AlertDialog(onDismissRequest = { confirmCancel = false },
            title = { Text("Cancelar esta compra?") },
            text = { Text("Nenhuma despesa será lançada. Você poderá recuperar a última compra cancelada.") },
            confirmButton = { TextButton({
                change {
                    viewModel.cancelShoppingSession(session.id)
                    confirmCancel = false
                    viewModel.setMarketPageName(Page.CART.name)
                    list.scrollToItem(0)
                    removed = null
                    added = null
                    feedback = ""
                }
            }, enabled = !busy) { Text("Cancelar compra") } },
            dismissButton = { TextButton({ confirmCancel = false }) { Text("Continuar comprando") } })
    }
    if (checkout && session != null) {
        ShoppingCartDialog(session.storeName.orEmpty(), cart, categories, history,
            PriceComparisonWindow.fromStored(profile.priceComparisonWindow), masked,
            onDismiss = { viewModel.setCheckoutOpen(false) },
            onFinalize = { store, category, sub ->
                viewModel.setCheckoutOpen(false)
                change {
                    viewModel.updateShoppingSessionStoreName(session.id, store)
                    if (viewModel.finalizeShoppingSession(session.id, category, sub) != null) leave()
                    else feedback = "Não foi possível finalizar a compra."
                }
            })
    }
}
