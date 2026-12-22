package br.com.jotta.ui.consultor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.jotta.core.data.local.entity.CategoryEntity
import br.com.jotta.core.designsystem.components.MoneyText
import br.com.jotta.core.designsystem.theme.JotaShapes
import br.com.jotta.core.designsystem.theme.JotaSpacing
import br.com.jotta.core.designsystem.theme.JotaTextStyles
import br.com.jotta.core.designsystem.theme.JotaTheme
import br.com.jotta.core.domain.model.FinancialSnapshot
import br.com.jotta.core.domain.model.InsightCard
import br.com.jotta.core.domain.model.InsightSeverity
import br.com.jotta.core.domain.model.LocalQueryIntent
import br.com.jotta.core.domain.model.QueryAnswer
import br.com.jotta.core.domain.normalize.PtBrNormalizer
import br.com.jotta.ui.state.JotaAppState

@Composable
fun ConsultorScreen(
    appState: JotaAppState,
    yearMonth: String,
    hideBalances: Boolean,
    categories: List<CategoryEntity>,
    openDuplicatesCount: Int,
    refreshKey: Int,
) {
    val neutrals = JotaTheme.neutrals
    val semantics = JotaTheme.semantics
    var snapshot by remember { mutableStateOf<FinancialSnapshot?>(null) }
    var insights by remember { mutableStateOf<List<InsightCard>>(emptyList()) }
    var selectedIntent by remember { mutableStateOf<LocalQueryIntent>(LocalQueryIntent.MonthBalance) }
    var answer by remember { mutableStateOf<QueryAnswer?>(null) }

    LaunchedEffect(yearMonth, categories, openDuplicatesCount, refreshKey) {
        val snap = appState.buildFinancialSnapshot(yearMonth, categories, openDuplicatesCount)
        snapshot = snap
        insights = appState.ruleEngine.evaluateInsights(snap)
        answer = appState.ruleEngine.answerQuery(selectedIntent, snap)
    }

    LaunchedEffect(selectedIntent, snapshot) {
        snapshot?.let { snap ->
            answer = appState.ruleEngine.answerQuery(selectedIntent, snap)
        }
    }

    val quickQueries: List<Pair<String, LocalQueryIntent>> = remember {
        listOf(
            "Saldo do mês" to LocalQueryIntent.MonthBalance,
            "Maiores gastos" to LocalQueryIntent.TopExpenseCategories(limit = 3),
            "Limites" to LocalQueryIntent.BudgetStatus(),
            "vs. Mês anterior" to LocalQueryIntent.CompareWithPreviousMonth,
            "Duplicatas" to LocalQueryIntent.OpenDuplicatesSummary,
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(neutrals.bgCanvas),
        contentPadding = PaddingValues(JotaSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(JotaSpacing.md),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs)) {
                Text("Consultor Local", style = JotaTextStyles.headline, color = neutrals.textPrimary)
                Text(
                    "Análises determinísticas de ${PtBrNormalizer.formatYearMonthPtBr(yearMonth)} calculadas no aparelho (SQL + RuleEngine).",
                    style = JotaTextStyles.body,
                    color = neutrals.textSecondary,
                )
            }
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                quickQueries.forEach { (label, intent) ->
                    FilterChip(
                        selected = selectedIntent == intent,
                        onClick = { selectedIntent = intent },
                        label = { Text(label) },
                    )
                }
            }
        }

        answer?.let { current ->
            item {
                Surface(
                    shape = JotaShapes.card,
                    color = neutrals.bgSurface,
                    border = BorderStroke(1.dp, neutrals.borderHairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(JotaSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                    ) {
                        Text(current.title, style = JotaTextStyles.title, color = neutrals.textPrimary)
                        current.headlineValueCents?.let { value ->
                            MoneyText(
                                amountCents = value,
                                masked = hideBalances,
                                style = JotaTextStyles.moneyHero,
                                color = if (value >= 0L) neutrals.textPrimary else semantics.expense,
                            )
                        }
                        val renderedBody = if (hideBalances) {
                            PtBrNormalizer.maskMonetaryAmountsInText(current.bodyText)
                        } else {
                            current.bodyText
                        }
                        val renderedFooter = if (hideBalances) {
                            PtBrNormalizer.maskMonetaryAmountsInText(current.footerNote)
                        } else {
                            current.footerNote
                        }
                        Text(renderedBody, style = JotaTextStyles.body, color = neutrals.textPrimary)
                        Text(renderedFooter, style = JotaTextStyles.label, color = neutrals.textSecondary)
                    }
                }
            }
        }

        item {
            Text("Insights do período", style = JotaTextStyles.title, color = neutrals.textPrimary)
        }

        items(insights, key = { it.id }) { card ->
            val (container, accent) = when (card.severity) {
                InsightSeverity.ALERT -> semantics.expenseContainer to semantics.expense
                InsightSeverity.WARNING -> semantics.warningContainer to semantics.warning
                InsightSeverity.POSITIVE -> semantics.incomeContainer to semantics.income
                InsightSeverity.INFO -> semantics.neutralInfoContainer to semantics.neutralInfo
            }
            Surface(
                shape = JotaShapes.card,
                color = container,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(JotaSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    val renderedMessage = if (hideBalances) {
                        PtBrNormalizer.maskMonetaryAmountsInText(card.message)
                    } else {
                        card.message
                    }
                    Text(card.title, style = JotaTextStyles.title, color = accent)
                    Text(renderedMessage, style = JotaTextStyles.body, color = neutrals.textPrimary)
                }
            }
        }
    }
}
