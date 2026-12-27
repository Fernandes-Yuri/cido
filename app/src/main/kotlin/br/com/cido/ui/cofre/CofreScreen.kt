package br.com.cido.ui.cofre

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.designsystem.components.CidoIcons
import br.com.cido.core.designsystem.components.CidoSurfaceCard
import br.com.cido.core.designsystem.theme.*
import br.com.cido.ui.onboarding.AppearanceStudioScreen
import br.com.cido.ui.onboarding.appearance
import br.com.cido.ui.state.CidoAppState

private enum class Section(val title: String, val icon: ImageVector) {
    STYLE("Estúdio de Aparência", CidoIcons.Summary),
    CATEGORIES_RULES("Categorias e regras", CidoIcons.Statement),
    BACKUP("Backup e Google Drive", CidoIcons.Vault),
    BANKS("Bancos e notificações", CidoIcons.Cards),
    TUTORIALS("Tutoriais e primeiros passos", CidoIcons.Advisor),
    SECURITY("Segurança, OCR e privacidade", CidoIcons.Secure),
}

@Composable
fun CofreScreen(
    appState: CidoAppState,
    profile: LocalProfileEntity,
    openBackup: Boolean,
    consumeBackup: () -> Unit,
) {
    var section by rememberSaveable { mutableStateOf(if (openBackup) Section.BACKUP else null) }
    LaunchedEffect(openBackup) {
        if (openBackup) {
            section = Section.BACKUP
            consumeBackup()
        }
    }
    val back = { section = null }
    BackHandler(enabled = section != null, onBack = back)
    when (section) {
        Section.TUTORIALS -> TutorialCenter(appState, back)
        Section.STYLE -> AppearanceStudioScreen(appState, profile, back)
        Section.CATEGORIES_RULES -> CategoriesAndRulesScreen(appState, back)
        Section.BACKUP -> BackupScreen(appState, back)
        Section.BANKS -> BanksScreen(appState, profile, back)
        Section.SECURITY -> SecurityScreen(appState, profile, back)
        null -> VaultHub(appState, profile) { section = it }
    }
}

@Composable
internal fun VaultHeading(title: String, back: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = back) { Text("‹ Cofre") }
        Text(title, style = CidoTextStyles.title, color = CidoTheme.neutrals.textPrimary)
    }
}

@Composable
private fun VaultHub(appState: CidoAppState, profile: LocalProfileEntity, open: (Section) -> Unit) {
    val history by appState.backupHistory.collectAsState(initial = emptyList())
    val connected by appState.isGoogleDriveConnected.collectAsState()
    val banks by appState.notificationAllowlist.collectAsState(initial = emptyList())
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var granted by remember { mutableStateOf(false) }
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val lastCopy = history.firstOrNull { it.operation == "EXPORT" }
    val drive = if (connected) "Drive conectado" else "Drive desconectado"
    val count = banks.count { it.isEnabled }
    val capture = when {
        !granted -> "Captura sem permissão"
        count == 0 -> "Nenhum app autorizado"
        else -> "Captura ativa · $count apps"
    }
    val appearance = profile.appearance()
    var search by rememberSaveable { mutableStateOf("") }
    val entries = Section.entries.filter {
        br.com.cido.core.domain.price.MarketSpeech.key(it.title).contains(br.com.cido.core.domain.price.MarketSpeech.key(search))
    }
    LazyColumn(
        modifier = Modifier.testTag("cofre-list"),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Text("Cofre", style = CidoTextStyles.headline, color = CidoTheme.neutrals.textPrimary) }
        item {
            CidoSurfaceCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(CidoIcons.Secure, null, tint = MaterialTheme.colorScheme.primary)
                    Text("Saúde do cofre", style = CidoTextStyles.title)
                }
                Text("Criptografia ativa no aparelho", color = CidoTheme.semantics.income)
                Text(lastCopy?.let { "Última cópia · ${CidoAppState.formatShortDatePtBr(it.createdAt)}" }
                    ?: "Nenhuma cópia no histórico recente", style = CidoTextStyles.body)
                HorizontalDivider(color = CidoTheme.neutrals.borderHairline)
                Text("$drive  ·  $capture", style = CidoTextStyles.label, color = CidoTheme.neutrals.textSecondary)
            }
        }
        item {
            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Buscar no Cofre") }, trailingIcon = {
                    if (search.isNotEmpty()) TextButton({ search = "" }) { Text("Limpar") }
                })
        }
        item {
            CidoSurfaceCard {
                if (entries.isEmpty()) Text("Nenhuma opção encontrada.")
                entries.forEachIndexed { i, entry ->
                    if (i > 0) HorizontalDivider(color = CidoTheme.neutrals.borderHairline)
                    Row(Modifier.fillMaxWidth().clickable { open(entry) }.heightIn(min = 64.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(entry.icon, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, style = CidoTextStyles.body)
                            val subtitle = when (entry) {
                                Section.TUTORIALS -> "Ver guias e rever dicas"
                                Section.STYLE -> "${appearance.fixedAtmosphere?.label ?: "Sistema"} · ${appearance.experience.label}"
                                Section.CATEGORIES_RULES -> "Taxonomia própria e regras aprendidas"
                                Section.BACKUP -> drive
                                Section.BANKS -> capture
                                Section.SECURITY -> if (profile.flagSecureEnabled) "Tela protegida" else "Capturas permitidas"
                            }
                            Text(subtitle, style = CidoTextStyles.label, color = CidoTheme.neutrals.textSecondary)
                        }
                        Text("›", style = CidoTextStyles.title)
                    }
                }
            }
        }
    }
}
