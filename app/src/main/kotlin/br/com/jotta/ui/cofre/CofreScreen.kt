package br.com.jotta.ui.cofre

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import br.com.jotta.BuildConfig
import br.com.jotta.core.data.local.JotaDatabase
import br.com.jotta.core.data.local.entity.AccountEntity
import br.com.jotta.core.data.local.entity.LocalProfileEntity
import br.com.jotta.core.domain.model.AccountType
import br.com.jotta.ui.contas.AccountEditorDialog
import br.com.jotta.ui.contas.accountTypeLabel
import br.com.jotta.ui.contas.formatAccountLabel
import br.com.jotta.core.designsystem.components.JotaBrandMark
import br.com.jotta.core.designsystem.components.VaultStatusCard
import br.com.jotta.core.designsystem.theme.JotaShapes
import br.com.jotta.core.designsystem.theme.JotaSpacing
import br.com.jotta.core.designsystem.theme.JotaTextStyles
import br.com.jotta.core.designsystem.theme.JotaTheme
import br.com.jotta.core.designsystem.theme.JotaThemeTokens
import br.com.jotta.core.domain.model.BackupDestination
import br.com.jotta.core.domain.model.OcrPricePreference
import br.com.jotta.core.domain.model.ThemeMode
import br.com.jotta.core.domain.model.ThemePreset
import br.com.jotta.core.domain.notification.BrazilianBankCatalog
import br.com.jotta.core.domain.notification.BrazilianBankDescriptor
import br.com.jotta.core.domain.normalize.PtBrNormalizer
import br.com.jotta.core.domain.price.PriceComparisonWindow
import br.com.jotta.core.vault.format.VaultCodec
import br.com.jotta.core.vault.format.VaultPasswordPolicy
import br.com.jotta.core.vault.manager.PreparedVaultRestore
import br.com.jotta.core.vault.provider.BackupRemoteRef
import br.com.jotta.nls.NlsDiagnosticEvent
import br.com.jotta.nls.NlsEventOutcome
import br.com.jotta.ui.state.JotaAppState
import br.com.jotta.vault.AutoSchedule
import br.com.jotta.vault.Frequency
import br.com.jotta.vault.Schedule
import br.com.jotta.vault.DriveAuthOutcome
import br.com.jotta.vault.GoogleDriveAuthHelper
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun CofreScreen(
    appState: JotaAppState,
    profile: LocalProfileEntity,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val neutrals = JotaTheme.neutrals
    val semantics = JotaTheme.semantics
    val backupHistory by appState.backupHistory.collectAsState(initial = emptyList())
    val allowlist by appState.notificationAllowlist.collectAsState(initial = emptyList())
    val allAccounts by appState.allAccounts.collectAsState(initial = emptyList())
    val isDriveConnected by appState.isGoogleDriveConnected.collectAsState()
    val latestBackup = backupHistory.firstOrNull()

    var showAccountEditor by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<AccountEntity?>(null) }

    var pendingExportUri by remember { mutableStateOf<Uri?>(null) }
    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var preparedRestore by remember { mutableStateOf<PreparedVaultRestore?>(null) }
    var preparedRestoreMeta by remember { mutableStateOf("backup-restaurado.vault" to BackupDestination.LOCAL_SAF) }
    var showDriveExportPassword by remember { mutableStateOf(false) }
    var driveBackupList by remember { mutableStateOf<List<BackupRemoteRef>?>(null) }
    var pendingDriveRestoreRef by remember { mutableStateOf<BackupRemoteRef?>(null) }
    var isDriveBusy by remember { mutableStateOf(false) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var showAddAppDialog by remember { mutableStateOf(false) }
    var showPrivacySheet by remember { mutableStateOf(false) }
    var showNlsDiagSheet by remember { mutableStateOf(false) }
    var nlsDiagEvents by remember { mutableStateOf<List<NlsDiagnosticEvent>>(emptyList()) }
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

    val driveAuthLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { activityResult ->
        when (
            val outcome = GoogleDriveAuthHelper.resolveActivityResult(
                resultCode = activityResult.resultCode,
                hasData = activityResult.data != null,
                parse = { GoogleDriveAuthHelper.parseAuthorizationIntent(context, activityResult.data) },
            )
        ) {
            is DriveAuthOutcome.Authorized -> appState.setDriveAccessToken(outcome.accessToken)
            is DriveAuthOutcome.Unavailable -> appState.disconnectGoogleDrive(outcome.message)
            is DriveAuthOutcome.NeedsResolution -> appState.showMessage("Autorização adicional necessária.")
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> pendingExportUri = uri }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> pendingRestoreUri = uri }

    val currentPreset = remember(profile.themePreset) {
        runCatching { ThemePreset.valueOf(profile.themePreset) }.getOrDefault(JotaThemeTokens.defaultPreset)
    }
    val currentMode = remember(profile.themeMode) {
        runCatching { ThemeMode.valueOf(profile.themeMode) }.getOrDefault(ThemeMode.SYSTEM)
    }
    val currentOcrPref = remember(profile.ocrPricePreference) {
        runCatching { OcrPricePreference.valueOf(profile.ocrPricePreference) }.getOrDefault(OcrPricePreference.ASK)
    }
    val currentPriceWindow = remember(profile.priceComparisonWindow) {
        PriceComparisonWindow.fromStored(profile.priceComparisonWindow)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(neutrals.bgCanvas),
        contentPadding = PaddingValues(JotaSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(JotaSpacing.md),
    ) {
        item {
            Text("Cofre", style = JotaTextStyles.headline, color = neutrals.textPrimary)
        }

        item {
            VaultStatusCard(
                lastBackupLabel = latestBackup?.let {
                    "Última operação (${it.operation}): ${JotaAppState.formatShortDatePtBr(it.createdAt)} • ${it.fileName}"
                },
            )
            CofreHelp(
                "(i) Segurança do cofre",
                "O SQLCipher protege os dados no aparelho. O backup usa Argon2id e AES-256-GCM com sua senha. " +
                    "Versão da base: ${JotaDatabase.CURRENT_SCHEMA_VERSION}." +
                    (latestBackup?.sha256Hex?.let { " SHA-256: $it" } ?: ""),
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                Button(
                    onClick = {
                        exportLauncher.launch(VaultCodec.suggestedVaultFileName(JotaDatabase.CURRENT_SCHEMA_VERSION))
                    },
                    enabled = !isDriveBusy,
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Exportar .vault") }

                OutlinedButton(
                    onClick = { restoreLauncher.launch(arrayOf("*/*")) },
                    enabled = !isDriveBusy,
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Restaurar .vault") }
            }
        }

        item {
            CofreHelp(
                "Como funciona o backup manual?",
                "1. Toque em Exportar .vault e escolha onde salvar.\n" +
                    "2. Crie uma senha e guarde-a separadamente. Sem ela, não há como recuperar a cópia.\n" +
                    "3. Para recuperar, toque em Restaurar .vault, escolha o arquivo, digite a mesma senha e confira os dados antes de substituir os atuais.",
            )
        }

        if (isDriveBusy || busyMessage != null) {
            item {
                Surface(
                    shape = JotaShapes.control,
                    color = semantics.neutralInfoContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(JotaSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    ) {
                        Text(
                            text = busyMessage ?: "Processando cofre...",
                            style = JotaTextStyles.label,
                            color = neutrals.textPrimary,
                        )
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Backup no Google Drive",
                            style = JotaTextStyles.title,
                            color = neutrals.textPrimary,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = JotaSpacing.sm),
                        )
                        Surface(
                            shape = JotaShapes.pill,
                            color = if (isDriveConnected) semantics.incomeContainer else neutrals.bgSurfaceMuted,
                        ) {
                            Text(
                                text = if (isDriveConnected) "Conectado" else "Opcional",
                                style = JotaTextStyles.label,
                                color = if (isDriveConnected) semantics.income else neutrals.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = JotaSpacing.sm, vertical = JotaSpacing.xs),
                            )
                        }
                    }
                    Text(
                        "Salve uma cópia protegida no Drive ou use o backup manual sem internet.",
                        style = JotaTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                    CofreHelp(
                        "(i) Privacidade no Drive",
                        "O acesso se limita à pasta privada do Jota (drive.appdata). O arquivo é protegido antes do envio.",
                    )
                    if (!isDriveConnected) {
                        OutlinedButton(
                            onClick = {
                                GoogleDriveAuthHelper.requestAuthorization(context) { outcome ->
                                    when (outcome) {
                                        is DriveAuthOutcome.Authorized -> appState.setDriveAccessToken(outcome.accessToken)
                                        is DriveAuthOutcome.NeedsResolution -> {
                                            val req = IntentSenderRequest.Builder(outcome.intentSender).build()
                                            try {
                                                driveAuthLauncher.launch(req)
                                            } catch (_: android.content.ActivityNotFoundException) {
                                                appState.disconnectGoogleDrive("Atualize o Google Play Services e tente novamente.")
                                            }
                                        }
                                        is DriveAuthOutcome.Unavailable -> appState.disconnectGoogleDrive(outcome.message)
                                    }
                                }
                            },
                            shape = JotaShapes.control,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = JotaSpacing.minTouchTarget),
                        ) { Text("Conectar Google Drive", maxLines = 1) }
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                            verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                        ) {
                            Button(
                                onClick = { showDriveExportPassword = true },
                                enabled = !isDriveBusy,
                                shape = JotaShapes.control,
                                modifier = Modifier.heightIn(min = JotaSpacing.minTouchTarget),
                            ) { Text("Enviar .vault", maxLines = 1) }

                            OutlinedButton(
                                onClick = {
                                    isDriveBusy = true
                                    busyMessage = "Consultando backups na pasta privada do Google Drive..."
                                    scope.launch {
                                        try {
                                            val refs = appState.listGoogleDriveBackups()
                                            if (refs.isEmpty()) {
                                                appState.showMessage("Nenhum backup .vault encontrado no Google Drive.")
                                            } else {
                                                driveBackupList = refs
                                            }
                                        } catch (e: Throwable) {
                                            appState.showMessage(e.message ?: "Falha ao listar backups no Drive.")
                                        } finally {
                                            isDriveBusy = false
                                            busyMessage = null
                                        }
                                    }
                                },
                                enabled = !isDriveBusy,
                                shape = JotaShapes.control,
                                modifier = Modifier.heightIn(min = JotaSpacing.minTouchTarget),
                            ) { Text("Restaurar do Drive", maxLines = 1) }

                            TextButton(
                                onClick = { appState.disconnectGoogleDrive() },
                                enabled = !isDriveBusy,
                                modifier = Modifier.heightIn(min = JotaSpacing.minTouchTarget),
                            ) { Text("Desconectar", maxLines = 1) }
                        }
                    }
                }
            }
        }

        item { AutoBackupSettings(appState, isDriveConnected) }

        item {
            Text("Privacidade e segurança", style = JotaTextStyles.title, color = neutrals.textPrimary)
        }

        item {
            SettingsToggleCard(
                title = "Proteção de tela",
                subtitle = "Bloqueia capturas de tela e oculta no seletor de apps.",
                checked = profile.flagSecureEnabled,
                onCheckedChange = { enabled ->
                    scope.launch { appState.updateProfile { it.copy(flagSecureEnabled = enabled) } }
                },
            )
        }

        item {
            SettingsToggleCard(
                title = "Bloqueio biométrico",
                subtitle = "Requer biometria após ${profile.biometricGraceSeconds}s em segundo plano.",
                checked = profile.biometricLockEnabled,
                onCheckedChange = { enabled ->
                    scope.launch { appState.updateProfile { it.copy(biometricLockEnabled = enabled) } }
                },
            )
        }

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
                    Text("Preferência OCR multi-preço", style = JotaTextStyles.title, color = neutrals.textPrimary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    ) {
                        listOf(
                            OcrPricePreference.ASK to "Perguntar",
                            OcrPricePreference.REGULAR to "Regular",
                            OcrPricePreference.LOWEST to "Menor",
                        ).forEach { (pref, label) ->
                            FilterChip(
                                selected = currentOcrPref == pref,
                                onClick = {
                                    scope.launch { appState.updateProfile { it.copy(ocrPricePreference = pref.name) } }
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }
        }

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
                    Text("Comparação de preços (OCR)", style = JotaTextStyles.title, color = neutrals.textPrimary)
                    Text(
                        "Janela padrão usada ao comparar o preço de uma etiqueta com compras anteriores (mesma medida e variante).",
                        style = JotaTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    ) {
                        PriceComparisonWindow.entries.forEach { window ->
                            FilterChip(
                                selected = currentPriceWindow == window,
                                onClick = {
                                    scope.launch {
                                        appState.updateProfile { it.copy(priceComparisonWindow = window.name) }
                                    }
                                },
                                label = { Text(window.labelPtBr) },
                            )
                        }
                    }
                }
            }
        }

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
                    Text("Aparência", style = JotaTextStyles.title, color = neutrals.textPrimary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    ) {
                        JotaThemeTokens.presets.forEach { spec ->
                            FilterChip(
                                selected = currentPreset == spec.preset,
                                onClick = {
                                    scope.launch { appState.updateProfile { it.copy(themePreset = spec.preset.name) } }
                                },
                                label = { Text(spec.labelPtBr) },
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    ) {
                        listOf(
                            ThemeMode.LIGHT to "Claro",
                            ThemeMode.DARK to "Escuro",
                            ThemeMode.SYSTEM to "Sistema",
                        ).forEach { (mode, label) ->
                            FilterChip(
                                selected = currentMode == mode,
                                onClick = {
                                    scope.launch { appState.updateProfile { it.copy(themeMode = mode.name) } }
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Cores dinâmicas", style = JotaTextStyles.body, color = neutrals.textPrimary)
                            Switch(
                                checked = profile.dynamicColorEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch { appState.updateProfile { it.copy(dynamicColorEnabled = enabled) } }
                                },
                            )
                        }
                    }
                }
            }
        }

        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Contas e cartões", style = JotaTextStyles.title, color = neutrals.textPrimary)
                    TextButton(onClick = {
                        editingAccount = null
                        showAccountEditor = true
                    }) { Text("Adicionar") }
                }
                Text(
                    "Cadastro 100% offline. Identificadores aparecem mascarados e o histórico é preservado ao arquivar.",
                    style = JotaTextStyles.label,
                    color = neutrals.textSecondary,
                )
            }
        }

        items(allAccounts, key = { "acc_${it.id}" }) { account ->
            val parentName = account.parentAccountId?.let { pid -> allAccounts.firstOrNull { it.id == pid }?.name }
            val typeLabel = runCatching { accountTypeLabel(AccountType.valueOf(account.accountType)) }.getOrDefault("Conta")
            Surface(
                shape = JotaShapes.card,
                color = neutrals.bgSurface,
                border = BorderStroke(1.dp, neutrals.borderHairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(JotaSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    Text(
                        formatAccountLabel(account),
                        style = JotaTextStyles.body,
                        color = if (account.isArchived) neutrals.textSecondary else neutrals.textPrimary,
                    )
                    val subtitle = listOfNotNull(
                        typeLabel,
                        parentName?.let { "Vinculado a $it" },
                    ).joinToString(" • ")
                    Text(subtitle, style = JotaTextStyles.label, color = neutrals.textSecondary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                    ) {
                        TextButton(onClick = {
                            editingAccount = account
                            showAccountEditor = true
                        }) { Text("Editar") }
                        TextButton(onClick = {
                            scope.launch { appState.setAccountArchived(account.id, !account.isArchived) }
                        }) { Text(if (account.isArchived) "Reativar" else "Arquivar") }
                    }
                }
            }
        }

        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Notificações de bancos", style = JotaTextStyles.title, color = neutrals.textPrimary)
                    Surface(
                        shape = JotaShapes.pill,
                        color = if (isNlsPermissionGranted) semantics.incomeContainer else semantics.warningContainer,
                    ) {
                        Text(
                            text = if (isNlsPermissionGranted) "Ativo" else "Pendente",
                            style = JotaTextStyles.label,
                            color = if (isNlsPermissionGranted) semantics.income else semantics.warning,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = JotaSpacing.sm, vertical = JotaSpacing.xs),
                        )
                    }
                }
                CofreHelp(
                    "(i) Como funciona a leitura?",
                    "O Android concede acesso às notificações. O Jota processa apenas os apps que você autorizar, no próprio celular.",
                )
                Text("Bancos encontrados neste celular", style = JotaTextStyles.body)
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
                        "Ative o acesso às notificações do Jota. No Android 13+, se o botão estiver bloqueado, libere \"Configurações restritas\" nas infos do app e use bateria \"Sem restrições\".",
                        style = JotaTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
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
                    style = JotaTextStyles.label,
                    color = neutrals.textSecondary,
                )
            }
        } else {
            items(allowlist.filterNot { it.packageName in installed }, key = { it.packageName }) { entry ->
                Surface(
                    shape = JotaShapes.card,
                    color = neutrals.bgSurface,
                    border = BorderStroke(1.dp, neutrals.borderHairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(JotaSpacing.md),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.appLabel, style = JotaTextStyles.body, color = neutrals.textPrimary)

                            Text(
                                "Confirmados: ${entry.acceptedCount} • Revisão: ${entry.reviewCount}",
                                style = JotaTextStyles.label,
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
                    Text("Sobre & Privacidade", style = JotaTextStyles.title, color = neutrals.textPrimary)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(JotaSpacing.md),
                    ) {
                        JotaBrandMark(size = 28.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "Jota ${BuildConfig.VERSION_NAME}",
                                style = JotaTextStyles.body,
                                color = neutrals.textPrimary,
                            )
                            Text(
                                "Licença Apache-2.0 · 100% offline e zero telemetria",
                                style = JotaTextStyles.label,
                                color = neutrals.textSecondary,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { showPrivacySheet = true },
                        shape = JotaShapes.control,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = JotaSpacing.minTouchTarget),
                    ) { Text("Ver resumo de privacidade e permissões", maxLines = 1) }
                }
            }
        }
    }

    pendingExportUri?.let { uri ->
        VaultPasswordDialog(
            title = "Senha-mestre para exportar .vault",
            confirmLabel = "Exportar",
            enforceMinimum = true,
            onDismiss = { pendingExportUri = null },
            onConfirm = { password ->
                pendingExportUri = null
                isDriveBusy = true
                busyMessage = "Protegendo os dados e exportando .vault local..."
                scope.launch {
                    try {
                        appState.exportVaultToUri(uri, password)
                    } catch (e: Throwable) {
                        appState.showMessage(e.message ?: "Falha ao exportar .vault.")
                    } finally {
                        password.fill('\u0000')
                        isDriveBusy = false
                        busyMessage = null
                    }
                }
            },
        )
    }

    pendingRestoreUri?.let { uri ->
        VaultPasswordDialog(
            title = "Senha-mestre do backup .vault",
            confirmLabel = "Verificar",
            enforceMinimum = false,
            onDismiss = { pendingRestoreUri = null },
            onConfirm = { password ->
                pendingRestoreUri = null
                isDriveBusy = true
                busyMessage = "Decifrando e verificando integridade do backup local..."
                scope.launch {
                    try {
                        preparedRestoreMeta = "backup-local.vault" to BackupDestination.LOCAL_SAF
                        preparedRestore = appState.prepareVaultRestore(uri, password)
                    } catch (e: Throwable) {
                        appState.showMessage(e.message ?: "Falha ao abrir .vault.")
                    } finally {
                        password.fill('\u0000')
                        isDriveBusy = false
                        busyMessage = null
                    }
                }
            },
        )
    }

    preparedRestore?.let { prepared ->
        AlertDialog(
            onDismissRequest = {
                prepared.close()
                preparedRestore = null
            },
            title = { Text("Confirmar restauração") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs)) {
                    Text("Backup validado com sucesso.")
                    Text("Transações: ${prepared.preview.transactionCount}")
                    Text("Listas / Itens de compra: ${prepared.preview.shoppingSessionCount} / ${prepared.preview.shoppingItemCount}")
                    Text("Orçamentos / Metas: ${prepared.preview.budgetCount} / ${prepared.preview.goalCount}")
                    Text("Notificações de bancos: ${prepared.preview.allowlistCount}")
                    Text("Contas: ${prepared.preview.accountCount} • Categorias: ${prepared.preview.categoryCount}")
                    Text("Versão dos dados: ${prepared.preview.header.schemaVersion}", style = JotaTextStyles.monoMeta)
                    if (prepared.preview.requiresSchemaMigration) {
                        Text(
                            "O backup será atualizado em uma cópia temporária antes da troca.",
                            style = JotaTextStyles.label,
                            color = semantics.warning,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        preparedRestore = null
                        isDriveBusy = true
                        busyMessage = "Re-criptografando banco local e finalizando restauração..."
                        scope.launch {
                            try {
                                val (fileName, destination) = preparedRestoreMeta
                                appState.commitVaultRestore(prepared, fileName, destination)
                            } catch (e: Throwable) {
                                appState.showMessage(e.message ?: "Falha ao restaurar .vault.")
                            } finally {
                                isDriveBusy = false
                                busyMessage = null
                            }
                        }
                    },
                ) { Text("Restaurar agora") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        prepared.close()
                        preparedRestore = null
                    },
                ) { Text("Cancelar") }
            },
        )
    }

    if (showAccountEditor) {
        AccountEditorDialog(
            existing = editingAccount,
            availableParents = allAccounts,
            onDismiss = {
                showAccountEditor = false
                editingAccount = null
            },
            onSave = { name, type, bankId, bankCode, extRef, lastFour, parentId, closingDay, dueDay, closingGoesNext ->
                val targetId = editingAccount?.id
                showAccountEditor = false
                editingAccount = null
                scope.launch {
                    runCatching {
                        appState.saveAccount(
                            existingId = targetId,
                            name = name,
                            accountType = type,
                            bankId = bankId,
                            bankCode = bankCode,
                            externalAccountRef = extRef,
                            lastFour = lastFour,
                            parentAccountId = parentId,
                            closingDay = closingDay,
                            dueDay = dueDay,
                            closingDayGoesToNextInvoice = closingGoesNext,
                        )
                    }.onFailure { err ->
                        appState.showMessage(err.message ?: "Não foi possível salvar a conta.")
                    }
                }
            },
        )
    }

    if (showDriveExportPassword) {
        VaultPasswordDialog(
            title = "Senha-mestre para enviar .vault ao Drive",
            confirmLabel = "Enviar",
            enforceMinimum = true,
            onDismiss = { showDriveExportPassword = false },
            onConfirm = { password ->
                showDriveExportPassword = false
                isDriveBusy = true
                busyMessage = "Protegendo os dados e enviando .vault ao Google Drive..."
                scope.launch {
                    try {
                        appState.exportVaultToGoogleDrive(password)
                    } catch (e: Throwable) {
                        appState.showMessage(e.message ?: "Falha ao enviar .vault ao Google Drive.")
                    } finally {
                        password.fill('\u0000')
                        isDriveBusy = false
                        busyMessage = null
                    }
                }
            },
        )
    }

    driveBackupList?.let { refs ->
        AlertDialog(
            onDismissRequest = { driveBackupList = null },
            title = { Text("Backups no Google Drive") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs)) {
                    refs.forEach { ref ->
                        val dateLabel = ref.modifiedAtEpochMs?.let(JotaAppState::formatShortDatePtBr) ?: "Data desconhecida"
                        val sizeKb = ref.byteSize?.let { "${it / 1024L} KB" }.orEmpty()
                        OutlinedButton(
                            onClick = {
                                driveBackupList = null
                                pendingDriveRestoreRef = ref
                            },
                            shape = JotaShapes.control,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = JotaSpacing.minTouchTarget),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(ref.fileName, style = JotaTextStyles.body, maxLines = 1)
                                Text(
                                    listOfNotNull(dateLabel, sizeKb.takeIf { it.isNotEmpty() }).joinToString(" • "),
                                    style = JotaTextStyles.label,
                                    color = neutrals.textSecondary,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { driveBackupList = null }) { Text("Fechar") }
            },
        )
    }

    pendingDriveRestoreRef?.let { ref ->
        VaultPasswordDialog(
            title = "Senha-mestre de ${ref.fileName}",
            confirmLabel = "Baixar e verificar",
            enforceMinimum = false,
            onDismiss = { pendingDriveRestoreRef = null },
            onConfirm = { password ->
                pendingDriveRestoreRef = null
                isDriveBusy = true
                busyMessage = "Baixando e verificando integridade do backup no Drive..."
                scope.launch {
                    try {
                        preparedRestoreMeta = ref.fileName to BackupDestination.GDRIVE_APPDATA
                        preparedRestore = appState.prepareVaultRestoreFromGoogleDrive(ref, password)
                    } catch (e: Throwable) {
                        appState.showMessage(e.message ?: "Falha ao baixar backup do Google Drive.")
                    } finally {
                        password.fill('\u0000')
                        isDriveBusy = false
                        busyMessage = null
                    }
                }
            },
        )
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
                    .padding(horizontal = JotaSpacing.lg)
                    .padding(bottom = JotaSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                Text("Diagnóstico de notificações (local)", style = JotaTextStyles.title, color = neutrals.textPrimary)
                Text(
                    "Últimos 25 eventos criptografados apenas neste aparelho (somente apps autorizados). Nenhum dado sai do celular.",
                    style = JotaTextStyles.label,
                    color = neutrals.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
                    OutlinedButton(
                        onClick = { scope.launch { nlsDiagEvents = appState.readNlsDiagnosticEvents() } },
                        shape = JotaShapes.control,
                        modifier = Modifier.heightIn(min = JotaSpacing.minTouchTarget),
                    ) { Text("Atualizar", maxLines = 1) }
                    TextButton(
                        onClick = {
                            scope.launch {
                                appState.clearNlsDiagnosticEvents()
                                nlsDiagEvents = emptyList()
                            }
                        },
                        enabled = nlsDiagEvents.isNotEmpty(),
                        modifier = Modifier.heightIn(min = JotaSpacing.minTouchTarget),
                    ) { Text("Limpar", maxLines = 1) }
                }
                if (nlsDiagEvents.isEmpty()) {
                    Text(
                        "Nenhum evento registrado ainda. Ative o acesso às notificações e adicione Bradesco, Itaú ou Mercado Pago.",
                        style = JotaTextStyles.body,
                        color = neutrals.textSecondary,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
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
                                shape = JotaShapes.control,
                                color = neutrals.bgCanvas,
                                border = BorderStroke(1.dp, neutrals.borderHairline),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(JotaSpacing.sm),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            "${ev.appLabel} · ${ev.outcome.labelPtBr}",
                                            style = JotaTextStyles.label,
                                            color = badgeColor,
                                        )
                                        Text(
                                            JotaAppState.formatShortDatePtBr(ev.timestampMs),
                                            style = JotaTextStyles.monoMeta,
                                            color = neutrals.textSecondary,
                                        )
                                    }
                                    Text(ev.packageName, style = JotaTextStyles.monoMeta, color = neutrals.textSecondary)
                                    if (ev.reason.isNotBlank()) {
                                        Text(ev.reason, style = JotaTextStyles.label, color = neutrals.textPrimary)
                                    }
                                    if (preview.isNotBlank()) {
                                        Text(preview, style = JotaTextStyles.label, color = neutrals.textSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPrivacySheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showPrivacySheet = false },
            sheetState = sheetState,
            containerColor = neutrals.bgSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = JotaSpacing.lg)
                    .padding(bottom = JotaSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                ) {
                    JotaBrandMark(size = 28.dp)
                    Text("Privacidade no Jota", style = JotaTextStyles.title, color = neutrals.textPrimary)
                }
                Text(
                    "Seus dados financeiros ficam exclusivamente neste aparelho em um banco de dados protegido. Não existem servidores próprios, login, anúncios ou telemetria.",
                    style = JotaTextStyles.body,
                    color = neutrals.textPrimary,
                )
                Text("Permissões utilizadas", style = JotaTextStyles.title, color = neutrals.textPrimary)
                Text(
                    "• Câmera (opcional): lê etiquetas, cupons e QR Code NFC-e offline. Nenhuma imagem sai do aparelho.",
                    style = JotaTextStyles.body,
                    color = neutrals.textSecondary,
                )
                Text(
                    "• Notificações (opcional): monitora apenas os apps bancários que você autorizar.",
                    style = JotaTextStyles.body,
                    color = neutrals.textSecondary,
                )
                Text(
                    "• Internet (opcional): usada somente quando você conecta o Google Drive para enviar ou restaurar seu .vault já cifrado.",
                    style = JotaTextStyles.body,
                    color = neutrals.textSecondary,
                )
                Text(
                    "• Biometria (opcional): autenticação nativa do Android para desbloquear o app.",
                    style = JotaTextStyles.body,
                    color = neutrals.textSecondary,
                )
                Text(
                    "Backup automático do Android desativado (allowBackup=\"false\"). Para apagar tudo, basta limpar o armazenamento do app ou desinstalá-lo.",
                    style = JotaTextStyles.label,
                    color = neutrals.textSecondary,
                )
                Text(
                    "Privacidade: https://jota-br.web.app/privacidade\nTermos: https://jota-br.web.app/termos",
                    style = JotaTextStyles.monoMeta,
                    color = semantics.neutralInfo,
                )
                TextButton(
                    onClick = { showPrivacySheet = false },
                    modifier = Modifier
                        .align(Alignment.End)
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Fechar") }
            }
        }
    }
}

