package br.com.cido.core.designsystem.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.cido.core.designsystem.theme.*
import br.com.cido.core.domain.model.Metric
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
            Text(
                metric.title,
                Modifier.weight(1f),
                style = CidoTextStyles.label,
                color = CidoTheme.neutrals.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (wide) {
                Text(
                    value,
                    style = CidoTextStyles.moneyRow,
                    color = tone,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!wide) {
            Surface(color = tone.copy(alpha = 0.07f), shape = CidoShapes.control) {
                Text(
                    value,
                    Modifier.padding(4.dp),
                    style = CidoTextStyles.moneyRow,
                    color = tone,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
