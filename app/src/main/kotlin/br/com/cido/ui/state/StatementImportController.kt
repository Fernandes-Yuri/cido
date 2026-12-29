package br.com.cido.ui.state

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import br.com.cido.core.data.importing.CsvImportMapping
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class StatementImportPhase { IDLE, RESUME, READING, CONFIGURING, ANALYZING, READY, WRITING, SUCCESS, ERROR, CANCELLED }

data class StatementImportState(
    val phase: StatementImportPhase = StatementImportPhase.IDLE,
    val kind: String = "OFX",
    val ofx: PendingOfxImport? = null,
    val csv: PendingCsvImport? = null,
    val accountId: String? = null,
    val mapping: CsvImportMapping = CsvImportMapping(0, 2, 1),
    val estimate: StatementImportEstimate? = null,
    val result: ImportSummary? = null,
    val processed: Int = 0,
    val total: Int = 0,
    val message: String? = null,
)

/** Only the document reference, column indices and account ID are saved. Never the file/rows. */
class StatementImportController(
    private val context: Context,
    private val service: StatementImportService,
    private val savedState: SavedStateHandle,
    private val messages: UiMessageBus,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(StatementImportState(
        phase = if (savedState.get<String>(KEY_URI) == null) StatementImportPhase.IDLE else StatementImportPhase.RESUME,
        kind = savedState[KEY_KIND] ?: "OFX",
        accountId = savedState[KEY_ACCOUNT],
        message = if (savedState.get<Boolean>(KEY_WRITING) == true)
            "O resultado da importação anterior não foi exibido. Confira o extrato antes de reler e confirmar novamente." else null,
    ))
    val state = _state.asStateFlow()
    private var job: Job? = null
    @Volatile private var generation = 0L
    private var batch: PreparedStatementImport? = null
    private val busy get() = _state.value.phase in setOf(StatementImportPhase.READING, StatementImportPhase.ANALYZING, StatementImportPhase.WRITING)

    fun select(uri: Uri, kind: String) {
        if (busy) { messages.showMessage("Aguarde ou cancele a importação atual."); return }
        require(kind == "OFX" || kind == "CSV")
        require(uri.toString().length <= 8192) { "Referência de arquivo inválida. Escolha o documento novamente." }
        releaseGrant()
        savedState[KEY_URI] = uri.toString()
        savedState[KEY_KIND] = kind
        savedState.remove<String>(KEY_ACCOUNT)
        savedState.remove<IntArray>(KEY_COLUMNS)
        savedState.remove<String>(KEY_DATE)
        savedState.remove<Boolean>(KEY_HEADER)
        savedState.remove<Boolean>(KEY_WRITING)
        _state.value = StatementImportState(kind = kind)
        read()
    }

    fun read() {
        if (busy) return
        val uri = savedState.get<String>(KEY_URI)?.let(Uri::parse) ?: return
        val id = ++generation
        val kind = savedState.get<String>(KEY_KIND) ?: "OFX"
        _state.value = StatementImportState(phase = StatementImportPhase.READING, kind = kind,
            accountId = savedState[KEY_ACCOUNT])
        job = scope.launch {
            try {
                acquireGrant(uri)
                val ofx = if (kind == "OFX") service.previewOfx(uri) else null
                val csv = if (kind == "CSV") service.previewCsv(uri) else null
                if (generation != id) return@launch
                val mapping = csv?.let { restoreMapping(it) } ?: CsvImportMapping(0, 2, 1)
                val account = savedState.get<String>(KEY_ACCOUNT) ?: ofx?.suggestedAccountId
                _state.value = StatementImportState(StatementImportPhase.CONFIGURING, kind, ofx, csv,
                    accountId = account, mapping = mapping)
                account?.let { savedState[KEY_ACCOUNT] = it }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { failure(id, error) }
        }
    }

    fun setAccount(id: String) {
        if (busy) return
        savedState[KEY_ACCOUNT] = id
        _state.update { it.copy(accountId = id) }
    }

    fun setMapping(mapping: CsvImportMapping) {
        if (busy) return
        savedState[KEY_COLUMNS] = intArrayOf(mapping.dateColumn, mapping.amountColumn, mapping.descriptionColumn,
            mapping.directionColumn ?: -1, mapping.externalIdColumn ?: -1, mapping.accountIdentifierColumn ?: -1,
            mapping.delimiter.code, mapping.decimalSeparator.code, mapping.skipRows)
        savedState[KEY_DATE] = mapping.dateFormat
        savedState[KEY_HEADER] = mapping.hasHeader
        _state.update { it.copy(mapping = mapping) }
    }

    private fun restoreMapping(csv: PendingCsvImport): CsvImportMapping {
        val columns = savedState.get<IntArray>(KEY_COLUMNS)
        if (columns != null && columns.size in 8..9) return CsvImportMapping(columns[0], columns[1], columns[2],
            columns[3].takeIf { it >= 0 }, columns[4].takeIf { it >= 0 }, columns[5].takeIf { it >= 0 },
            columns[6].toChar(), columns[7].toChar(), savedState[KEY_DATE] ?: "dd/MM/yyyy", savedState[KEY_HEADER] ?: true, columns.getOrNull(8) ?: 0)
        return CsvImportMapping(0, 2, 1, delimiter = csv.inspection.delimiter,
            decimalSeparator = if (csv.inspection.delimiter == ';') ',' else '.', skipRows = csv.inspection.suggestedSkipRows)
    }

    fun analyze() {
        if (busy) return
        val snapshot = _state.value
        val account = snapshot.accountId ?: return
        val id = ++generation
        _state.update { it.copy(phase = StatementImportPhase.ANALYZING, message = null) }
        job = scope.launch {
            try {
                if (snapshot.kind == "CSV") require(setOf(snapshot.mapping.dateColumn, snapshot.mapping.amountColumn,
                    snapshot.mapping.descriptionColumn).size == 3) { "Data, descrição e valor precisam usar colunas diferentes." }
                val prepared = if (snapshot.kind == "OFX") service.prepareOfx(requireNotNull(snapshot.ofx), account)
                    else service.prepareCsv(requireNotNull(snapshot.csv), snapshot.mapping, account)
                val estimate = service.estimate(prepared)
                if (generation == id) {
                    batch = prepared
                    _state.update { it.copy(phase = StatementImportPhase.READY, estimate = estimate) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { failure(id, error) }
        }
    }

    fun backToConfiguration() {
        if (busy) return
        batch = null
        _state.update { it.copy(phase = StatementImportPhase.CONFIGURING, estimate = null, message = null) }
    }

    fun confirm() {
        if (_state.value.phase != StatementImportPhase.READY) return
        val prepared = batch ?: return
        val id = ++generation
        savedState[KEY_WRITING] = true
        _state.update { it.copy(phase = StatementImportPhase.WRITING, processed = 0, total = prepared.requests.size) }
        job = scope.launch {
            try {
                val result = service.commit(prepared) { done, total ->
                    checkOperationGeneration(id)
                    _state.update { if (generation == id) it.copy(processed = done, total = total) else it }
                }
                if (generation == id) {
                    batch = null
                    clearReference()
                    _state.update { StatementImportState(phase = StatementImportPhase.SUCCESS, kind = it.kind, result = result) }
                    messages.showMessage("Importação concluída: ${result.inserted} novos, ${result.discardedExact} duplicados, ${result.skippedInvalid} rejeitados, ${result.probableDuplicates} para revisar.")
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { failure(id, error) }
        }
    }

    private fun checkOperationGeneration(id: Long) {
        // The repository checks its actual coroutine context too; this invalidates stale UI callbacks.
        if (generation != id) throw CancellationException("Importação cancelada")
    }

    fun cancel() {
        val wasWriting = _state.value.phase == StatementImportPhase.WRITING
        generation++
        job?.cancel()
        batch = null
        _state.update { StatementImportState(phase = StatementImportPhase.CANCELLED, kind = it.kind,
            message = if (wasWriting) "Gravação interrompida. O lote é salvo inteiro ou não é salvo; confira o extrato antes de repetir."
            else "Importação cancelada antes da gravação.") }
    }

    fun reset() {
        if (busy) return
        generation++
        batch = null
        clearReference()
        _state.value = StatementImportState()
    }

    private fun failure(id: Long, error: Exception) {
        if (generation == id) _state.update { it.copy(phase = StatementImportPhase.ERROR,
            message = if (error is IllegalArgumentException || error is SecurityException) error.message
                else "Não foi possível concluir. Confira o extrato e escolha novamente um arquivo OFX/CSV de texto.") }
    }

    fun close() { generation++; job?.cancel(); releaseGrant() }

    private fun acquireGrant(uri: Uri) {
        if (uri.scheme != "content" || savedState.get<Boolean>(KEY_GRANT) == true) return
        val existing = context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        if (!existing) {
            val acquired = runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.isSuccess
            savedState[KEY_GRANT] = acquired
        }
    }

    private fun releaseGrant() {
        val uri = savedState.get<String>(KEY_URI)
        if (uri != null && savedState.get<Boolean>(KEY_GRANT) == true) runCatching {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        savedState.remove<Boolean>(KEY_GRANT)
    }

    private fun clearReference() {
        releaseGrant()
        listOf(KEY_URI, KEY_KIND, KEY_ACCOUNT, KEY_COLUMNS, KEY_DATE, KEY_HEADER, KEY_WRITING).forEach { savedState.remove<Any>(it) }
    }

    companion object {
        private const val KEY_URI = "statement_document_uri"
        private const val KEY_KIND = "statement_kind"
        private const val KEY_ACCOUNT = "statement_account_id"
        private const val KEY_COLUMNS = "statement_columns"
        private const val KEY_DATE = "statement_date_format"
        private const val KEY_HEADER = "statement_has_header"
        private const val KEY_WRITING = "statement_previous_write"
        private const val KEY_GRANT = "statement_owned_read_grant"
    }
}