@Composable
private fun SettingsToggleCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val neutrals = JotaTheme.neutrals
    Surface(
        shape = JotaShapes.card,
        color = neutrals.bgSurface,
        border = BorderStroke(1.dp, neutrals.borderHairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(JotaSpacing.lg),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = JotaTextStyles.body, color = neutrals.textPrimary)
                Text(subtitle, style = JotaTextStyles.label, color = neutrals.textSecondary)
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun VaultPasswordDialog(
    title: String,
    confirmLabel: String,
    enforceMinimum: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (CharArray) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var confirmText by remember { mutableStateOf("") }
    val strength = remember(text) { VaultPasswordPolicy.evaluateStrength(text.toCharArray()) }
    val strengthLabel = when (strength) {
        VaultPasswordPolicy.PasswordStrength.TOO_SHORT -> "Mínimo de ${VaultPasswordPolicy.MIN_LENGTH} caracteres"
        VaultPasswordPolicy.PasswordStrength.WEAK -> "Força: fraca"
        VaultPasswordPolicy.PasswordStrength.FAIR -> "Força: média"
        VaultPasswordPolicy.PasswordStrength.STRONG -> "Força: forte"
    }
    val canSubmit = if (enforceMinimum) {
        text.length >= VaultPasswordPolicy.MIN_LENGTH && text == confirmText
    } else {
        text.isNotEmpty()
    }

    AlertDialog(
        onDismissRequest = {
            text = ""
            confirmText = ""
            onDismiss()
        },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
                if (enforceMinimum) {
                    Text(
                        "A senha-mestre não é armazenada. Se perdê-la, não será possível recuperar o backup.",
                        style = JotaTextStyles.label,
                        color = JotaTheme.semantics.warning,
                    )
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Senha-mestre") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (enforceMinimum) {
                    OutlinedTextField(
                        value = confirmText,
                        onValueChange = { confirmText = it },
                        label = { Text("Confirmar senha") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(strengthLabel, style = JotaTextStyles.label, color = JotaTheme.neutrals.textSecondary)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSubmit,
                onClick = {
                    val chars = text.toCharArray()
                    text = ""
                    confirmText = ""
                    onConfirm(chars)
                },
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    text = ""
                    confirmText = ""
                    onDismiss()
                },
            ) { Text("Cancelar") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddAllowlistAppDialog(
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
    onSaveBank: (BrazilianBankDescriptor) -> Unit,
) {
    var packageName by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    var selectedBank by remember { mutableStateOf<BrazilianBankDescriptor?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adicionar app bancário") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Buscar por nome") },
                    singleLine = true,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    BrazilianBankCatalog.ALL.filter { it.displayName.contains(search.trim(), ignoreCase = true) }.forEach { bank ->
                        FilterChip(
                            selected = selectedBank?.id == bank.id,
                            onClick = {
                                advanced = false
                                selectedBank = bank
                                label = bank.displayName
                                packageName = bank.primaryPackage
                            },
                            label = { Text(bank.displayName) },
                        )
                    }
                }
                TextButton(onClick = {
                    advanced = !advanced
                    selectedBank = null
                    label = ""
                    packageName = ""
                }) { Text("Não encontrou seu banco?") }
                if (advanced) {
                    OutlinedTextField(
                        value = label,
                        onValueChange = {
                            label = it
                            selectedBank = null
                        },
                        label = { Text("Nome (ex.: Meu Banco)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = packageName,
                        onValueChange = {
                            packageName = it
                            selectedBank = null
                        },
                        label = { Text("Pacote (ex.: br.com.banco.app)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = packageName.isNotBlank() && label.isNotBlank(),
                onClick = {
                    val bank = selectedBank
                    if (bank != null) {
                        onSaveBank(bank)
                    } else {
                        onSave(packageName.trim(), label.trim())
                    }
                },
            ) {
                Text("Salvar")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun CofreHelp(label: String, details: String) {
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Column {
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "$label ▴" else "$label ▾")
        }
        if (expanded) Text(details, style = JotaTextStyles.body, color = JotaTheme.neutrals.textSecondary)
    }
}

@Composable
private fun AutoBackupSettings(appState: JotaAppState, connected: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var active by remember { mutableStateOf(AutoSchedule.read(context)) }
    var plan by remember { mutableStateOf(active) }
    var askPassword by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) appState.showMessage("Sem avisos. Confira o resultado no Cofre.")
    }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            plan = plan.copy(folder = uri.toString())
        }
    }

    fun applyPlan(next: Schedule, password: CharArray?) {
        saving = true
        scope.launch {
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    if (password == null) AutoSchedule.disable(context) else AutoSchedule.enable(context, next, password)
                }
                active = next
                plan = next
                if (next.drive && android.os.Build.VERSION.SDK_INT >= 33) {
                    notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }
            } catch (_: Exception) {
                active = AutoSchedule.read(context)
                appState.showMessage("Não foi possível salvar. Confira o agendamento e tente novamente.")
            } finally {
                password?.fill('\u0000')
                saving = false
            }
        }
    }

    Column(Modifier.padding(JotaSpacing.md), verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
        Text("Backup automático · ${active.frequency.label}", style = JotaTextStyles.title)
        AutoSchedule.status(context)?.let { Text(it, style = JotaTextStyles.label) }
        Frequency.entries.forEach { frequency ->
            TextButton(
                enabled = !saving,
                onClick = {
                    if (frequency == Frequency.OFF) applyPlan(Schedule(), null)
                    else plan = plan.copy(frequency = frequency)
                },
            ) { Text(if (plan.frequency == frequency) "✓ ${frequency.label}" else frequency.label) }
        }
        if (plan.frequency != Frequency.OFF) {
            Text("A primeira cópia pode começar após 15 minutos, quando as condições forem atendidas. Guardamos as 5 automáticas mais recentes por destino.")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Google Drive", Modifier.weight(1f))
                Switch(plan.drive, { plan = plan.copy(drive = it) }, enabled = !saving)
            }
            if (plan.drive && !connected) Text("Conecte o Drive acima para salvar mudanças. Para interromper as cópias, escolha Desativado.")
            OutlinedButton(onClick = { tree.launch(null) }, enabled = !saving) {
                Text(if (plan.folder == null) "Escolher pasta local" else "Trocar pasta local")
            }
            plan.folder?.let {
                TextButton(onClick = { plan = plan.copy(folder = null) }, enabled = !saving) {
                    Text("Remover pasta · ${android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(it)).substringAfterLast('/')}")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Somente com Wi-Fi", Modifier.weight(1f))
                Switch(plan.wifi, { plan = plan.copy(wifi = it) }, enabled = !saving)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Somente carregando", Modifier.weight(1f))
                Switch(plan.charging, { plan = plan.copy(charging = it) }, enabled = !saving)
            }
            Text("Ao ativar, você autoriza o Jota a guardar a senha protegida neste aparelho. Desativar apaga a senha salva. Guarde-a para restaurar em outro celular.")
            Button(
                enabled = !saving && (plan.drive || plan.folder != null) && (!plan.drive || connected),
                onClick = { askPassword = true },
            ) { Text("Autorizar e agendar") }
        }
    }
    if (askPassword) {
        VaultPasswordDialog(
            title = "Senha para as cópias automáticas",
            confirmLabel = "Agendar",
            enforceMinimum = true,
            onDismiss = { askPassword = false },
            onConfirm = {
                askPassword = false
                applyPlan(plan, it)
            },
        )
    }
}
