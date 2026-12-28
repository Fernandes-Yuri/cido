package br.com.cido.ui.state

import android.net.Uri
import androidx.room.withTransaction
import br.com.cido.core.data.importing.BoundedImportReader
import br.com.cido.core.data.importing.CsvImportMapping
import br.com.cido.core.data.importing.CsvParser
import br.com.cido.core.data.importing.ImportLimits
import br.com.cido.core.data.importing.OfxParser
import br.com.cido.core.data.repository.IngestResult
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.domain.account.AccountLinkProfile
import br.com.cido.core.domain.account.AccountMatchResult
import br.com.cido.core.domain.account.AccountMatcher
import br.com.cido.core.domain.model.AccountType
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.di.AppContainer
import br.com.cido.di.withDatabaseAccess
import br.com.cido.widget.CidoBalanceWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

class PreparedStatementImport(
    val requests: List<IngestTransactionRequest>,
    val skippedRows: Int,
    val sourceType: SourceType,
    val encoding: String,
)

data class StatementImportEstimate(
    val validRows: Int,
    val newCandidates: Int,
    val exactDuplicates: Int,
    val rejectedRows: Int,
    val accountReviews: Int,
    val firstEpochMs: Long,
    val lastEpochMs: Long,
    val byAccount: Map<String, Int>,
    val encoding: String,
)

