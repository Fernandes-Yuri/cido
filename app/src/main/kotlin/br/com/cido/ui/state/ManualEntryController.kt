package br.com.cido.ui.state

import androidx.room.withTransaction
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.data.local.entity.TransactionSourceEntity
import br.com.cido.core.data.repository.CidoRepository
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
    val subcategoryId: String? = null,
    val createRule: Boolean = false,
    val taxKind: String? = null,
    val taxIdText: String = "",
    val beneficiaryText: String = "",
    val showTaxSection: Boolean = false,
)

@Serializable
private data class StoredTransactionDraft(val updatedAtMs: Long, val draft: TransactionDraft, val baseFingerprint: String? = null)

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
    private val editingId: String? = null,
    private val updateExisting: (suspend (TransactionEntity, TransactionDraft) -> Unit)? = null,
    private val deleteExisting: (suspend (String) -> Unit)? = null,
) {
    private val store = EncryptedDraftStore(container.applicationContext)
    private val _state = MutableStateFlow(ManualEntryState())
    val state = _state.asStateFlow()
    private var opened = false
    private val persistence = Mutex()
    @Volatile private var revision = 0L
    private val changes = Channel<Long>(Channel.CONFLATED)
    private val draftId = editingId?.let { "transaction-edit-" + CidoRepository.sha256Hex(it).take(40) } ?: ID
    private var baseFingerprint: String? = null
    private fun proof(draft: TransactionDraft) = CidoRepository.sha256Hex("${if (editingId == null) "MANUAL" else "EDIT"}-DRAFT|${draft.operationId}")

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
                    persistence.withLock { store.read(draftId)?.let { CidoJson.decodeFromString<StoredTransactionDraft>(it) } }
                }
                val now = container.clockProvider.nowEpochMs()
                val valid = stored?.takeIf { it.updatedAtMs > now || now - it.updatedAtMs <= RETENTION_MS }
                if (stored != null && valid == null) withContext(Dispatchers.IO) { persistence.withLock { store.delete(draftId) } }
                if (valid != null) {
                    val alreadySaved = withDatabaseAccess(container) {
                        container.database.transactionSourceDao().listByPayloadHash(
                            proof(valid.draft)
                        ).isNotEmpty()
                    }
                    if (alreadySaved) {
                        withContext(Dispatchers.IO) { persistence.withLock { runCatching { store.delete(draftId) } } }
                        messages.showMessage("Este lançamento já foi salvo. Confira o extrato.")
                        _state.value = ManualEntryState(loading = false, completed = true)
                        return@launch
                    }
                }
                val current = editingId?.let { id -> withDatabaseAccess(container) { container.database.transactionDao().getById(id) } }
                if (editingId != null && current == null) {
                    withContext(Dispatchers.IO) { persistence.withLock { runCatching { store.delete(draftId) } } }
                    messages.showMessage("O lançamento não está mais disponível. Confira o extrato.")
                    _state.value = ManualEntryState(loading = false, completed = true)
                    return@launch
                }
                baseFingerprint = current?.let(::fingerprint)
                val stale = valid != null && current != null && valid.baseFingerprint != baseFingerprint
                _state.value = ManualEntryState(draft = valid?.draft ?: current?.let(::fromTransaction) ?: TransactionDraft(occurredAtMs = now),
                    loading = false, persisted = valid != null, inaccessible = stale,
                    errorMessage = when { stale -> "O lançamento mudou desde o rascunho. Descarte o rascunho para carregar os dados atuais antes de editar."
                        valid != null && valid.updatedAtMs > now -> "O relógio do aparelho mudou. Seu rascunho foi preservado; confira a data antes de salvar."
                        else -> null })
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
                withContext(Dispatchers.IO) { persistence.withLock { store.delete(draftId) } }
                val current = editingId?.let { id -> withDatabaseAccess(container) { container.database.transactionDao().getById(id) } }
                baseFingerprint = current?.let(::fingerprint)
                _state.value = ManualEntryState(draft = current?.let(::fromTransaction) ?: TransactionDraft(occurredAtMs = container.clockProvider.nowEpochMs()),
                    loading = false, completed = editingId != null && current == null)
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
                    container.database.withTransaction {
                        val account = container.database.accountDao().getById(selectedAccountId)
                        require(account != null && !account.isArchived) { "Esta conta não está ativa. Escolha outra conta ou cartão." }
                        if (editingId == null) {
                            TransactionQuickActions.recordManualTransaction(container, messages, cents,
                                TransactionDirection.valueOf(draft.direction), draft.counterparty.trim(), draft.categoryId,
                                draft.subcategoryId, draft.notes, draft.occurredAtMs, selectedAccountId,
                                TaxDeductibleKind.fromStored(draft.taxKind), draft.taxIdText, draft.beneficiaryText,
                                operationId = draft.operationId)
                        } else {
                            val previousProof = container.database.transactionSourceDao().listByPayloadHash(proof(draft))
                            if (previousProof.isEmpty()) {
                                val current = requireNotNull(container.database.transactionDao().getById(editingId)) { "Lançamento não encontrado." }
                                require(fingerprint(current) == baseFingerprint && current.status != "MERGED") {
                                    "O lançamento mudou. Feche e reabra a edição; confira o extrato antes de tentar novamente."
                                }
                                requireNotNull(updateExisting).invoke(current, draft)
                                container.database.transactionSourceDao().insert(TransactionSourceEntity(
                                    id = EntityId.newUuidV4(), transactionId = editingId, sourceType = "MANUAL",
                                    payloadHash = proof(draft), ingestedAt = container.clockProvider.nowEpochMs(),
                                ))
                            }
                        }
                    }
                }
                withContext(NonCancellable + Dispatchers.IO) {
                    persistence.withLock {
                        runCatching { store.delete(draftId) }.onFailure {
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

    fun delete() {
        val id = editingId ?: return
        val snapshot = _state.value
        if (snapshot.loading || snapshot.saving || snapshot.completed || snapshot.inaccessible) return
        _state.value = snapshot.copy(saving = true, errorMessage = null)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                withDatabaseAccess(container) {
                    container.database.withTransaction {
                        val current = container.database.transactionDao().getById(id)
                        require(current == null || fingerprint(current) == baseFingerprint) { "O lançamento mudou. Confira os dados antes de excluir." }
                        if (current != null) requireNotNull(deleteExisting).invoke(id)
                    }
                }
                withContext(NonCancellable + Dispatchers.IO) {
                    persistence.withLock { runCatching { store.delete(draftId) } }
                    _state.update { it.copy(saving = false, completed = true, persisted = false) }
                }
            } catch (cancel: CancellationException) { throw cancel
            } catch (error: Exception) { _state.update { it.copy(saving = false, errorMessage = error.message ?: "Não foi possível excluir. Confira o extrato.") } }
        }
    }

    fun close() { changes.close() }
    private fun fingerprint(transaction: TransactionEntity) = CidoRepository.sha256Hex(transaction.toString())
    private fun fromTransaction(tx: TransactionEntity) = TransactionDraft(
        amountText = PtBrNormalizer.formatMoneyCents(tx.amountCents, includeSymbol = false), counterparty = tx.counterpartyRaw,
        notes = tx.notes.orEmpty(), direction = tx.direction, occurredAtMs = tx.occurredAtEpochMs, accountId = tx.accountId,
        categoryId = tx.categoryId, subcategoryId = tx.subcategoryId, taxKind = tx.taxDeductibleKind,
        taxIdText = tx.providerTaxId?.let(br.com.cido.core.domain.tax.BrazilianTaxIdValidator::format).orEmpty(),
        beneficiaryText = tx.taxBeneficiaryName.orEmpty(), showTaxSection = tx.taxDeductibleKind != null || tx.providerTaxId != null,
    )

    fun consumeCompletion() { revision++; opened = false; _state.value = ManualEntryState() }
    private fun persist(draft: TransactionDraft) {
        store.write(draftId, CidoJson.encodeToString(StoredTransactionDraft(container.clockProvider.nowEpochMs(), draft, baseFingerprint)))
    }
    companion object {
        private const val ID = "manual-transaction"
        private const val RETENTION_MS = 7L * 86_400_000L
    }
}
