package br.com.cido.ui.state

import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.data.repository.PaymentLedger
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.di.AppContainer
import br.com.cido.di.withDatabaseAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PaymentReviewRequest(
    val title: String,
    val amountCents: Long,
    val direction: TransactionDirection,
    val occurredAt: Long,
    val fixedAccountId: String? = null,
    val excludeTransactionId: String? = null,
    val requireLink: Boolean = false,
    val save: suspend (accountId: String, linkedTransactionId: String?) -> String,
)

data class PaymentReviewState(
    val open: Boolean = false,
    val loading: Boolean = false,
    val writing: Boolean = false,
    val title: String = "Conferir pagamento",
    val amountCents: Long = 0L,
    val accounts: List<AccountEntity> = emptyList(),
    val accountId: String? = null,
    val candidates: List<TransactionEntity> = emptyList(),
    val linkedId: String? = null,
    val fixedAccount: Boolean = false,
    val requireLink: Boolean = false,
    val error: String? = null,
    val result: String? = null,
)

/** Financial content and callbacks live only in the ViewModel. No document contents enter Bundle. */
class PaymentReviewController(private val container: AppContainer, private val scope: CoroutineScope) {
    private val mutableState = MutableStateFlow(PaymentReviewState())
    val state = mutableState.asStateFlow()
    private val preferences = container.applicationContext.getSharedPreferences("cido-payment-choice", 0)
    private var request: PaymentReviewRequest? = null
    private var job: Job? = null

    fun prepare(load: suspend () -> PaymentReviewRequest) {
        if (state.value.open) return
        mutableState.value = PaymentReviewState(open = true, loading = true)
        job = scope.launch {
            try {
                val draft = load()
                request = draft
                val accounts = withDatabaseAccess(container) { container.database.accountDao().listActive() }
                val previous = draft.fixedAccountId ?: preferences.getString("account", null)
                // An archived or absent previous choice requires a new explicit selection.
                mutableState.value = state.value.copy(title = draft.title, amountCents = draft.amountCents,
                    accounts = accounts, accountId = previous?.takeIf { id -> accounts.any { it.id == id } },
                    fixedAccount = draft.fixedAccountId != null, requireLink = draft.requireLink)
                refreshCandidates()
            } catch (cancel: CancellationException) { throw cancel
            } catch (error: Exception) {
                mutableState.value = state.value.copy(loading = false, error = error.message ?: "Não foi possível preparar a confirmação.")
            }
        }
    }

    fun selectAccount(id: String) {
        if (state.value.writing || state.value.fixedAccount || state.value.accounts.none { it.id == id }) return
        job?.cancel()
        mutableState.value = state.value.copy(accountId = id, linkedId = null, candidates = emptyList(), loading = true, error = null)
        job = scope.launch {
            try { refreshCandidates()
            } catch (cancel: CancellationException) { throw cancel
            } catch (_: Exception) { mutableState.value = state.value.copy(loading = false, error = "Não foi possível buscar lançamentos. Selecione a conta novamente.") }
        }
    }

    private suspend fun refreshCandidates() {
        val draft = request ?: return
        val account = state.value.accountId
        val candidates = if (account == null) emptyList() else withDatabaseAccess(container) {
            PaymentLedger(container.database, container.repository).candidates(account, draft.amountCents,
                draft.direction.name, draft.occurredAt, draft.excludeTransactionId)
        }
        mutableState.value = state.value.copy(loading = false, candidates = candidates)
    }

    fun selectTransaction(id: String?) {
        if (state.value.writing || state.value.loading || (id != null && state.value.candidates.none { it.id == id })) return
        mutableState.value = state.value.copy(linkedId = id, error = null)
    }

    fun confirm() {
        val draft = request ?: return
        val current = state.value
        val account = current.accountId ?: return
        if (current.writing || current.loading || current.result != null || (current.requireLink && current.linkedId == null)) return
        mutableState.value = current.copy(writing = true, error = null)
        job = scope.launch {
            try {
                val result = draft.save(account, current.linkedId)
                preferences.edit().putString("account", account).apply()
                request = null
                mutableState.value = state.value.copy(writing = false, result = result, candidates = emptyList())
            } catch (cancel: CancellationException) { throw cancel
            } catch (error: Exception) {
                mutableState.value = state.value.copy(writing = false,
                    error = error.message ?: "Não foi possível salvar. Confira o extrato e tente novamente.")
            }
        }
    }

    fun dismiss() {
        if (state.value.writing) return
        job?.cancel()
        request = null
        mutableState.value = PaymentReviewState()
    }
}
