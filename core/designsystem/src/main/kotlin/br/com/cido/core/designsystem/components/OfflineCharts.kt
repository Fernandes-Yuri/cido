package br.com.cido.core.designsystem.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.cido.core.designsystem.theme.*
import br.com.cido.core.domain.model.*
import br.com.cido.core.domain.normalize.PtBrNormalizer
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

@Composable
fun OfflineCharts(categories: List<CategoryTotal>, months: List<MonthTotals>, masked: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        CategoryDonutChart(categories, masked)
        MonthlyEvolutionChart(months, masked)
    }
}

@Composable
fun CategoryDonutChart(categories: List<CategoryTotal>, masked: Boolean) {
    CidoSurfaceCard {
        Text("Despesas por categoria", style = CidoTextStyles.title)
        if (masked || !AdaptiveMetrics.hasCategories(categories)) {
            Text(if (masked) "Valores ocultos" else "Registre despesas em duas categorias para comparar sua participação.")
            return@CidoSurfaceCard
        }
        val slices = remember(categories) { ChartScale.slices(categories) }
        var selected by remember(categories) { mutableIntStateOf(-1) }
        val primary = MaterialTheme.colorScheme.primary
        val palette = listOf(0xff5866cf, 0xffb275ca, 0xff5c9ac5, 0xff936aba, 0xff667991, 0xff3e82aa)
        val colors = slices.indices.map { lerp(Color(palette[it % palette.size]), primary, if (it == 0) 0.78f else 0.18f) }
        val total = remember(categories) {
            NumberFormat.getCurrencyInstance(Locale.forLanguageTag("pt-BR"))
                .format(BigDecimal(slices.sumOf { it.category.cents.toBigInteger() }, 2))
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(208.dp)) {
                var angle = -90f
                slices.forEachIndexed { index, slice ->
                    val sweep = 360f * slice.basisPoints / ChartScale.FULL
                    val active = selected == index
                    val width = (if (active) 22.dp else 15.dp).toPx()
                    val rounded = sweep > 20f && slices.all { it.basisPoints > 560 }
                    val gap = if (rounded) (if (active) 17f else 13f) else minOf(3f, sweep / 4)
                    if (sweep > 0f) drawArc(
                        color = colors[index].copy(alpha = if (selected < 0 || active) 1f else 0.42f),
                        startAngle = angle + gap / 2, sweepAngle = sweep - gap, useCenter = false,
                        topLeft = Offset(14.dp.toPx(), 14.dp.toPx()),
                        size = Size(size.width - 28.dp.toPx(), size.height - 28.dp.toPx()),
                        style = Stroke(width, cap = if (rounded) StrokeCap.Round else StrokeCap.Butt),
                    )
                    angle += sweep
                }
            }
            Column(Modifier.widthIn(max = 138.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (selected < 0) "Total" else slices[selected].category.name,
                    style = CidoTextStyles.label, maxLines = 2)
                Text(if (selected < 0) total else PtBrNormalizer.formatMoneyCents(slices[selected].category.cents),
                    style = CidoTextStyles.moneyRow)
            }
        }
        slices.forEachIndexed { i, slice ->
            Row(Modifier.fillMaxWidth().background(
                if (selected == i) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                RoundedCornerShape(12.dp),
            ).clickable { selected = if (selected == i) -1 else i }.heightIn(min = 48.dp).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(colors[i], CircleShape))
                Text(slice.category.name, Modifier.weight(1f), style = CidoTextStyles.body)
                Text(BigDecimal.valueOf(slice.basisPoints.toLong(), 2).stripTrailingZeros().toPlainString().replace('.', ',') + "%",
                    style = CidoTextStyles.label.copy(fontFeatureSettings = "tnum"))
                MoneyText(slice.category.cents, false, style = CidoTextStyles.moneyRow)
            }
        }
    }
}

@Composable
fun MonthlyEvolutionChart(months: List<MonthTotals>, masked: Boolean) {
    CidoSurfaceCard {
        Text("Evolução mensal", style = CidoTextStyles.title)
        if (masked || !AdaptiveMetrics.hasEvolution(months)) {
            Text(if (masked) "Valores ocultos" else "Com lançamentos em dois meses, você poderá comparar receitas e despesas.")
            return@CidoSurfaceCard
        }
        val bars = remember(months) { ChartScale.bars(months) }
        var selected by remember(months) { mutableIntStateOf(months.indexOfLast { it.income > 0 || it.expense > 0 }) }
        var ready by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { ready = true }
        val progress by animateFloatAsState(if (ready) 1f else 0f, tween(360), label = "Barras mensais")
        val semantic = CidoTheme.semantics
        val trail = CidoTheme.neutrals.borderHairline
        Row(Modifier.fillMaxWidth()) {
            bars.forEachIndexed { i, entry ->
                val month = PtBrNormalizer.formatYearMonthPtBr(entry.totals.month.toString())
                Column(Modifier.weight(1f).background(
                    if (i == selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, RoundedCornerShape(12.dp),
                ).clickable { selected = i }.padding(vertical = 8.dp).semantics { contentDescription = month },
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Canvas(Modifier.height(108.dp).fillMaxWidth()) {
                        val width = size.width * 0.23f
                        fun bar(x: Float, scale: Int, color: Color) {
                            val height = size.height * progress * scale / ChartScale.FULL
                            val radius = CornerRadius(width / 2)
                            drawRoundRect(trail, Offset(x, 0f), Size(width, size.height), radius)
                            if (height > 0f) drawRoundRect(color, Offset(x, size.height - height), Size(width, height), radius)
                        }
                        bar(size.width * 0.22f, entry.incomeScale, semantic.income)
                        bar(size.width * 0.55f, entry.expenseScale, semantic.expense)
                    }
                    Text(month.take(3).replaceFirstChar { it.uppercase() }, style = CidoTextStyles.label)
                }
            }
        }
        Text(PtBrNormalizer.formatYearMonthPtBr(months[selected].month.toString()), style = CidoTextStyles.label)
        listOf("Receitas" to months[selected].income, "Despesas" to months[selected].expense).forEachIndexed { i, pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(pair.first, style = CidoTextStyles.body)
                MoneyText(pair.second, false, color = if (i == 0) semantic.income else semantic.expense)
            }
        }
    }
}
