package br.com.cido.ui.cofre

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.notification.BrazilianBankCatalog
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.nls.NlsDiagnosticEvent
import br.com.cido.nls.NlsDiagnosticLogStore
import br.com.cido.nls.NlsEventOutcome
import br.com.cido.ui.state.CidoUiFormatters
import br.com.cido.ui.state.CofreViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun BanksScreen(appState: CofreViewModel, profile: LocalProfileEntity, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    val allowlist by appState.notificationAllowlist.collectAsStateWithLifecycle(initialValue = emptyList())
    var showAddAppDialog by remember { mutableStateOf(false) }
    var showNlsDiagSheet by remember { mutableStateOf(false) }
    var nlsDiagEvents by remember { mutableStateOf<List<NlsDiagnosticEvent>>(emptyList()) }
    val diagnosticStore = remember(context) { NlsDiagnosticLogStore(context.applicationContext) }
    var detailedDiagnostic by remember { mutableStateOf(diagnosticStore.detailedLoggingEnabled()) }
    LaunchedEffect(showNlsDiagSheet, detailedDiagnostic) {
        if (showNlsDiagSheet && detailedDiagnostic) {
            kotlinx.coroutines.delay(diagnosticStore.remainingDetailMillis())
            detailedDiagnostic = diagnosticStore.detailedLoggingEnabled()
            nlsDiagEvents = appState.readNlsDiagnosticEvents()
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    var isNlsPermissionGranted by remember {
        mutableStateOf(
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName),
        )
    }

    var installed by remember { mutableStateOf(emptySet<String>()) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                installed = BrazilianBankCatalog.ALL.flatMap { it.packageNames }.filter { pkg ->
                    try {
                        @Suppress("DEPRECATION")
                        context.packageManager.getApplicationInfo(pkg, 0).enabled
                    } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                        false
                    }
                }.toSet()
                isNlsPermissionGranted = NotificationManagerCompat
                    .getEnabledListenerPackages(context)
                    .contains(context.packageName)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(neutrals.bgCanvas),
        contentPadding = PaddingValues(CidoSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(CidoSpacing.md),
    ) {
        item { VaultHeading("Bancos e notificações", back) }
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Notificações de bancos", style = CidoTextStyles.title, color = neutrals.textPrimary)
                    Surface(
                        shape = CidoShapes.pill,
                        color = if (isNlsPermissionGranted) semantics.incomeContainer else semantics.warningContainer,
                    ) {
                        Text(
                            text = if (isNlsPermissionGranted) "Ativo" else "Pendente",
                            style = CidoTextStyles.label,
                            color = if (isNlsPermissionGranted) semantics.income else semantics.warning,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = CidoSpacing.sm, vertical = CidoSpacing.xs),
                        )
                    }
                }
                CofreHelp(
                    "(i) Como funciona a leitura?",
                    "O Android concede acesso às notificações. O Cido processa apenas os apps que você autorizar, no próprio celular.",
                )
                Text("Bancos encontrados neste celular", style = CidoTextStyles.body)
                if (installed.isEmpty()) Text("Nenhum banco encontrado. Use a busca para escolher um.")
                BrazilianBankCatalog.ALL.forEach { bank ->
                    val packages = bank.packageNames.filter { it in installed }
                    if (packages.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(bank.displayName, modifier = Modifier.weight(1f))
                            Switch(
                                checked = packages.any { pkg -> allowlist.any { it.packageName == pkg && it.isEnabled } },
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        packages.forEach { pkg ->
                                            val entry = allowlist.find { it.packageName == pkg }
                                            if (entry != null) appState.toggleNotificationPackage(entry, enabled)
                                            else if (enabled) appState.saveNotificationPackage(pkg, bank.displayName)
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
                if (!isNlsPermissionGranted) {
                    Text(
                        "Ative o acesso às notificações do Cido. No Android 13+, se o botão estiver bloqueado, libere \"Configurações restritas\" nas infos do app e use bateria \"Sem restrições\".",
                        style = CidoTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    TextButton(onClick = { showAddAppDialog = true }) {
                        Text("Buscar banco", maxLines = 1, softWrap = false)
                    }
                    TextButton(
                        onClick = {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        },
                    ) {
                        Text("Permissão", maxLines = 1, softWrap = false)
                    }
                    TextButton(
                        onClick = {
                            showNlsDiagSheet = true
                            scope.launch { nlsDiagEvents = appState.readNlsDiagnosticEvents() }
                        },
                    ) {
                        Text("Diagnóstico local", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        if (allowlist.isEmpty()) {
            item {
                Text(
                    "Nenhum app autorizado. A leitura de notificações é estritamente opt-in.",
                    style = CidoTextStyles.label,
                    color = neutrals.textSecondary,
                )
            }
        } else {
            items(allowlist.filterNot { it.packageName in installed }, key = { it.packageName }) { entry ->
                Surface(
                    shape = CidoShapes.card,
                    color = neutrals.bgSurface,
                    border = BorderStroke(1.dp, neutrals.borderHairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(CidoSpacing.md),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.appLabel, style = CidoTextStyles.body, color = neutrals.textPrimary)

                            Text(
                                "Confirmados: ${entry.acceptedCount} • Revisão: ${entry.reviewCount}",
                                style = CidoTextStyles.label,
                                color = semantics.neutralInfo,
                            )
                        }
                        Switch(
                            checked = entry.isEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch { appState.toggleNotificationPackage(entry, enabled) }
                            },
                        )
                    }
                }
            }
        }

    }
    if (showAddAppDialog) {
        AddAllowlistAppDialog(
            onDismiss = { showAddAppDialog = false },
            onSave = { pkg, label ->
                showAddAppDialog = false
                scope.launch { appState.saveNotificationPackage(pkg, label, true) }
            },
            onSaveBank = { bank ->
                showAddAppDialog = false
                scope.launch { appState.saveNotificationPackages(bank.packageNames, bank.displayName, true) }
            },
        )
    }

    if (showNlsDiagSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showNlsDiagSheet = false },
            sheetState = sheetState,
            containerColor = neutrals.bgSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CidoSpacing.lg)
                    .padding(bottom = CidoSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                Text("Diagnóstico de notificações (local)", style = CidoTextStyles.title, color = neutrals.textPrimary)
                Text(
                    "Últimos 25 eventos cifrados neste aparelho, apenas dos apps autorizados. Por padrão, guardamos somente informações de diagnóstico, sem texto nem valores. Nenhum dado sai do celular.",
                    style = CidoTextStyles.label,
                    color = neutrals.textSecondary,
                )
                Text("Detalhes opcionais por 15 minutos: texto local com identificadores mascarados. Códigos de autenticação nunca são guardados.", style = CidoTextStyles.label)
                OutlinedButton(onClick = {
                    scope.launch {
                        val success = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            diagnosticStore.setDetailedLogging(!detailedDiagnostic)
                        }
                        detailedDiagnostic = diagnosticStore.detailedLoggingEnabled()
                        nlsDiagEvents = appState.readNlsDiagnosticEvents()
                        if (!success) appState.showMessage("Não foi possível alterar o diagnóstico.")
                    }
                }) { Text(if (detailedDiagnostic) "Desativar detalhes e limpar" else "Autorizar detalhes por 15 minutos") }
                Row(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                    OutlinedButton(
                        onClick = { scope.launch {
                            nlsDiagEvents = appState.readNlsDiagnosticEvents()
                            detailedDiagnostic = diagnosticStore.detailedLoggingEnabled()
                        } },
                        shape = CidoShapes.control,
                        modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
                    ) { Text("Atualizar", maxLines = 1) }
                    TextButton(
                        onClick = {
                            scope.launch {
                                if (appState.clearNlsDiagnosticEvents()) nlsDiagEvents = emptyList()
                                detailedDiagnostic = false
                            }
                        },
                        enabled = nlsDiagEvents.isNotEmpty(),
                        modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
                    ) { Text("Limpar", maxLines = 1) }
                }
                if (nlsDiagEvents.isEmpty()) {
                    Text(
                        "Nenhum evento registrado ainda. Ative o acesso às notificações e adicione Bradesco, Itaú ou Mercado Pago.",
                        style = CidoTextStyles.body,
                        color = neutrals.textSecondary,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    ) {
                        items(nlsDiagEvents) { ev ->
                            val badgeColor = when (ev.outcome) {
                                NlsEventOutcome.CONFIRMED -> semantics.income
                                NlsEventOutcome.PENDING_REVIEW -> semantics.warning
                                NlsEventOutcome.DUPLICATE -> semantics.neutralInfo
                                else -> neutrals.textSecondary
                            }
                            val preview = if (profile.hideBalancesDefault) {
                                PtBrNormalizer.maskMonetaryAmountsInText(ev.previewText)
                            } else {
                                ev.previewText
                            }
                            Surface(
                                shape = CidoShapes.control,
                                color = neutrals.bgCanvas,
                                border = BorderStroke(1.dp, neutrals.borderHairline),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(CidoSpacing.sm),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            "${ev.appLabel} · ${ev.outcome.labelPtBr}",
                                            style = CidoTextStyles.label,
                                            color = badgeColor,
                                        )
                                        Text(
                                            CidoUiFormatters.formatShortDatePtBr(ev.timestampMs),
                                            style = CidoTextStyles.monoMeta,
                                            color = neutrals.textSecondary,
                                        )
                                    }
                                    Text(ev.packageName, style = CidoTextStyles.monoMeta, color = neutrals.textSecondary)
                                    if (ev.reason.isNotBlank()) {
                                        Text(ev.reason, style = CidoTextStyles.label, color = neutrals.textPrimary)
                                    }
                                    if (preview.isNotBlank()) {
                                        Text(preview, style = CidoTextStyles.label, color = neutrals.textSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

}
