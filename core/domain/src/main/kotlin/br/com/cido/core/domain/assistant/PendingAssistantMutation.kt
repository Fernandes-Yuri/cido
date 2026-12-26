package br.com.cido.core.domain.assistant

import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.normalize.PtBrNormalizer
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Represents a write operation proposed by either the local assistant or an optional external AI.
 * Never persisted directly: requires a single explicit user confirmation via [confirmationToken].
 */
sealed interface PendingAssistantMutation {
    val confirmationToken: String
    val sourceLabel: String
    val previewTitle: String
    val previewSummary: String

    data class CreateTransaction(
        override val confirmationToken: String = EntityId.newUuidV4(),
        override val sourceLabel: String = "Local",
        val amountCents: Long,
        val direction: TransactionDirection,
        val counterpartyRaw: String,
        val categoryId: String?,
        val categoryName: String?,
        val dateIso: String,
        val occurredAtEpochMs: Long,
    ) : PendingAssistantMutation {
        override val previewTitle: String
            get() = if (direction == TransactionDirection.INCOME) "Confirmar receita" else "Confirmar despesa"
        override val previewSummary: String
            get() = "${PtBrNormalizer.formatMoneyCents(amountCents)} · $counterpartyRaw · ${categoryName ?: "Automática"} · $dateIso"
    }

    data class SetBudget(
        override val confirmationToken: String = EntityId.newUuidV4(),
        override val sourceLabel: String = "Local",
        val categoryId: String,
        val categoryName: String,
        val yearMonth: String,
        val limitCents: Long,
    ) : PendingAssistantMutation {
        override val previewTitle: String get() = "Confirmar limite mensal"
        override val previewSummary: String
            get() = "$categoryName: ${PtBrNormalizer.formatMoneyCents(limitCents)} em $yearMonth"
    }

    data class CreateGoal(
        override val confirmationToken: String = EntityId.newUuidV4(),
        override val sourceLabel: String = "Local",
        val name: String,
        val targetCents: Long,
    ) : PendingAssistantMutation {
        override val previewTitle: String get() = "Confirmar nova meta"
        override val previewSummary: String
            get() = "$name · Alvo ${PtBrNormalizer.formatMoneyCents(targetCents)}"
    }
}

/**
 * Ensures every proposed mutation is confirmed at most once and can be cancelled cleanly.
 */
class AssistantMutationCoordinator {
    private val consumedTokens = mutableSetOf<String>()
    var pending: PendingAssistantMutation? = null
        private set

    fun stage(mutation: PendingAssistantMutation): PendingAssistantMutation {
        pending = mutation
        return mutation
    }

    fun cancel(token: String) {
        if (pending?.confirmationToken == token) {
            pending = null
        }
    }

    /**
     * Returns the staged mutation exactly once for [token]; returns `null` if already confirmed,
     * cancelled, or mismatched.
     */
    fun confirmOnce(token: String): PendingAssistantMutation? {
        val current = pending ?: return null
        if (current.confirmationToken != token) return null
        if (!consumedTokens.add(token)) return null
        pending = null
        return current
    }

    fun clear() {
        pending = null
    }
}

/**
 * Parses explicit PT-BR write commands into a [PendingAssistantMutation] preview (never saving directly).
 */
object AssistantMutationCommandParser {
    private val AMOUNT_REGEX = Regex("(?:r\\$\\s*)?(\\d{1,5}(?:\\.\\d{3})*,\\d{2}|\\d{1,5}(?:\\.\\d{2})?)")
    private val TX_REGEX = Regex("^(?:lanca|lancar|registra|registrar|anota|anotar|gastei|paguei|recebi)\\b")
    private val GOAL_REGEX = Regex("^(?:criar|cria|nova)\\s+meta\\s+(.+?)\\s+(?:de|no\\s+valor\\s+de)\\s+(?:r\\$\\s*)?(\\d+(?:[.,]\\d{1,3})*)$")
    private val BUDGET_REGEX = Regex("^(?:definir|define|defina|colocar|ajustar)\\s+limite\\s+(?:de\\s+)?(?:r\\$\\s*)?(\\d+(?:[.,]\\d{1,3})*)\\s+(?:em|para)\\s+(.+)$")

    fun tryParse(
        rawQuery: String,
        universe: AssistantDataUniverse,
        today: LocalDate = LocalDate.now(ZoneOffset.ofHours(-3)),
        sourceLabel: String = "Local",
    ): PendingAssistantMutation? {
        val norm = PtBrNormalizer.stripAccents(rawQuery).lowercase().trim()
        if (norm.isEmpty()) return null

        GOAL_REGEX.find(norm)?.let { m ->
            val rawName = m.groupValues[1].trim().replaceFirstChar { it.uppercaseChar() }
            val cents = PtBrNormalizer.parsePositiveMoneyCents(m.groupValues[2]) ?: return null
            if (rawName.length < 2) return null
            return PendingAssistantMutation.CreateGoal(
                sourceLabel = sourceLabel,
                name = rawName.take(40),
                targetCents = cents,
            )
        }

        BUDGET_REGEX.find(norm)?.let { m ->
            val cents = PtBrNormalizer.parsePositiveMoneyCents(m.groupValues[1]) ?: return null
            val catTerm = m.groupValues[2].trim()
            val cat = universe.categories.firstOrNull { it.parentId == null && it.normName.contains(catTerm) }
                ?: return null
            return PendingAssistantMutation.SetBudget(
                sourceLabel = sourceLabel,
                categoryId = cat.id,
                categoryName = cat.name,
                yearMonth = universe.referenceMonth.toString(),
                limitCents = cents,
            )
        }

        if (TX_REGEX.containsMatchIn(norm)) {
            val amountMatch = AMOUNT_REGEX.find(norm) ?: return null
            val cents = PtBrNormalizer.parsePositiveMoneyCents(amountMatch.groupValues[1]) ?: return null
            val isIncome = norm.startsWith("recebi")
            val date = if (norm.contains("ontem")) today.minusDays(1) else today
            val afterAmount = norm.substring(amountMatch.range.last + 1)
                .replace(Regex("^(?:\\s+(?:de|em|no|na|com))\\s+"), " ")
                .replace(Regex("\\b(?:hoje|ontem)\\b"), "")
                .trim()
                .replaceFirstChar { it.uppercaseChar() }
                .ifEmpty { if (isIncome) "Receita" else "Despesa" }
            val matchedCat = universe.categories
                .sortedByDescending { it.normName.length }
                .firstOrNull { it.normName.length >= 3 && norm.contains(it.normName) }

            return PendingAssistantMutation.CreateTransaction(
                sourceLabel = sourceLabel,
                amountCents = cents,
                direction = if (isIncome) TransactionDirection.INCOME else TransactionDirection.EXPENSE,
                counterpartyRaw = afterAmount.take(60),
                categoryId = matchedCat?.id,
                categoryName = matchedCat?.name,
                dateIso = "${date.dayOfMonth.toString().padStart(2, '0')}/${date.monthValue.toString().padStart(2, '0')}/${date.year}",
                occurredAtEpochMs = date.atTime(12, 0).toInstant(ZoneOffset.ofHours(-3)).toEpochMilli(),
            )
        }

        return null
    }
}
