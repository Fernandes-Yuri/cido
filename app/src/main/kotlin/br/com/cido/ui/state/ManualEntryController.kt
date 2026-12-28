package br.com.cido.ui.state

import br.com.cido.core.domain.json.CidoJson
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.tax.TaxDeductibleKind
import br.com.cido.di.AppContainer
import br.com.cido.di.withDatabaseAccess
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
data class TransactionDraft(
    val operationId: String = EntityId.newUuidV4(),
    val amountText: String = "",
    val counterparty: String = "",
    val notes: String = "",
    val direction: String = "EXPENSE",
    val occurredAtMs: Long = System.currentTimeMillis(),
    val accountId: String? = null,
    val categoryId: String? = null,
    val taxKind: String? = null,
    val taxIdText: String = "",
    val beneficiaryText: String = "",
    val showTaxSection: Boolean = false,
)

@Serializable
private data class StoredTransactionDraft(val updatedAtMs: Long, val draft: TransactionDraft)

data class ManualEntryState(
    val draft: TransactionDraft = TransactionDraft(),
    val loading: Boolean = true,
    val saving: Boolean = false,
    val persisted: Boolean = false,
    val errorMessage: String? = null,
    val inaccessible: Boolean = false,
    val completed: Boolean = false,
)

/** VM-owned, serialized persistence and idempotent save. Financial text stays outside SavedState. */
class ManualEntryController(
    private val container: AppContainer,
    private val messages: UiMessageBus,
    private val scope: CoroutineScope,
) {
    private val store = EncryptedDraftStore(container.applicationContext)
    private val _state = MutableStateFlow(ManualEntryState())
    val state = _state.asStateFlow()
    private var opened = false
    private val persistence = Mutex()
    @Volatile private var revision = 0L
    private val changes = Channel<Long>(Channel.CONFLATED)

    init {
        scope.launch(Dispatchers.IO) {
            for (pendingRevision in changes) {
                try {
                    persistence.withLock {
                        val snapshot = _state.value
                        if (pendingRevision == revision && !snapshot.loading && !snapshot.saving && !snapshot.completed && !snapshot.inaccessible) {
                            persist(snapshot.draft)
                            _state.update { if (it.draft == snapshot.draft) it.copy(persisted = true) else it }
                        }
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    _state.update { it.copy(persisted = false,
                        errorMessage = "Rascunho apenas na memória. Não foi possível protegê-lo no aparelho.") }
                }
            }
        }
    }

    fun open() {
        if (opened) return
        opened = true
        _state.value = ManualEntryState()
        scope.launch {
            try {
                val stored = withContext(Dispatchers.IO) {
                    persistence.withLock { store.read(ID)?.let { CidoJson.decodeFromString<StoredTransactionDraft>(it) } }
                }
                val now = container.clockProvider.nowEpochMs()
                val valid = stored?.takeIf { it.updatedAtMs <= now && now - it.updatedAtMs <= RETENTION_MS }
                if (stored != null && valid == null) withContext(Dispatchers.IO) { persistence.withLock { store.delete(ID) } }
                if (valid != null) {
                    val alreadySaved = withDatabaseAccess(container) {
                        container.database.transactionSourceDao().listByPayloadHash(
                            br.com.cido.core.data.repository.CidoRepository.sha256Hex("MANUAL-DRAFT|${valid.draft.operationId}")
                        ).isNotEmpty()
                    }
                    if (alreadySaved) {
                        withContext(Dispatchers.IO) { persistence.withLock { runCatching { store.delete(ID) } } }
                        messages.showMessage("Este lançamento já foi salvo. Confira o extrato.")
                        _state.value = ManualEntryState(loading = false, completed = true)
                        return@launch
                    }
                }
                _state.value = ManualEntryState(draft = valid?.draft ?: TransactionDraft(occurredAtMs = now),
                    loading = false, persisted = valid != null)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                _state.update { it.copy(loading = false, inaccessible = true,
                    errorMessage = "Não foi possível abrir o rascunho. Descarte-o para começar outro lançamento.") }
            }
        }
    }

    fun update(draft: TransactionDraft) {
        if (_state.value.loading || _state.value.saving || _state.value.inaccessible) return
        require(draft.operationId == _state.value.draft.operationId)
        revision++
        _state.update { it.copy(draft = draft.copy(amountText = draft.amountText.take(32),
            counterparty = draft.counterparty.take(500), notes = draft.notes.take(2000),
            taxIdText = draft.taxIdText.take(32), beneficiaryText = draft.beneficiaryText.take(200)),
            persisted = false, errorMessage = null) }
        changes.trySend(revision)
    }

    fun discard() {
        if (_state.value.saving || _state.value.loading) return
        revision++
        _state.update { it.copy(loading = true) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { persistence.withLock { store.delete(ID) } }
                _state.value = ManualEntryState(draft = TransactionDraft(occurredAtMs = container.clockProvider.nowEpochMs()), loading = false)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _state.update { it.copy(loading = false, errorMessage = "Não foi possível descartar o rascunho.") } }
        }
    }

    fun save(selectedAccountId: String, selectedCategoryId: String?) {
        val snapshot = _state.value
        if (snapshot.loading || snapshot.saving || snapshot.inaccessible || snapshot.completed) return
        val draft = snapshot.draft.copy(accountId = selectedAccountId, categoryId = selectedCategoryId)
        val cents = PtBrNormalizer.parsePositiveMoneyCents(draft.amountText)
        if (cents == null || draft.counterparty.isBlank()) {
            _state.update { it.copy(errorMessage = "Informe valor positivo e descrição.") }
            return
        }
        _state.value = snapshot.copy(draft = draft, saving = true, errorMessage = null)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                // Persist the operation identity BEFORE the transaction. Retrying after process death
                // deduplicates even if Room committed but draft deletion never ran.
                withContext(Dispatchers.IO) { persistence.withLock { persist(draft) } }
                withDatabaseAccess(container) {
                    val account = container.database.accountDao().getById(selectedAccountId)
                    require(account != null && !account.isArchived) { "Esta conta não está ativa. Escolha outra conta ou cartão." }
                    TransactionQuickActions.recordManualTransaction(container, messages, cents,
                        TransactionDirection.valueOf(draft.direction), draft.counterparty.trim(), draft.categoryId,
                        null, draft.notes, draft.occurredAtMs, selectedAccountId,
                        TaxDeductibleKind.fromStored(draft.taxKind), draft.taxIdText, draft.beneficiaryText,
                        operationId = draft.operationId)
                }
                withContext(NonCancellable + Dispatchers.IO) {
                    persistence.withLock {
                        runCatching { store.delete(ID) }.onFailure {
                            messages.showMessage("Lançamento salvo. A limpeza do rascunho será repetida ao abrir o formulário.")
                        }
                        _state.update { it.copy(saving = false, completed = true, persisted = false) }
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                _state.update { it.copy(saving = false, errorMessage = error.message ?: "Não foi possível salvar. Confira o extrato e tente novamente.") }
            }
        }
    }

    fun consumeCompletion() { revision++; opened = false; _state.value = ManualEntryState() }
    private fun persist(draft: TransactionDraft) {
        store.write(ID, CidoJson.encodeToString(StoredTransactionDraft(container.clockProvider.nowEpochMs(), draft)))
    }
    companion object {
        private const val ID = "manual-transaction"
        private const val RETENTION_MS = 7L * 86_400_000L
    }
}
