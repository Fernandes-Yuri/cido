package br.com.cido.ui.onboarding

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.designsystem.components.*
import br.com.cido.core.designsystem.theme.*
import br.com.cido.core.domain.model.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.cido.ui.state.CidoUiFormatters
import br.com.cido.ui.state.CofreViewModel
import br.com.cido.ui.resumo.OrganizeDashboard
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(
    profile: LocalProfileEntity,
    onComplete: (Appearance, Boolean) -> Unit,
    onRestoreBackup: () -> Unit,
    authenticationMessage: String? = null,
) {
    Editor(profile, emptyList(), onComplete, onRestoreBackup, null, authenticationMessage = authenticationMessage)
}

@Composable
fun AppearanceStudioScreen(appState: CofreViewModel, profile: LocalProfileEntity, close: () -> Unit) {
    BackHandler(onBack = close)
    val scope = rememberCoroutineScope()
    val transactions by appState.transactions.collectAsStateWithLifecycle(initialValue = emptyList())
    val selected = remember { CidoUiFormatters.currentYearMonthIso() }
    val month = remember(selected, transactions) {
        val (start, end) = CidoUiFormatters.monthBoundsUtc(YearMonth.parse(selected))
        transactions.filter { it.status == TransactionStatus.CONFIRMED.name && it.occurredAtEpochMs in start..end }
    }
    var organize by remember { mutableStateOf(false) }
    if (organize) OrganizeDashboard(DashboardLayoutConfig.parse(profile.dashboardLayoutJson), { organize = false }) { layout ->
        scope.launch {
            appState.updateProfile { it.copy(dashboardLayoutJson = layout.toJson()) }
            organize = false
        }
    }
    Editor(profile, month, { choice, _ ->
        scope.launch {
            appState.updateProfile { choice.applyTo(it) }
            close()
        }
    }, null, close, { organize = true })
}

