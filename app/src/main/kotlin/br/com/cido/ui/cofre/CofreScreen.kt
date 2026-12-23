package br.com.cido.ui.cofre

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
import br.com.cido.BuildConfig
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.domain.model.AccountType
import br.com.cido.ui.contas.AccountEditorDialog
import br.com.cido.ui.contas.accountTypeLabel
import br.com.cido.ui.contas.formatAccountLabel
import br.com.cido.core.designsystem.components.CidoBrandMark
import br.com.cido.core.designsystem.components.VaultStatusCard
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.designsystem.theme.CidoThemeTokens
import br.com.cido.core.domain.model.BackupDestination
import br.com.cido.core.domain.model.OcrPricePreference
import br.com.cido.core.domain.model.ThemeMode
import br.com.cido.core.domain.model.ThemePreset
import br.com.cido.core.domain.notification.BrazilianBankCatalog
import br.com.cido.core.domain.notification.BrazilianBankDescriptor
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.price.PriceComparisonWindow
import br.com.cido.core.vault.format.VaultCodec
import br.com.cido.core.vault.format.VaultPasswordPolicy
import br.com.cido.core.vault.manager.PreparedVaultRestore
import br.com.cido.core.vault.provider.BackupRemoteRef
import br.com.cido.nls.NlsDiagnosticEvent
import br.com.cido.nls.NlsEventOutcome
import br.com.cido.ui.state.CidoAppState
import br.com.cido.vault.AutoSchedule
import br.com.cido.vault.Frequency
import br.com.cido.vault.Schedule
import br.com.cido.vault.DriveAuthOutcome
import br.com.cido.vault.GoogleDriveAuthHelper
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun CofreScreen(
    appState: CidoAppState,
    profile: LocalProfileEntity,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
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
        runCatching { ThemePreset.valueOf(profile.themePreset) }.getOrDefault(CidoThemeTokens.defaultPreset)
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
        contentPadding = PaddingValues(CidoSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(CidoSpacing.md),
    ) {
        item {
            Text("Cofre", style = CidoTextStyles.headline, color = neutrals.textPrimary)
        }

        item {
            VaultStatusCard(
                lastBackupLabel = latestBackup?.let {
                    "Última operação (${it.operation}): ${CidoAppState.formatShortDatePtBr(it.createdAt)} • ${it.fileName}"
                },
            )
            CofreHelp(
                "(i) Segurança do cofre",
                "O SQLCipher protege os dados no aparelho. O backup usa Argon2id e AES-256-GCM com sua senha. " +
                    "Versão da base: ${CidoDatabase.CURRENT_SCHEMA_VERSION}." +
                    (latestBackup?.sha256Hex?.let { " SHA-256: $it" } ?: ""),
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                Button(
                    onClick = {
                        exportLauncher.launch(VaultCodec.suggestedVaultFileName(CidoDatabase.CURRENT_SCHEMA_VERSION))
                    },
                    enabled = !isDriveBusy,
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Exportar .vault") }

                OutlinedButton(
                    onClick = { restoreLauncher.launch(arrayOf("*/*")) },
                    enabled = !isDriveBusy,
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = CidoSpacing.minTouchTarget),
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
                    shape = CidoShapes.control,
                    color = semantics.neutralInfoContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(CidoSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    ) {
                        Text(
                            text = busyMessage ?: "Processando cofre...",
                            style = CidoTextStyles.label,
                            color = neutrals.textPrimary,
                        )
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        item {
            Surface(
                shape = CidoShapes.card,
                color = neutrals.bgSurface,
                border = BorderStroke(1.dp, neutrals.borderHairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(CidoSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Backup no Google Drive",
                            style = CidoTextStyles.title,
                            color = neutrals.textPrimary,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = CidoSpacing.sm),
                        )
                        Surface(
                            shape = CidoShapes.pill,
                            color = if (isDriveConnected) semantics.incomeContainer else neutrals.bgSurfaceMuted,
                        ) {
                            Text(
                                text = if (isDriveConnected) "Conectado" else "Opcional",
                                style = CidoTextStyles.label,
                                color = if (isDriveConnected) semantics.income else neutrals.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = CidoSpacing.sm, vertical = CidoSpacing.xs),
                            )
                        }
                    }
                    Text(
                        "Salve uma cópia protegida no Drive ou use o backup manual sem internet.",
                        style = CidoTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                    CofreHelp(
                        "(i) Privacidade no Drive",
                        "O acesso se limita à pasta privada do Cido (drive.appdata). O arquivo é protegido antes do envio.",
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
                            shape = CidoShapes.control,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = CidoSpacing.minTouchTarget),
                        ) { Text("Conectar Google Drive", maxLines = 1) }
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                            verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                        ) {
                            Button(
                                onClick = { showDriveExportPassword = true },
                                enabled = !isDriveBusy,
                                shape = CidoShapes.control,
                                modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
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
                                shape = CidoShapes.control,
                                modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
                            ) { Text("Restaurar do Drive", maxLines = 1) }

                            TextButton(
                                onClick = { appState.disconnectGoogleDrive() },
                                enabled = !isDriveBusy,
                                modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
                            ) { Text("Desconectar", maxLines = 1) }
                        }
                    }
                }
            }
        }

        item { AutoBackupSettings(appState, isDriveConnected) }

        item {
            Text("Privacidade e segurança", style = CidoTextStyles.title, color = neutrals.textPrimary)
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
                shape = CidoShapes.card,
                color = neutrals.bgSurface,
                border = BorderStroke(1.dp, neutrals.borderHairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(CidoSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                ) {
                    Text("Preferência OCR multi-preço", style = CidoTextStyles.title, color = neutrals.textPrimary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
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
                shape = CidoShapes.card,
                color = neutrals.bgSurface,
                border = BorderStroke(1.dp, neutrals.borderHairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(CidoSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                ) {
                    Text("Comparação de preços (OCR)", style = CidoTextStyles.title, color = neutrals.textPrimary)
                    Text(
                        "Janela padrão usada ao comparar o preço de uma etiqueta com compras anteriores (mesma medida e variante).",
                        style = CidoTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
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
                shape = CidoShapes.card,
                color = neutrals.bgSurface,
                border = BorderStroke(1.dp, neutrals.borderHairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(CidoSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                ) {
                    Text("Aparência", style = CidoTextStyles.title, color = neutrals.textPrimary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    ) {
                        CidoThemeTokens.presets.forEach { spec ->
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
                        horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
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
                            Text("Cores dinâmicas", style = CidoTextStyles.body, color = neutrals.textPrimary)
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
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Contas e cartões", style = CidoTextStyles.title, color = neutrals.textPrimary)
                    TextButton(onClick = {
                        editingAccount = null
                        showAccountEditor = true
                    }) { Text("Adicionar") }
                }
                Text(
                    "Cadastro 100% offline. Identificadores aparecem mascarados e o histórico é preservado ao arquivar.",
                    style = CidoTextStyles.label,
                    color = neutrals.textSecondary,
                )
            }
        }

        items(allAccounts, key = { "acc_${it.id}" }) { account ->
            val parentName = account.parentAccountId?.let { pid -> allAccounts.firstOrNull { it.id == pid }?.name }
            val typeLabel = runCatching { accountTypeLabel(AccountType.valueOf(account.accountType)) }.getOrDefault("Conta")
            Surface(
                shape = CidoShapes.card,
                color = neutrals.bgSurface,
                border = BorderStroke(1.dp, neutrals.borderHairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(CidoSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    Text(
                        formatAccountLabel(account),
                        style = CidoTextStyles.body,
                        color = if (account.isArchived) neutrals.textSecondary else neutrals.textPrimary,
                    )
                    val subtitle = listOfNotNull(
                        typeLabel,
                        parentName?.let { "Vinculado a $it" },
                    ).joinToString(" • ")
                    Text(subtitle, style = CidoTextStyles.label, color = neutrals.textSecondary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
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

        item {
            Surface(
                shape = CidoShapes.card,
                color = neutrals.bgSurface,
                border = BorderStroke(1.dp, neutrals.borderHairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(CidoSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                ) {
                    Text("Sobre & Privacidade", style = CidoTextStyles.title, color = neutrals.textPrimary)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(CidoSpacing.md),
                    ) {
                        CidoBrandMark(size = 28.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "Cido ${BuildConfig.VERSION_NAME}",
                                style = CidoTextStyles.body,
                                color = neutrals.textPrimary,
                            )
                            Text(
                                "Licença Apache-2.0 · 100% offline e zero telemetria",
                                style = CidoTextStyles.label,
                                color = neutrals.textSecondary,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { showPrivacySheet = true },
                        shape = CidoShapes.control,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = CidoSpacing.minTouchTarget),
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
                Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs)) {
                    Text("Backup validado com sucesso.")
                    Text("Transações: ${prepared.preview.transactionCount}")
                    Text("Listas / Itens de compra: ${prepared.preview.shoppingSessionCount} / ${prepared.preview.shoppingItemCount}")
                    Text("Orçamentos / Metas: ${prepared.preview.budgetCount} / ${prepared.preview.goalCount}")
                    Text("Notificações de bancos: ${prepared.preview.allowlistCount}")
                    Text("Contas: ${prepared.preview.accountCount} • Categorias: ${prepared.preview.categoryCount}")
                    Text("Versão dos dados: ${prepared.preview.header.schemaVersion}", style = CidoTextStyles.monoMeta)
                    if (prepared.preview.requiresSchemaMigration) {
                        Text(
                            "O backup será atualizado em uma cópia temporária antes da troca.",
                            style = CidoTextStyles.label,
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
                Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs)) {
                    refs.forEach { ref ->
                        val dateLabel = ref.modifiedAtEpochMs?.let(CidoAppState::formatShortDatePtBr) ?: "Data desconhecida"
                        val sizeKb = ref.byteSize?.let { "${it / 1024L} KB" }.orEmpty()
                        OutlinedButton(
                            onClick = {
                                driveBackupList = null
                                pendingDriveRestoreRef = ref
                            },
                            shape = CidoShapes.control,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = CidoSpacing.minTouchTarget),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(ref.fileName, style = CidoTextStyles.body, maxLines = 1)
                                Text(
                                    listOfNotNull(dateLabel, sizeKb.takeIf { it.isNotEmpty() }).joinToString(" • "),
                                    style = CidoTextStyles.label,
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
                    .padding(horizontal = CidoSpacing.lg)
                    .padding(bottom = CidoSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                Text("Diagnóstico de notificações (local)", style = CidoTextStyles.title, color = neutrals.textPrimary)
                Text(
                    "Últimos 25 eventos criptografados apenas neste aparelho (somente apps autorizados). Nenhum dado sai do celular.",
                    style = CidoTextStyles.label,
                    color = neutrals.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                    OutlinedButton(
                        onClick = { scope.launch { nlsDiagEvents = appState.readNlsDiagnosticEvents() } },
                        shape = CidoShapes.control,
                        modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
                    ) { Text("Atualizar", maxLines = 1) }
                    TextButton(
                        onClick = {
                            scope.launch {
                                appState.clearNlsDiagnosticEvents()
                                nlsDiagEvents = emptyList()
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
                                            CidoAppState.formatShortDatePtBr(ev.timestampMs),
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
                    .padding(horizontal = CidoSpacing.lg)
                    .padding(bottom = CidoSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                ) {
                    CidoBrandMark(size = 28.dp)
                    Text("Privacidade no Cido", style = CidoTextStyles.title, color = neutrals.textPrimary)
                }
                Text(
                    "Seus dados financeiros ficam exclusivamente neste aparelho em um banco de dados protegido. Não existem servidores próprios, login, anúncios ou telemetria.",
                    style = CidoTextStyles.body,
                    color = neutrals.textPrimary,
                )
                Text("Permissões utilizadas", style = CidoTextStyles.title, color = neutrals.textPrimary)
                Text(
                    "• Câmera (opcional): lê etiquetas, cupons e QR Code NFC-e offline. Nenhuma imagem sai do aparelho.",
                    style = CidoTextStyles.body,
                    color = neutrals.textSecondary,
                )
                Text(
                    "• Notificações (opcional): monitora apenas os apps bancários que você autorizar.",
                    style = CidoTextStyles.body,
                    color = neutrals.textSecondary,
                )
                Text(
                    "• Internet (opcional): usada somente quando você conecta o Google Drive para enviar ou restaurar seu .vault já cifrado.",
                    style = CidoTextStyles.body,
                    color = neutrals.textSecondary,
                )
                Text(
                    "• Biometria (opcional): autenticação nativa do Android para desbloquear o app.",
                    style = CidoTextStyles.body,
                    color = neutrals.textSecondary,
                )
                Text(
                    "Backup automático do Android desativado (allowBackup=\"false\"). Para apagar tudo, basta limpar o armazenamento do app ou desinstalá-lo.",
                    style = CidoTextStyles.label,
                    color = neutrals.textSecondary,
                )
                Text(
                    "Privacidade: https://jota-br.web.app/privacidade\nTermos: https://jota-br.web.app/termos",
                    style = CidoTextStyles.monoMeta,
                    color = semantics.neutralInfo,
                )
                TextButton(
                    onClick = { showPrivacySheet = false },
                    modifier = Modifier
                        .align(Alignment.End)
                        .heightIn(min = CidoSpacing.minTouchTarget),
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
    val neutrals = CidoTheme.neutrals
    Surface(
        shape = CidoShapes.card,
        color = neutrals.bgSurface,
        border = BorderStroke(1.dp, neutrals.borderHairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CidoSpacing.lg),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = CidoTextStyles.body, color = neutrals.textPrimary)
                Text(subtitle, style = CidoTextStyles.label, color = neutrals.textSecondary)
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
            Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                if (enforceMinimum) {
                    Text(
                        "A senha-mestre não é armazenada. Se perdê-la, não será possível recuperar o backup.",
                        style = CidoTextStyles.label,
                        color = CidoTheme.semantics.warning,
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
                    Text(strengthLabel, style = CidoTextStyles.label, color = CidoTheme.neutrals.textSecondary)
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
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Buscar por nome") },
                    singleLine = true,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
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
        if (expanded) Text(details, style = CidoTextStyles.body, color = CidoTheme.neutrals.textSecondary)
    }
}

@Composable
private fun AutoBackupSettings(appState: CidoAppState, connected: Boolean) {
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

    Column(Modifier.padding(CidoSpacing.md), verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
        Text("Backup automático · ${active.frequency.label}", style = CidoTextStyles.title)
        AutoSchedule.status(context)?.let { Text(it, style = CidoTextStyles.label) }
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
            Text("Ao ativar, você autoriza o Cido a guardar a senha protegida neste aparelho. Desativar apaga a senha salva. Guarde-a para restaurar em outro celular.")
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
