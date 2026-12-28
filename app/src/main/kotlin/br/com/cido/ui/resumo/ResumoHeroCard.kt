package br.com.cido.ui.resumo

import androidx.compose.animation.AnimatedContent
import br.com.cido.ui.cofre.guideTarget
import br.com.cido.ui.cofre.LocalTour
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.cido.core.designsystem.components.*
import br.com.cido.core.designsystem.theme.*
import br.com.cido.core.domain.model.GreetingFormatter
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.recurring.FreeBalanceBreakdown
import br.com.cido.core.domain.time.SystemClockProvider

@Composable
internal fun ResumoHeading(
    name: String?, month: String, hidden: Boolean, secure: Boolean,
    previous: () -> Unit, next: () -> Unit, toggle: () -> Unit, organize: () -> Unit,
) {
    val currentHour = remember { SystemClockProvider.currentLocalTime().hour }
    val greeting = remember(name, currentHour) { GreetingFormatter.format(name, currentHour) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(greeting, Modifier.weight(1f),
                style = CidoTextStyles.headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (secure) Icon(CidoIcons.Secure, "Proteção de tela ativa", Modifier.size(18.dp),
                tint = CidoTheme.neutrals.textSecondary)
            IconButton(onClick = toggle) {
                Icon(if (hidden) CidoIcons.Hidden else CidoIcons.Eye, if (hidden) "Mostrar" else "Ocultar")
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.weight(1f, false).background(CidoTheme.neutrals.bgSurfaceMuted, CircleShape),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = previous, modifier = Modifier.semantics { contentDescription = "Mês anterior" }) { Text("‹", fontSize = 24.sp) }
                Text(PtBrNormalizer.formatYearMonthPtBr(month).take(3) + " " + month.take(4), style = CidoTextStyles.label)
                IconButton(onClick = next, modifier = Modifier.semantics { contentDescription = "Próximo mês" }) { Text("›", fontSize = 24.sp) }
            }
            TextButton(onClick = organize) { Text("Organizar Resumo", style = CidoTextStyles.label) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ResumoHeroCard(
    balance: Long, income: Long, expense: Long, free: FreeBalanceBreakdown, hidden: Boolean,
) {
    val style = LocalCidoVisualStyle.current
    val ink = style.heroOnContent
    var details by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(Brush.linearGradient(style.heroColors), RoundedCornerShape(26.dp)).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Saldo do mês", style = CidoTextStyles.label, color = ink)
        if (hidden) MoneyText(balance, true, style = CidoTextStyles.moneyHero, color = ink, allowWrap = true)
        else AnimatedContent(targetState = balance, label = "Saldo do mês") { amount ->
            MoneyText(amount, false, style = CidoTextStyles.moneyHero, color = ink, allowWrap = true)
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.1f) 1 else 2,
        ) {
            listOf("Receitas" to income, "Despesas" to expense).forEach { (label, amount) ->
                Column(Modifier.weight(1f).background((if (style.atmosphere.dark) Color.White else Color.Black).copy(alpha = 0.14f), RoundedCornerShape(16.dp)).padding(10.dp)) {
                    Text(label, style = CidoTextStyles.label, color = ink)
                    MoneyText(amount, hidden, color = ink, style = CidoTextStyles.moneyRow.copy(fontSize = 14.sp), allowWrap = true)
                }
            }
        }
        if (free.hasCommitments) {
            Row(Modifier.fillMaxWidth().clickable { details = !details }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (details) "Saldo livre real  −" else "Saldo livre real  +", Modifier.weight(1f),
                    style = CidoTextStyles.label, color = ink)
                MoneyText(free.freeBalanceCents, hidden, color = ink)
            }
            if (free.freeBalanceCents < 0 && !hidden) {
                Text("Os compromissos pendentes superam o saldo.", color = ink, style = CidoTextStyles.label)
            }
            if (details) {
                listOf("Contas pendentes" to free.pendingRecurringCents, "Parcelas pendentes" to free.pendingInstallmentsCents)
                    .forEach { (label, amount) ->
                        Row {
                            Text(label, Modifier.weight(1f), color = ink, style = CidoTextStyles.label)
                            MoneyText(amount, hidden, color = ink, style = CidoTextStyles.label)
                        }
                    }
            }
        }
    }
}

@Composable
internal fun QuickActionsRow(manual: () -> Unit, scan: () -> Unit, imports: () -> Unit, accounts: () -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        listOf(
            Triple("Lançar", CidoIcons.Add, manual), Triple("Mercado", CidoIcons.Shopping, scan),
            Triple("Importar", CidoIcons.Import, imports), Triple("Cartões", CidoIcons.Cards, accounts),
        ).forEach { (label, icon, click) ->
            val tour = LocalTour.current
            Column(Modifier.weight(1f).guideTarget(label).clip(RoundedCornerShape(14.dp)).clickable {
                tour.advance(label)
                click()
            }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, null, Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                    .padding(12.dp).size(22.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                Text(label, style = CidoTextStyles.label, color = CidoTheme.neutrals.textPrimary)
            }
        }
    }
}
