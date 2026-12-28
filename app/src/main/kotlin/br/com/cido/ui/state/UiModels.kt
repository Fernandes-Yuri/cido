package br.com.cido.ui.state

import br.com.cido.core.data.importing.CsvInspection
import br.com.cido.core.data.importing.OfxParseResult
import br.com.cido.core.domain.account.AccountMatchResult
import br.com.cido.core.domain.json.CidoJson
import br.com.cido.core.domain.json.RuleExplanationJson
import br.com.cido.core.domain.json.StoredOcrCandidateJson
import br.com.cido.core.domain.model.OcrPriceCandidate
import br.com.cido.core.domain.model.RuleExplanation
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.price.HistoricalProductPrice
import br.com.cido.core.domain.price.ProductAliasRule
import br.com.cido.core.domain.time.ClockProvider
import br.com.cido.core.domain.time.SystemClockProvider
import java.time.Instant
import java.time.YearMonth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString

data class ImportSummary(
    val inserted: Int,
    val discardedExact: Int,
    val probableDuplicates: Int,
    val skippedInvalid: Int,
)

data class PendingOfxImport(
    val parsed: OfxParseResult,
    val matchResult: AccountMatchResult,
    val suggestedAccountId: String?,
    val encoding: String = "UTF-8",
)

data class PendingCsvImport(
    val rawContent: String,
    val inspection: CsvInspection,
    val encoding: String = "UTF-8",
)

data class PriceHistoryContext(
    val history: List<HistoricalProductPrice> = emptyList(),
    val aliases: List<ProductAliasRule> = emptyList(),
    val knownUserBrands: Set<String> = emptySet(),
)

/**
 * Lightweight, in-memory snackbar message bus shared across ViewModels via [SessionCoordinator].
 */
class UiMessageBus {
    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun showMessage(message: String) {
        _statusMessage.value = message
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }
}

/**
 * Stateless formatting and query helper utilities shared across UI screens and ViewModels.
 */
object CidoUiFormatters {
    const val DEFAULT_EXTRATO_PAGE_SIZE = 200

    fun buildSqlLikePattern(rawQuery: String): String {
        val cleaned = PtBrNormalizer.stripAccents(rawQuery).lowercase().trim()
        if (cleaned.isEmpty()) return ""
        return "%$cleaned%"
    }

    fun currentYearMonthIso(clock: ClockProvider = SystemClockProvider): String =
        clock.currentYearMonth().toString()

    fun monthBoundsUtc(ym: YearMonth, clock: ClockProvider = SystemClockProvider): Pair<Long, Long> {
        val zone = clock.zoneId()
        val start = ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = ym.atEndOfMonth().atTime(23, 59, 59, 999_000_000).atZone(zone).toInstant().toEpochMilli()
        return start to end
    }

    fun formatShortDatePtBr(epochMs: Long, clock: ClockProvider = SystemClockProvider): String {
        val date = Instant.ofEpochMilli(epochMs).atZone(clock.zoneId()).toLocalDate()
        return "${date.dayOfMonth.toString().padStart(2, '0')}/${date.monthValue.toString().padStart(2, '0')}/${date.year}"
    }

    fun decodeReasonText(json: String): RuleExplanation? =
        RuleExplanationJson.decode(json)

    fun encodeOcrCandidatesJson(candidates: List<OcrPriceCandidate>): String? {
        if (candidates.isEmpty()) return null
        val dtos = candidates.map { c ->
            StoredOcrCandidateJson(
                priceCents = c.priceCents,
                priceKind = c.priceKind.name,
                minQtyMilli = c.minQuantityMilli,
                rawText = c.rawText,
                programName = c.programName,
            )
        }
        return CidoJson.encodeToString(dtos)
    }
}
