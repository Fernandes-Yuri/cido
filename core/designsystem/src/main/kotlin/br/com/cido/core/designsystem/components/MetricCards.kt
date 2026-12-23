package br.com.cido.core.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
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
    val colors = CidoTheme.neutrals
    Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
        metrics.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                pair.forEach { metric ->
                    Surface(Modifier.weight(1f).fillMaxHeight(), shape = CidoShapes.card, color = colors.bgSurface) {
                        Column(Modifier.padding(CidoSpacing.md)) {
                            Text(metric.title, style = CidoTextStyles.label, color = colors.textSecondary)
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
                            Surface(shape = CidoShapes.control, color = if (metric.trend) colors.bgSurfaceMuted else colors.bgSurface) {
                                Text(value, Modifier.padding(4.dp), color = colors.textPrimary,
                                    style = CidoTextStyles.title.copy(fontFeatureSettings = "tnum"))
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