/** File IO holds no database lifetime lock. CPU parsing and bounded indexed inspection are separate. */
class StatementImportService(private val container: AppContainer) {
    private suspend fun read(uri: Uri, ofx: Boolean) = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        runInterruptible {
            val stream = container.applicationContext.contentResolver.openInputStream(uri)
                ?: error("Não foi possível abrir o arquivo. Escolha-o novamente no seletor do Android.")
            stream.use { BoundedImportReader.read(it, ofx) { job.ensureActive() } }
        }
    }

    private suspend fun profiles(): List<AccountLinkProfile> = withDatabaseAccess(container) {
        container.database.accountDao().listActive().map { account ->
            AccountLinkProfile(account.id, account.name, runCatching { AccountType.valueOf(account.accountType) }.getOrDefault(AccountType.CHECKING), account.bankId,
                account.bankCode, account.externalAccountRef, account.lastFour, account.parentAccountId, account.isArchived)
        }
    }

    suspend fun previewOfx(uri: Uri): PendingOfxImport {
        val text = read(uri, true)
        val parsed = withContext(Dispatchers.Default) {
            val job = currentCoroutineContext()
            OfxParser.parse(text.content, checkCancellation = { job.ensureActive() })
        }
        require(parsed.rows.isNotEmpty()) { "Nenhum lançamento válido no OFX. Confira o período ou exporte novamente no banco." }
        val match = AccountMatcher.matchFromOfx(profiles(), parsed.bankId, parsed.accountId)
        return PendingOfxImport(parsed, match, (match as? AccountMatchResult.Matched)?.accountId, text.encoding)
    }

    suspend fun previewCsv(uri: Uri): PendingCsvImport {
        val text = read(uri, false)
        val inspection = withContext(Dispatchers.Default) {
            val job = currentCoroutineContext()
            CsvParser.inspect(text.content) { job.ensureActive() }
        }
        require(inspection.headers.size >= 3) { "CSV precisa conter data, descrição e valor. Confira o separador e exporte novamente." }
        return PendingCsvImport(text.content, inspection, text.encoding)
    }

    suspend fun prepareOfx(preview: PendingOfxImport, accountId: String): PreparedStatementImport = withContext(Dispatchers.Default) {
        val job = currentCoroutineContext()
        PreparedStatementImport(preview.parsed.rows.map { row ->
            job.ensureActive()
            IngestTransactionRequest(accountId, row.amountCents, row.direction, row.occurredAtEpochMs,
                zoneOffsetMinutes = row.zoneOffsetMinutes, counterpartyRaw = row.counterpartyRaw,
                sourceType = SourceType.OFX, externalId = row.externalId, payloadHash = row.payloadHash, rawMetadataJson = row.rawMetadata)
        }, preview.parsed.skippedRows, SourceType.OFX, preview.encoding)
    }

    suspend fun prepareCsv(preview: PendingCsvImport, mapping: CsvImportMapping, fallback: String): PreparedStatementImport {
        val accounts = profiles()
        return withContext(Dispatchers.Default) {
            val job = currentCoroutineContext()
            val parsed = CsvParser.parse(preview.rawContent, mapping, checkCancellation = { job.ensureActive() })
            require(parsed.rows.isNotEmpty()) { "Nenhuma linha válida. Confira as colunas, formato da data e separador decimal." }
            PreparedStatementImport(parsed.rows.map { row ->
                job.ensureActive()
                val match = AccountMatcher.matchFromCsvIdentifier(accounts, row.accountIdentifier)
                val review = row.accountIdentifier != null && match !is AccountMatchResult.Matched
                IngestTransactionRequest((match as? AccountMatchResult.Matched)?.accountId ?: fallback,
                    row.amountCents, row.direction, row.occurredAtEpochMs, zoneOffsetMinutes = row.zoneOffsetMinutes,
                    counterpartyRaw = row.counterpartyRaw,
                    notes = if (review) "Identificador de conta não confirmado no CSV — revise a conta escolhida." else null,
                    sourceType = SourceType.CSV, externalId = row.externalId, payloadHash = row.payloadHash,
                    initialStatus = if (review) TransactionStatus.PENDING_REVIEW else TransactionStatus.CONFIRMED)
            }, parsed.skippedRows, SourceType.CSV, preview.encoding)
        }
    }

    suspend fun estimate(batch: PreparedStatementImport): StatementImportEstimate = withDatabaseAccess(container) {
        require(batch.requests.isNotEmpty() && batch.requests.size <= ImportLimits.MAX_RECORDS) { ImportLimits.DESCRIPTION }
        container.database.withTransaction {
            val accountIds = batch.requests.map { it.accountId }.toSet()
            validateAccounts(accountIds)
            val external = mutableSetOf<String>()
            val hashes = mutableSetOf<Pair<String, String>>()
            val job = currentCoroutineContext()
            // At most 301 bind arguments, comfortably below legacy SQLite's 999 limit.
            batch.requests.chunked(100).forEach { chunk ->
                job.ensureActive()
                container.database.transactionSourceDao().importDuplicateSources(batch.sourceType.name,
                    chunk.mapNotNull { it.externalId }.distinct(), chunk.map { it.accountId }.distinct(),
                    chunk.map { it.payloadHash }.distinct()).forEach { source ->
                    if (source.sourceType == batch.sourceType.name) source.externalId?.let { external.add(it) }
                    hashes.add(source.accountId to source.payloadHash)
                }
            }
            var duplicates = 0
            batch.requests.forEach { request ->
                job.ensureActive()
                if ((!request.externalId.isNullOrBlank() && request.externalId in external) ||
                    (request.accountId to request.payloadHash) in hashes) duplicates++ else {
                    request.externalId?.takeIf { it.isNotBlank() }?.let { external.add(it) }
                    hashes.add(request.accountId to request.payloadHash)
                }
            }
            StatementImportEstimate(batch.requests.size, batch.requests.size - duplicates, duplicates,
                batch.skippedRows, batch.requests.count { it.initialStatus == TransactionStatus.PENDING_REVIEW },
                batch.requests.minOf { it.occurredAtEpochMs }, batch.requests.maxOf { it.occurredAtEpochMs },
                batch.requests.groupingBy { it.accountId }.eachCount(), batch.encoding)
        }
    }

    suspend fun commit(batch: PreparedStatementImport, onProgress: (Int, Int) -> Unit = { _, _ -> }): ImportSummary =
        withDatabaseAccess(container) {
            val results = container.database.withTransaction {
                validateAccounts(batch.requests.map { it.accountId }.toSet())
                container.repository.ingestBatch(batch.requests, container.clockProvider.nowEpochMs(), onProgress)
            }
            val inserted = results.count { it is IngestResult.Inserted }
            val reviews = results.zip(batch.requests).count { (result, request) ->
                result is IngestResult.Inserted && (result.duplicateCandidatesCreated > 0 || request.initialStatus == TransactionStatus.PENDING_REVIEW)
            }
            if (inserted > 0) runCatching { CidoBalanceWidgetProvider.requestUpdate(container.applicationContext) }
            ImportSummary(inserted, results.size - inserted, reviews, batch.skippedRows)
        }

    private suspend fun validateAccounts(accountIds: Set<String>) {
        accountIds.forEach { id ->
            val account = container.database.accountDao().getById(id)
            require(account != null && !account.isArchived) { "Uma conta da importação não está ativa. Volte e escolha uma conta ou cartão ativo." }
        }
    }
}
