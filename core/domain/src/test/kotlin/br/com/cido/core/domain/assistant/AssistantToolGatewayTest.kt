package br.com.cido.core.domain.assistant

import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantToolGatewayTest {
    private val universe = AssistantDataUniverse(
        referenceMonth = YearMonth.of(2026, 12),
        categories = listOf(
            AssistantCategoryRef("cat_alimentacao", "Alimentação"),
            AssistantCategoryRef("cat_transporte", "Transporte"),
        ),
        transactions = listOf(
            AssistantTxRef(
                id = "1",
                amountCents = 300_000L,
                direction = TransactionDirection.INCOME,
                status = TransactionStatus.CONFIRMED,
                occurredAtEpochMs = LocalDate.of(2026, 12, 5).atTime(12, 0).toInstant(ZoneOffset.ofHours(-3)).toEpochMilli(),
                categoryId = "cat_renda",
                counterpartyRaw = "Salário",
                counterpartyNorm = "salario",
            ),
        ),
    )

    @Test
    fun `denies outbound tool execution without explicit consent and rejects unknown tools`() {
        val noConsent = OutboundConsentState(integrationEnabled = true, userConsentedToSendSummaries = false)
        assertTrue(
            AssistantToolGateway.executeReadTool("get_month_overview", universe, noConsent, requireOutboundConsent = true)
                is ToolExecutionResult.BlockedNoConsent,
        )
        assertNull(AssistantToolGateway.buildMinimalAuthorizedContext(universe, noConsent))

        val allowed = OutboundConsentState(integrationEnabled = true, userConsentedToSendSummaries = true)
        assertTrue(
            AssistantToolGateway.executeReadTool("drop_table_sql", universe, allowed, requireOutboundConsent = true)
                is ToolExecutionResult.BlockedDisallowedTool,
        )
        assertTrue(
            AssistantToolGateway.executeReadTool("propose_transaction", universe, allowed, requireOutboundConsent = true)
                is ToolExecutionResult.BlockedDisallowedTool,
        )
        val ok = AssistantToolGateway.executeReadTool("get_month_overview", universe, allowed, requireOutboundConsent = true)
        assertTrue(ok is ToolExecutionResult.Allowed)
        assertTrue((ok as ToolExecutionResult.Allowed).payloadSummary.contains("receitas_centavos=300000"))

        val structured = AssistantToolGateway.buildStructuredOutboundPayload(
            userQuery = "Quanto gastei com CLINICA_SECRETA_123?",
            universe = universe,
            context = AssistantConversationContext(),
            consent = allowed,
        )
        assertNotNull(structured)
        val wire = structured!!.toWireSummary()
        assertTrue(wire.contains("COUNTERPARTY_FILTERED_SPEND"))
        assertTrue(!wire.contains("CLINICA_SECRETA_123"))
        assertTrue(!wire.contains("clinica"))

        val blockedUnknown = AssistantToolGateway.buildStructuredOutboundPayload(
            userQuery = "Qual a previsao do tempo?",
            universe = universe,
            context = AssistantConversationContext(),
            consent = allowed,
        )
        assertNull(blockedUnknown)
    }

    @Test
    fun `mutation commands stage previews and enforce single idempotent confirmation`() {
        val coordinator = AssistantMutationCoordinator()
        val txMutation = AssistantMutationCommandParser.tryParse(
            "Lança 45,90 de padaria hoje",
            universe,
            today = LocalDate.of(2026, 12, 25),
        )
        assertTrue(txMutation is PendingAssistantMutation.CreateTransaction)
        val tx = txMutation as PendingAssistantMutation.CreateTransaction
        assertEquals(4_590L, tx.amountCents)
        assertEquals("25/12/2026", tx.dateIso)

        coordinator.stage(tx)
        val firstConfirm = coordinator.confirmOnce(tx.confirmationToken)
        assertNotNull(firstConfirm)
        val secondConfirm = coordinator.confirmOnce(tx.confirmationToken)
        assertNull(secondConfirm)

        val goal = AssistantMutationCommandParser.tryParse("Criar meta Viagem de 3000", universe)
        assertTrue(goal is PendingAssistantMutation.CreateGoal)
        assertEquals(300_000L, (goal as PendingAssistantMutation.CreateGoal).targetCents)
        coordinator.stage(goal)
        coordinator.cancel(goal.confirmationToken)
        assertNull(coordinator.confirmOnce(goal.confirmationToken))

        val budget = AssistantMutationCommandParser.tryParse("Definir limite de 800 em Alimentação", universe)
        assertTrue(budget is PendingAssistantMutation.SetBudget)
        assertEquals(80_000L, (budget as PendingAssistantMutation.SetBudget).limitCents)
        assertEquals("cat_alimentacao", (budget as PendingAssistantMutation.SetBudget).categoryId)
    }
}
