package br.com.cido.ui.state

import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.domain.json.CidoJson
import br.com.cido.core.domain.model.EntityId
import br.com.cido.di.AppContainer
import br.com.cido.di.withDatabaseAccess
import java.math.BigDecimal
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
data class PurchaseItemDraft(
    val title: String = "", val brand: String = "", val quantity: String = "1,000",
    val price: String = "", val kind: String = "REGULAR", val perKg: Boolean = false,
    val program: String = "", val minimum: String = "2,000",
) {
    companion object {
        fun from(item: ShoppingSessionItemEntity?) = if (item == null) PurchaseItemDraft() else PurchaseItemDraft(
            item.label, item.brandRaw.orEmpty(), decimal(item.quantityMilli, 3), decimal(item.unitPriceCents, 2),
            item.priceKind.takeIf { it in setOf("REGULAR", "WHOLESALE", "CLUB", "STORE_CARD") } ?: "REGULAR", item.isPerKg, item.programName.orEmpty(), decimal(maxOf(2000L, item.minQtyMilli), 3),
        )
        private fun decimal(value: Long, scale: Int) = BigDecimal.valueOf(value, scale).toPlainString().replace('.', ',')
    }
}

@Serializable
data class MarketFormDraft(
    val operationId: String = EntityId.newUuidV4(),
    val cartText: String = "", val planText: String = "", val budgetText: String = "",
    val editorKey: String? = null, val editorOpen: Boolean = false, val editor: PurchaseItemDraft = PurchaseItemDraft(),
)

@Serializable
private data class StoredMarketForm(val updatedAt: Long, val draft: MarketFormDraft,
    val pending: Boolean = false, val pendingId: String? = null)

data class MarketFormState(
    val draft: MarketFormDraft = MarketFormDraft(), val loading: Boolean = true,
    val busy: Boolean = false, val persisted: Boolean = false, val needsReview: Boolean = false,
    val inaccessible: Boolean = false, val message: String? = null,
)

/** Local encrypted input. Committed cart rows continue to belong to Room. Never replays commands. */
class MarketDraftController(private val container: AppContainer, private val scope: CoroutineScope) {
    private val store = EncryptedDraftStore(container.applicationContext)
    private val mutableState = MutableStateFlow(MarketFormState())
    val state = mutableState.asStateFlow()
    private val mutex = Mutex()
    private val changes = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var pendingId: String? = null
    @Volatile private var revision = 0L

    init {
        scope.launch {
            try {
                val stored = withContext(Dispatchers.IO) { store.read(ID)?.let { CidoJson.decodeFromString<StoredMarketForm>(it) } }
                val valid = stored?.takeIf { container.clockProvider.nowEpochMs() - it.updatedAt <= RETENTION }
                if (stored != null && valid == null) withContext(Dispatchers.IO) { store.delete(ID) }
                val committed = valid?.pendingId?.let { id -> withDatabaseAccess(container) {
                    container.database.shoppingSessionDao().getItemById(id) != null
                } } == true
                pendingId = valid?.pendingId?.takeUnless { committed }
                mutableState.value = MarketFormState(draft = when {
                    committed -> (valid?.draft ?: MarketFormDraft()).copy(cartText = "", editorKey = null, editorOpen = false, operationId = EntityId.newUuidV4())
                    else -> valid?.draft ?: MarketFormDraft()
                }, loading = false, persisted = valid != null, needsReview = valid?.pending == true && !committed,
                    message = when { committed -> "O item anterior já está no cupom. Não foi adicionado novamente."
                        valid?.pending == true -> "A operação anterior foi interrompida. Confira a compra antes de reenviar uma entrada."
                        else -> null })
                if (committed) persist()
            } catch (cancel: CancellationException) { throw cancel
            } catch (_: Exception) { mutableState.update { it.copy(loading = false, inaccessible = true,
                message = "Não foi possível abrir a entrada protegida. Descarte o rascunho para continuar.") } }
        }
        scope.launch(Dispatchers.IO) {
            for (ignored in changes) {
                try { persist()
                } catch (cancel: CancellationException) { throw cancel
                } catch (_: Exception) { mutableState.update { it.copy(persisted = false, message = "Entrada apenas na memória: não foi possível proteger o rascunho.") } }
            }
        }
    }

    fun update(draft: MarketFormDraft) {
        if (state.value.loading || state.value.inaccessible) return
        revision++
        mutableState.update { it.copy(draft = draft.copy(cartText = draft.cartText.take(400), planText = draft.planText.take(2000),
            budgetText = draft.budgetText.take(32), editor = draft.editor.copy(title = draft.editor.title.take(500),
                brand = draft.editor.brand.take(200), quantity = draft.editor.quantity.take(32), price = draft.editor.price.take(32),
                program = draft.editor.program.take(200), minimum = draft.editor.minimum.take(32))), persisted = false) }
        changes.trySend(Unit)
    }

    fun acknowledge() {
        if (state.value.busy || state.value.loading) return
        pendingId = null
        mutableState.update { it.copy(needsReview = false, message = "Confira a entrada antes de tentar novamente.") }
        revision++; changes.trySend(Unit)
    }

    fun discard() {
        if (state.value.busy || state.value.loading) return
        mutableState.update { it.copy(loading = true) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { mutex.withLock { store.delete(ID) } }
                pendingId = null; revision++
                mutableState.value = MarketFormState(loading = false)
            } catch (cancel: CancellationException) { throw cancel
            } catch (_: Exception) { mutableState.update { it.copy(loading = false, message = "Não foi possível descartar a entrada.") } }
        }
    }

    fun run(action: suspend () -> Unit) {
        val initial = state.value
        if (initial.busy || initial.loading || initial.needsReview || initial.inaccessible) return
        pendingId = initial.draft.operationId
        mutableState.value = initial.copy(busy = true, message = null)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                persist()
                action()
                withContext(NonCancellable) {
                    pendingId = null
                    mutableState.update { it.copy(draft = it.draft.copy(operationId = EntityId.newUuidV4()), busy = false,
                        message = "Operação concluída. Confira a compra atualizada.") }
                    persist()
                }
            } catch (cancel: CancellationException) { throw cancel
            } catch (_: Exception) {
                mutableState.update { it.copy(busy = false, needsReview = true,
                    message = "Não foi possível confirmar a operação. Confira a compra antes de tentar novamente.") }
            }
        }
    }

    private suspend fun persist() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val before = revision
            val snapshot = state.value
            if (!snapshot.loading && !snapshot.inaccessible) {
                store.write(ID, CidoJson.encodeToString(StoredMarketForm(container.clockProvider.nowEpochMs(), snapshot.draft,
                    snapshot.busy || snapshot.needsReview, pendingId)))
                mutableState.update { if (before == revision) it.copy(persisted = true) else it }
            }
        }
    }

    companion object { private const val ID = "market-input"; private const val RETENTION = 7L * 86_400_000L }
}
