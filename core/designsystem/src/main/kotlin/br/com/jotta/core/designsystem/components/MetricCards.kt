package br.com.jotta.core.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import br.com.jotta.core.designsystem.theme.*
import br.com.jotta.core.domain.model.AdaptiveMetrics
import br.com.jotta.core.domain.model.CategoryTotal
import br.com.jotta.core.domain.model.Metric
import br.com.jotta.core.domain.model.MonthTotals
import br.com.jotta.core.domain.normalize.PtBrNormalizer

@Composable
fun MetricGrid(metrics: List<Metric>, masked: Boolean) {
    val colors = JotaTheme.neutrals
    Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
        metrics.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
                pair.forEach { metric ->
                    Surface(Modifier.weight(1f).fillMaxHeight(), shape = JotaShapes.card, color = colors.bgSurface) {
                        Column(Modifier.padding(JotaSpacing.md)) {
                            Text(metric.title, style = JotaTextStyles.label, color = colors.textSecondary)
                            val value = when {
                                masked -> "••••"
                                metric.cents != null -> PtBrNormalizer.formatMoneyCents(requireNotNull(metric.cents))
                                else -> {
                                    val pct = requireNotNull(metric.percent)
                                    when {
                                        metric.trend && pct > 0 -> "↑ $pct%"
                                        metric.trend && pct < 0 -> "↓ ${-pct}%"
                                        else -> "$pct%"
                                    }
                                }
                            }
                            Surface(shape = JotaShapes.control, color = if (metric.trend) colors.bgSurfaceMuted else colors.bgSurface) {
                                Text(value, Modifier.padding(4.dp), color = colors.textPrimary,
                                    style = JotaTextStyles.title.copy(fontFeatureSettings = "tnum"))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoneyBar(label: String, cents: Long, peak: Long, color: Color) {
    Text("$label · ${PtBrNormalizer.formatMoneyCents(cents)}", color = JotaTheme.neutrals.textPrimary,
        style = JotaTextStyles.label.copy(fontFeatureSettings = "tnum"))
    val fraction = (cents.toBigInteger() * 10000.toBigInteger() / peak.toBigInteger()).toInt() / 10000f
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        drawRect(color, size = Size(size.width * fraction, size.height))
    }
}

@Composable
fun OfflineCharts(categories: List<CategoryTotal>, months: List<MonthTotals>, masked: Boolean) {
    if (masked) return
    val colors = JotaTheme.neutrals
    val accents = JotaTheme.semantics
    Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
        if (AdaptiveMetrics.hasCategories(categories)) {
            Text("Top categorias", style = JotaTextStyles.title, color = colors.textPrimary)
            val peak = categories.maxOf { it.cents }
            categories.sortedByDescending { it.cents }.take(5).forEach {
                MoneyBar(it.name, it.cents, peak, accents.neutralInfo)
            }
        }
        if (AdaptiveMetrics.hasEvolution(months)) {
            Text("Evolução · 6 meses", style = JotaTextStyles.title, color = colors.textPrimary)
            val peak = months.maxOf { maxOf(it.expense, it.income) }
            months.forEach {
                Text(PtBrNormalizer.formatYearMonthPtBr(it.month.toString()), style = JotaTextStyles.body, color = colors.textPrimary)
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
