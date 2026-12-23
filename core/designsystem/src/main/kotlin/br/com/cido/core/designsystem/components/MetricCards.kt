package br.com.cido.core.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import br.com.cido.core.designsystem.theme.*
import br.com.cido.core.domain.model.AdaptiveMetrics
import br.com.cido.core.domain.model.CategoryTotal
import br.com.cido.core.domain.model.Metric
import br.com.cido.core.domain.model.MonthTotals
import br.com.cido.core.domain.normalize.PtBrNormalizer

@Composable
fun MetricGrid(metrics: List<Metric>, masked: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (metrics.size % 2 == 1) MetricTile(metrics.first(), masked, Modifier.fillMaxWidth(), true)
        metrics.drop(metrics.size % 2).chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { MetricTile(it, masked, Modifier.weight(1f).fillMaxHeight(), false) }
            }
        }
    }
}

@Composable
private fun MetricTile(metric: Metric, masked: Boolean, modifier: Modifier, wide: Boolean) {
    val semantic = CidoTheme.semantics
    val percent = metric.percent ?: 0L
    val value = when {
        masked -> "••••"
        metric.cents != null -> PtBrNormalizer.formatMoneyCents(requireNotNull(metric.cents))
        metric.trend && percent > 0 -> "↑ $percent%"
        metric.trend && percent < 0 -> "↓ ${percent.toBigInteger().abs()}%"
        else -> "$percent%"
    }
    val tone = when {
        masked || !metric.trend || percent == 0L -> MaterialTheme.colorScheme.primary
        percent > 0 -> semantic.expense
        else -> semantic.income
    }
    CidoSurfaceCard(modifier) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(if (metric.trend) CidoIcons.Trend else CidoIcons.Bars, null, Modifier.size(18.dp), tint = tone)
            Text(metric.title, Modifier.weight(1f), style = CidoTextStyles.label, color = CidoTheme.neutrals.textSecondary)
            if (wide) Text(value, style = CidoTextStyles.moneyRow, color = tone)
        }
        if (!wide) {
            Surface(color = tone.copy(alpha = 0.07f), shape = CidoShapes.control) {
                Text(value, Modifier.padding(4.dp), style = CidoTextStyles.moneyRow, color = tone)
            }
        }
    }
}

@Composable
private fun MoneyBar(label: String, cents: Long, peak: Long, color: Color) {
    Text("$label · ${PtBrNormalizer.formatMoneyCents(cents)}", color = CidoTheme.neutrals.textPrimary,
        style = CidoTextStyles.label.copy(fontFeatureSettings = "tnum"))
    val fraction = (cents.toBigInteger() * 10000.toBigInteger() / peak.toBigInteger()).toInt() / 10000f
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        drawRect(color, size = Size(size.width * fraction, size.height))
    }
}

@Composable
fun OfflineCharts(categories: List<CategoryTotal>, months: List<MonthTotals>, masked: Boolean) {
    if (masked) return
    val colors = CidoTheme.neutrals
    val accents = CidoTheme.semantics
    Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
        if (AdaptiveMetrics.hasCategories(categories)) {
            Text("Top categorias", style = CidoTextStyles.title, color = colors.textPrimary)
            val peak = categories.maxOf { it.cents }
            categories.sortedByDescending { it.cents }.take(5).forEach {
                MoneyBar(it.name, it.cents, peak, accents.neutralInfo)
            }
        }
        if (AdaptiveMetrics.hasEvolution(months)) {
            Text("Evolução · 6 meses", style = CidoTextStyles.title, color = colors.textPrimary)
            val peak = months.maxOf { maxOf(it.expense, it.income) }
            months.forEach {
                Text(PtBrNormalizer.formatYearMonthPtBr(it.month.toString()), style = CidoTextStyles.body, color = colors.textPrimary)
                if (it.income == 0L && it.expense == 0L) {
                    Text("Sem movimentação", color = colors.textSecondary)
                } else {
                    MoneyBar("Receitas", it.income, peak, accents.income)
                    MoneyBar("Despesas", it.expense, peak, accents.expense)
                }
            }
        }
    }
}