@Composable
private fun Editor(
    profile: LocalProfileEntity,
    transactions: List<TransactionEntity>,
    save: (Appearance, Boolean) -> Unit,
    restore: (() -> Unit)?,
    close: (() -> Unit)?,
    organize: (() -> Unit)? = null,
    authenticationMessage: String? = null,
) {
    val onboarding = close == null
    var draft by remember(profile.id) { mutableStateOf(profile.appearance()) }
    var bio by remember { mutableStateOf(profile.biometricLockEnabled) }
    CidoTheme(
        preset = draft.preset, mode = draft.mode, dynamicColorEnabled = draft.dynamic,
        atmosphere = draft.fixedAtmosphere, customArgb = draft.custom, cardStyle = draft.cards,
        density = draft.density, updateSystemBars = false,
    ) {
        Surface(color = CidoTheme.neutrals.bgCanvas, modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.then(if (onboarding) Modifier.systemBarsPadding() else Modifier).imePadding()) {
                val keepPreview = maxHeight >= 540.dp
                Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        CidoBrandMark(size = 32.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(if (onboarding) "Cido" else "Estúdio de Aparência",
                            style = CidoTextStyles.title, modifier = Modifier.weight(1f))
                        if (close != null) TextButton(onClick = close) { Text("Voltar") }
                        else TextButton(onClick = { save(profile.appearance(), false) }) { Text("Pular") }
                    }
                    authenticationMessage?.let { Text(it, style = CidoTextStyles.body) }
                    if (keepPreview) PreviewCard(draft.name, transactions, profile.hideBalancesDefault)
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (!keepPreview) PreviewCard(draft.name, transactions, profile.hideBalancesDefault)
                        if (onboarding) {
                            Text("Um espaço só seu", style = CidoTextStyles.headline)
                            Text("Seus dados ficam neste aparelho. Você escolhe se quer fazer backup.",
                                color = CidoTheme.neutrals.textSecondary)
                            if (restore != null) TextButton(onClick = restore) { Text("Já tenho backup (Restaurar no Cofre)") }
                        }
                        OutlinedTextField(
                            value = draft.name, onValueChange = { draft = draft.copy(name = it.take(40)) },
                            singleLine = true, label = { Text("Seu nome (opcional)") }, modifier = Modifier.fillMaxWidth(),
                        )
                        Text("Atmosfera", style = CidoTextStyles.title)
                        Choices {
                            Choice("Sistema", draft.mode == ThemeMode.SYSTEM) { draft = draft.copy(mode = ThemeMode.SYSTEM) }
                            SurfaceAtmosphere.entries.forEach { scene ->
                                Choice(scene.label, draft.fixedAtmosphere == scene) {
                                    draft = draft.copy(atmosphere = scene, mode = if (scene.dark) ThemeMode.DARK else ThemeMode.LIGHT)
                                }
                            }
                        }
                        AccentPicker(draft) { draft = it }
                        if (organize != null) TextButton(onClick = organize) { Text("Organizar Resumo") }
                        if (!onboarding) {
                            Text("Cartões", style = CidoTextStyles.title)
                            Choices {
                                CardVisualStyle.entries.forEach { style ->
                                    Choice(style.label, draft.cards == style) { draft = draft.copy(cards = style) }
                                }
                            }
                            Text("Espaçamento", style = CidoTextStyles.title)
                            Choices {
                                UiDensity.entries.forEach { value ->
                                    Choice(value.label, draft.density == value) { draft = draft.copy(density = value) }
                                }
                            }
                            Text("Ícone na tela inicial", style = CidoTextStyles.title)
                            Choices {
                                AppIconVariant.entries.forEach { icon ->
                                    FilterChip(selected = draft.icon == icon, onClick = { draft = draft.copy(icon = icon) },
                                        label = { Text(icon.label) }, leadingIcon = {
                                            val background = when (icon) {
                                                AppIconVariant.SLATE_INDIGO -> 0xFF233B65
                                                AppIconVariant.EMERALD -> 0xFF075343
                                                AppIconVariant.MONOCHROME_DARK -> 0xFF101115
                                                AppIconVariant.WARM_AMBER -> 0xFF733E09
                                                AppIconVariant.PLUM -> 0xFF592D52
                                            }
                                            CidoBrandMark(Modifier.background(Color(background), RoundedCornerShape(6.dp)),
                                                24.dp, Color.White, Color.White)
                                        })
                                }
                            }
                        }
                        Text("Como usar o Cido", style = CidoTextStyles.title)
                        Choices {
                            ExperienceMode.entries.forEach { mode ->
                                Choice(mode.label, draft.experience == mode) { draft = draft.copy(experience = mode) }
                            }
                        }
                        Text(if (draft.experience == ExperienceMode.ESSENTIAL)
                            "Saldo, lançamentos, metas e orçamentos. Cartões e contas fixas aparecem quando você os cadastrar."
                        else "Veja também faturas, parcelas e compromissos desde o início.",
                            color = CidoTheme.neutrals.textSecondary)
                        if (onboarding) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Bloqueio biométrico", Modifier.weight(1f))
                            Switch(checked = bio, onCheckedChange = { bio = it })
                        }
                    }
                    Button(onClick = { save(draft, bio) }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(if (onboarding) "Entrar no Cido" else "Salvar aparência")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun Choice(label: String, selected: Boolean, click: () -> Unit) {
    FilterChip(selected = selected, onClick = click, label = { Text(label) })
}

@Composable
private fun AccentPicker(draft: Appearance, update: (Appearance) -> Unit) {
    val hsv = remember { FloatArray(3).also {
        android.graphics.Color.colorToHSV((draft.custom ?: 0xff456cc4L).toInt(), it)
    } }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    var saturation by remember { mutableFloatStateOf(hsv[1]) }
    fun change() = update(draft.copy(custom = Color.hsv(hue, saturation, 0.85f).toArgb().toLong() and 0xffffffffL, dynamic = false))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Cor de destaque", style = CidoTextStyles.title, modifier = Modifier.weight(1f))
        Text("Contraste AA", style = CidoTextStyles.label, color = MaterialTheme.colorScheme.primary)
    }
    val dark = LocalCidoVisualStyle.current.atmosphere.dark
    Choices {
        Choice("Cor livre", draft.custom != null && !draft.dynamic) { change() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Choice("Dinâmica", draft.dynamic) { update(draft.copy(dynamic = true)) }
        }
        CidoThemeTokens.presets.forEach { spec ->
            FilterChip(
                selected = !draft.dynamic && draft.custom == null && spec.preset == draft.preset,
                onClick = { update(draft.copy(preset = spec.preset, custom = null, dynamic = false)) },
                leadingIcon = { Box(Modifier.size(16.dp).background(Color(if (dark) spec.primaryDark else spec.primaryLight), CircleShape)) },
                label = { Text(spec.labelPtBr) },
            )
        }
    }
    if (draft.custom != null && !draft.dynamic) {
        Text("Matiz · ${hue.toInt()}°")
        Box(Modifier.fillMaxWidth().height(8.dp).background(
            Brush.horizontalGradient((0..12).map { Color.hsv(it * 30f, 0.8f, 0.85f) }), CircleShape))
        Slider(value = hue, onValueChange = { hue = it; change() }, valueRange = 0f..360f)
        Text("Saturação · ${(saturation * 100).toInt()}%")
        Slider(value = saturation, onValueChange = { saturation = it; change() })
    }
}

@Composable
private fun PreviewCard(name: String, transactions: List<TransactionEntity>, masked: Boolean) {
    val style = LocalCidoVisualStyle.current
    val currentHour = remember { br.com.cido.core.domain.time.SystemClockProvider.currentLocalTime().hour }
    val greeting = remember(name, currentHour) { GreetingFormatter.format(name, currentHour) }
    val balance = remember(transactions) {
        transactions.sumOf {
            when (it.direction) {
                TransactionDirection.INCOME.name -> it.amountCents
                TransactionDirection.EXPENSE.name -> -it.amountCents
                else -> 0L
            }
        }
    }
    val latest = remember(transactions) { transactions.maxByOrNull { it.occurredAtEpochMs } }
    CidoSurfaceCard {
        Column(Modifier.fillMaxWidth().background(Brush.linearGradient(style.heroColors), RoundedCornerShape(16.dp)).padding(16.dp)) {
            Text(greeting, color = style.heroOnContent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MoneyText(balance, masked, style = CidoTextStyles.moneyHero, color = style.heroOnContent)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(latest?.counterpartyRaw ?: "Nenhum lançamento", modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${transactions.size} no mês", style = CidoTextStyles.label, color = MaterialTheme.colorScheme.primary)
        }
    }
}
