package br.com.cido.ui.navigation

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.cido.CidoApplication
import br.com.cido.security.DeviceAuthenticationHost
import br.com.cido.security.LocalSensitiveActionAuthenticator
import br.com.cido.security.SensitiveActionAuthenticator
import br.com.cido.security.openDeviceSecuritySettings
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.data.local.entity.RecurringBillEntity
import br.com.cido.core.designsystem.components.CidoBrandMark
import br.com.cido.core.designsystem.components.CidoIcons
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.model.OcrPricePreference
import br.com.cido.core.domain.price.PriceComparisonWindow
import br.com.cido.di.AppContainer
import br.com.cido.ui.cartoes.InstallmentPurchaseDialog
import br.com.cido.ui.cofre.CofreScreen
import br.com.cido.ui.cofre.GuidedStart
import br.com.cido.ui.cofre.LocalTour
import br.com.cido.ui.cofre.guideTarget
import br.com.cido.ui.consultor.ConsultorScreen
import br.com.cido.ui.consultor.MarketSubTab
import br.com.cido.ui.contas.CsvImportReviewDialog
import br.com.cido.ui.contas.OfxImportReviewDialog
import br.com.cido.ui.extrato.ExtratoFilter
import br.com.cido.ui.extrato.ExtratoScreen
import br.com.cido.ui.extrato.ManualTransactionDialog
import br.com.cido.ui.market.MarketScreen
import br.com.cido.ui.ocr.OcrScannerScreen
import br.com.cido.ui.onboarding.Appearance
import br.com.cido.ui.onboarding.OnboardingScreen
import br.com.cido.ui.onboarding.appearance
import br.com.cido.ui.onboarding.applyLauncherIcon
import br.com.cido.ui.recorrencias.RecurringBillEditorDialog
import br.com.cido.ui.resumo.ResumoScreen
import br.com.cido.ui.state.CidoViewModelFactory
import br.com.cido.ui.state.CofreViewModel
import br.com.cido.ui.state.ConsultorViewModel
import br.com.cido.ui.state.ExtratoViewModel
import br.com.cido.ui.state.MarketScannerViewModel
import br.com.cido.ui.state.PendingCsvImport
import br.com.cido.ui.state.PendingOfxImport
import br.com.cido.ui.state.ResumoViewModel
import br.com.cido.ui.state.SessionCoordinator
import br.com.cido.ui.state.UiMessageBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

enum class CidoTab(val label: String) {
    RESUMO("Resumo"),
    EXTRATO("Extrato"),
    CONSULTOR("Consultor"),
    COFRE("Cofre"),
}

@Composable
fun CidoAppRoot(
    container: AppContainer,
    activity: FragmentActivity,
    pendingShortcutAction: StateFlow<String?> = remember { MutableStateFlow(null) },
    onConsumeShortcutAction: () -> Unit = {},
    onFlagSecureChanged: (Boolean) -> Unit,
) {
    val appLevelContainer = (activity.application as? CidoApplication)?.container
    val vmKeyPrefix = remember(container, appLevelContainer) {
        if (container === appLevelContainer) "prod" else "test-${System.identityHashCode(container)}"
    }
    val sharedMessageBus = remember(vmKeyPrefix) { UiMessageBus() }
    val factory = remember(container, sharedMessageBus) {
        CidoViewModelFactory(container = container, messageBus = sharedMessageBus)
    }
    val sessionCoordinator: SessionCoordinator = viewModel(
        key = "$vmKeyPrefix-session",
        factory = factory,
    )
    // Align shared message bus with the surviving SessionCoordinator instance after rotation.
    val effectiveFactory = remember(container, sessionCoordinator) {
        CidoViewModelFactory(container = container, messageBus = sessionCoordinator.messageBus)
    }

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(sessionCoordinator) {
        sessionCoordinator.ensureInitialized()
    }

    val isReady by sessionCoordinator.isReady.collectAsStateWithLifecycle()
    val databaseMaintenance by container.maintenanceLock.inMaintenance.collectAsStateWithLifecycle()
    val databaseRecoveryFailure by container.maintenanceLock.recoveryFailure.collectAsStateWithLifecycle()
    val profile by sessionCoordinator.profile.collectAsStateWithLifecycle(initialValue = null)
    val yearMonth by sessionCoordinator.selectedYearMonth.collectAsStateWithLifecycle()
    val statusMessage by sessionCoordinator.statusMessage.collectAsStateWithLifecycle()
    val currentTabName by sessionCoordinator.currentTabName.collectAsStateWithLifecycle()
    val openBackup by sessionCoordinator.openBackup.collectAsStateWithLifecycle()
    val isLocked by sessionCoordinator.isLocked.collectAsStateWithLifecycle()
    val authenticationRequest by sessionCoordinator.authenticationRequest.collectAsStateWithLifecycle()
    val authenticationMessage by sessionCoordinator.authenticationMessage.collectAsStateWithLifecycle()
    DeviceAuthenticationHost(
        activity = activity,
        request = authenticationRequest,
        currentRequest = { sessionCoordinator.authenticationRequest.value },
        onStage = sessionCoordinator::markAuthenticationStage,
        onResult = sessionCoordinator::completeAuthentication,
    )
    val assistantResetSignal by sessionCoordinator.assistantResetSignal.collectAsStateWithLifecycle()

    val currentTab = remember(currentTabName) {
        runCatching { CidoTab.valueOf(currentTabName) }.getOrDefault(CidoTab.RESUMO)
    }

    LaunchedEffect(activity.intent?.action) {
        if (activity.intent?.action == "br.com.cido.BACKUP") {
            sessionCoordinator.requestOpenBackup()
        }
    }

    val appearance = remember(profile) { profile?.appearance() ?: Appearance() }
    LaunchedEffect(profile?.appIconVariant) {
        if (profile != null && !applyLauncherIcon(activity, appearance.icon)) {
            sessionCoordinator.showMessage("Não foi possível atualizar o ícone. Tente novamente no Estúdio.")
        }
    }

    LaunchedEffect(profile?.flagSecureEnabled) {
        onFlagSecureChanged(profile?.flagSecureEnabled ?: true)
    }

    LaunchedEffect(statusMessage) {
        statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            sessionCoordinator.clearStatusMessage()
        }
    }

    val biometricEnabled = profile?.biometricLockEnabled == true
    DisposableEffect(sessionCoordinator) {
        val observer = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                sessionCoordinator.onProcessStop()
            }

            override fun onStart(owner: LifecycleOwner) {
                sessionCoordinator.onProcessStart()
            }
        }
        val processLifecycle = ProcessLifecycleOwner.get().lifecycle
        processLifecycle.addObserver(observer)
        onDispose { processLifecycle.removeObserver(observer) }
    }

    var showFabMenu by remember { mutableStateOf(false) }
    var showManualDialog by rememberSaveable { mutableStateOf(false) }
    var pendingOfxImport by remember { mutableStateOf<PendingOfxImport?>(null) }
    var pendingCsvImport by remember { mutableStateOf<PendingCsvImport?>(null) }

    val ofxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val preview = sessionCoordinator.previewOfxFromUri(uri)
                if (preview == null) {
                    sessionCoordinator.showMessage("Não foi possível ler o arquivo OFX.")
                } else {
                    pendingOfxImport = preview
                }
            }
        }
    }

    val csvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val preview = sessionCoordinator.previewCsvFromUri(uri)
                if (preview == null) {
                    sessionCoordinator.showMessage("Não foi possível ler o arquivo CSV.")
                } else {
                    pendingCsvImport = preview
                }
            }
        }
    }

    val receiptLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch { sessionCoordinator.importReceiptFromUri(uri) }
        }
    }

    CidoTheme(
        preset = appearance.preset,
        mode = appearance.mode,
        atmosphere = appearance.fixedAtmosphere,
        dynamicColorEnabled = appearance.dynamic,
        customArgb = appearance.custom,
        density = appearance.density,
        cardStyle = appearance.cards,
    ) {
        when {
            databaseRecoveryFailure != null -> {
                Surface(color = CidoTheme.neutrals.bgCanvas, modifier = Modifier.fillMaxSize()) {
                    Column(Modifier.systemBarsPadding().padding(CidoSpacing.xl),
                        verticalArrangement = Arrangement.Center) {
                        Text("Seus dados precisam de recuperação", style = CidoTextStyles.title)
                        Text(databaseRecoveryFailure.orEmpty())
                        Button(onClick = { scope.launch { sessionCoordinator.retryDatabaseRecovery() } }) {
                            Text("Tentar recuperar")
                        }
                    }
                }
            }

            !isReady || profile == null || databaseMaintenance -> {
                Surface(
                    color = CidoTheme.neutrals.bgCanvas,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .systemBarsPadding(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }

            isLocked && biometricEnabled -> {
                BiometricLockScreen(
                    message = authenticationMessage,
                    busy = authenticationRequest != null,
                    onUnlockClick = { sessionCoordinator.requestAuthentication("Desbloquear Cido") {} },
                    onConfigureClick = {
                        try {
                            openDeviceSecuritySettings(activity)
                        } catch (_: Exception) {
                            sessionCoordinator.showAuthenticationMessage("Abra as configurações de segurança do aparelho para cadastrar seu bloqueio.")
                        }
                    },
                )
            }

            profile!!.onboardingCompletedAt == null -> {
                OnboardingScreen(
                    profile = profile!!,
                    authenticationMessage = authenticationMessage,
                    onComplete = { choice, bio ->
                        if (bio) {
                            sessionCoordinator.requestAuthentication("Ativar bloqueio do Cido") {
                                sessionCoordinator.completeOnboarding(choice, true)
                            }
                        } else {
                            scope.launch { sessionCoordinator.completeOnboarding(choice, false) }
                        }
                    },
                    onRestoreBackup = {
                        scope.launch {
                            sessionCoordinator.requestOpenBackup()
                            sessionCoordinator.completeOnboarding(appearance, false)
                        }
                    },
                )
            }

            else -> {
                val shortcutAction by pendingShortcutAction.collectAsStateWithLifecycle()
                LaunchedEffect(shortcutAction) {
                    when (shortcutAction) {
                        "br.com.cido.OPEN_OCR" -> {
                            sessionCoordinator.openOcrScanner(initialReceipt = false)
                            onConsumeShortcutAction()
                        }
                        "br.com.cido.OPEN_MANUAL" -> {
                            showManualDialog = true
                            onConsumeShortcutAction()
                        }
                        "br.com.cido.BACKUP" -> {
                            sessionCoordinator.requestOpenBackup()
                            onConsumeShortcutAction()
                        }
                    }
                }
                CidoMainScaffold(
                    vmKeyPrefix = vmKeyPrefix,
                    factory = effectiveFactory,
                    sessionCoordinator = sessionCoordinator,
                    activeProfile = profile!!,
                    yearMonth = yearMonth,
                    snackbarHostState = snackbarHostState,
                    currentTab = currentTab,
                    openBackup = openBackup,
                    consumeBackup = sessionCoordinator::consumeOpenBackup,
                    assistantResetSignal = assistantResetSignal,
                    onSelectTab = { sessionCoordinator.selectTab(it.name) },
                    showFabMenu = showFabMenu,
                    onShowFabMenuChange = { showFabMenu = it },
                    showManualDialog = showManualDialog,
                    onShowManualDialogChange = { showManualDialog = it },
                    onLaunchOfx = { ofxLauncher.launch(arrayOf("*/*")) },
                    onLaunchCsv = { csvLauncher.launch(arrayOf("text/*", "*/*")) },
                    onLaunchReceipt = { receiptLauncher.launch(arrayOf("application/pdf", "image/*")) },
                )

                if (pendingOfxImport != null || pendingCsvImport != null) {
                    val allAccounts by sessionCoordinator.allAccounts.collectAsStateWithLifecycle(initialValue = emptyList())
                    pendingOfxImport?.let { preview ->
                        OfxImportReviewDialog(
                            preview = preview,
                            activeAccounts = allAccounts.filterNot { it.isArchived },
                            onDismiss = { pendingOfxImport = null },
                            onConfirm = { accountId ->
                                pendingOfxImport = null
                                scope.launch { sessionCoordinator.commitOfxImport(preview, accountId) }
                            },
                        )
                    }

                    pendingCsvImport?.let { preview ->
                        CsvImportReviewDialog(
                            preview = preview,
                            activeAccounts = allAccounts.filterNot { it.isArchived },
                            onDismiss = { pendingCsvImport = null },
                            onConfirm = { mapping, fallbackAccountId ->
                                pendingCsvImport = null
                                scope.launch { sessionCoordinator.commitCsvImport(preview, mapping, fallbackAccountId) }
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CidoMainScaffold(
    vmKeyPrefix: String,
    factory: CidoViewModelFactory,
    sessionCoordinator: SessionCoordinator,
    activeProfile: LocalProfileEntity,
    yearMonth: String,
    snackbarHostState: SnackbarHostState,
    currentTab: CidoTab,
    openBackup: Boolean,
    consumeBackup: () -> Unit,
    assistantResetSignal: Int,
    onSelectTab: (CidoTab) -> Unit,
    showFabMenu: Boolean,
    onShowFabMenuChange: (Boolean) -> Unit,
    showManualDialog: Boolean,
    onShowManualDialogChange: (Boolean) -> Unit,
    onLaunchOfx: () -> Unit,
    onLaunchCsv: () -> Unit,
    onLaunchReceipt: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val market by sessionCoordinator.showMarket.collectAsStateWithLifecycle()
    val review by sessionCoordinator.marketReviewRequested.collectAsStateWithLifecycle()
    val showOcrScanner by sessionCoordinator.showOcrScanner.collectAsStateWithLifecycle()
    val scannerInitialReceipt by sessionCoordinator.scannerInitialReceipt.collectAsStateWithLifecycle()
    val receiptTargetTxId by sessionCoordinator.receiptTargetTxId.collectAsStateWithLifecycle()

    var importsOnly by remember { mutableStateOf(false) }
    var showInstallmentDialog by remember { mutableStateOf(false) }
    var showRecurringDialog by remember { mutableStateOf(false) }
    var editingRecurringBill by remember { mutableStateOf<RecurringBillEntity?>(null) }
    var prices by remember { mutableStateOf<MarketSubTab?>(null) }

    val recurringBills by sessionCoordinator.recurringBills.collectAsStateWithLifecycle(initialValue = emptyList())
    LaunchedEffect(yearMonth, recurringBills.size) {
        sessionCoordinator.ensureRecurringOccurrencesForMonth(yearMonth)
    }

    val resumoVm: ResumoViewModel = viewModel(key = "$vmKeyPrefix-resumo", factory = factory)
    val extratoVm: ExtratoViewModel = viewModel(key = "$vmKeyPrefix-extrato", factory = factory)
    val marketVm: MarketScannerViewModel = viewModel(key = "$vmKeyPrefix-market", factory = factory)
    val consultorVm: ConsultorViewModel = viewModel(key = "$vmKeyPrefix-consultor", factory = factory)
    val cofreVm: CofreViewModel = viewModel(key = "$vmKeyPrefix-cofre", factory = factory)

    GuidedStart(
        sessionCoordinator = sessionCoordinator,
        json = activeProfile.seenTutorialsJson,
        enabled = !showOcrScanner && !openBackup,
        home = {
            sessionCoordinator.closeMarket()
            onSelectTab(CidoTab.RESUMO)
        },
    ) {
        if (market && !showOcrScanner) {
            MarketScreen(
                viewModel = marketVm,
                profile = activeProfile,
                review = review,
                consumeReview = sessionCoordinator::consumeMarketReview,
                back = sessionCoordinator::closeMarket,
                scan = { isReceipt -> sessionCoordinator.openOcrScanner(initialReceipt = isReceipt) },
                compare = { subTab ->
                    prices = subTab
                    sessionCoordinator.closeMarket()
                    onSelectTab(CidoTab.CONSULTOR)
                },
            )
        } else if (!showOcrScanner) Scaffold(
            containerColor = CidoTheme.neutrals.bgCanvas,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                NavigationBar(
                    containerColor = CidoTheme.neutrals.bgSurface,
                    contentColor = CidoTheme.neutrals.textPrimary,
                ) {
                    CidoTab.entries.forEach { tab ->
                        val icon = when (tab) {
                            CidoTab.RESUMO -> CidoIcons.Summary
                            CidoTab.EXTRATO -> CidoIcons.Statement
                            CidoTab.CONSULTOR -> CidoIcons.Advisor
                            CidoTab.COFRE -> CidoIcons.Vault
                        }
                        val tour = LocalTour.current
                        NavigationBarItem(
                            modifier = Modifier.guideTarget(tab.label).testTag("tab-${tab.label}"),
                            selected = currentTab == tab,
                            onClick = { tour.advance(tab.label); prices = null; onSelectTab(tab) },
                            icon = { Icon(icon, contentDescription = tab.label) },
                            label = {
                                val scale = LocalDensity.current.fontScale
                                Text(
                                    tab.label,
                                    maxLines = 1,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontSize = MaterialTheme.typography.labelMedium.fontSize / maxOf(1f, scale / 1.15f),
                                    ),
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                Crossfade(targetState = currentTab, label = "Navegação") { tab ->
                    when (tab) {
                        CidoTab.RESUMO -> ResumoScreen(
                            profile = activeProfile,
                            onManual = { onShowManualDialogChange(true) },
                            onScan = { sessionCoordinator.openMarket(review = false) },
                            onImport = { importsOnly = true },
                            onReview = {
                                extratoVm.setSelectedFilter(ExtratoFilter.REVIEW.name)
                                onSelectTab(CidoTab.EXTRATO)
                            },
                            viewModel = resumoVm,
                            yearMonth = yearMonth,
                            hideBalances = activeProfile.hideBalancesDefault,
                            flagSecureEnabled = activeProfile.flagSecureEnabled,
                            onNewInstallment = { showInstallmentDialog = true },
                            onNewRecurringBill = {
                                editingRecurringBill = null
                                showRecurringDialog = true
                            },
                            onEditRecurringBill = { bill ->
                                editingRecurringBill = bill
                                showRecurringDialog = true
                            },
                            onContinueShoppingList = { sessionCoordinator.openMarket(review = false) },
                            onReviewShoppingList = { sessionCoordinator.openMarket(review = true) },
                            onPreviousMonth = sessionCoordinator::selectPreviousMonth,
                            onNextMonth = sessionCoordinator::selectNextMonth,
                            onToggleHideBalances = { scope.launch { sessionCoordinator.toggleHideBalances() } },
                            onOpenDuplicates = {
                                extratoVm.setSelectedFilter(ExtratoFilter.DUPLICATES.name)
                                onSelectTab(CidoTab.EXTRATO)
                            },
                        )

                        CidoTab.EXTRATO -> ExtratoScreen(
                            onAdd = { onShowFabMenuChange(true) },
                            onScan = { sessionCoordinator.openOcrScanner(initialReceipt = false) },
                            onSyncReceipt = { txId ->
                                sessionCoordinator.openOcrScanner(initialReceipt = true, receiptTargetTxId = txId)
                            },
                            viewModel = extratoVm,
                            yearMonth = yearMonth,
                            hideBalances = activeProfile.hideBalancesDefault,
                            onContinueShoppingList = { sessionCoordinator.openMarket(review = false) },
                            onReviewShoppingList = { sessionCoordinator.openMarket(review = true) },
                        )

                        CidoTab.CONSULTOR -> ConsultorScreen(
                            initialMarket = prices,
                            viewModel = consultorVm,
                            yearMonth = yearMonth,
                            hideBalances = activeProfile.hideBalancesDefault,
                            defaultPriceWindow = PriceComparisonWindow.fromStored(activeProfile.priceComparisonWindow),
                            assistantResetSignal = assistantResetSignal,
                        )

                        CidoTab.COFRE -> CompositionLocalProvider(
                            LocalSensitiveActionAuthenticator provides remember(sessionCoordinator) {
                                SensitiveActionAuthenticator(sessionCoordinator::requestAuthentication)
                            },
                        ) {
                            CofreScreen(
                                openBackup = openBackup,
                                consumeBackup = consumeBackup,
                                viewModel = cofreVm,
                                profile = activeProfile,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showOcrScanner) {
        val ocrPref = runCatching {
            OcrPricePreference.valueOf(activeProfile.ocrPricePreference)
        }.getOrDefault(OcrPricePreference.ASK)
        OcrScannerScreen(
            viewModel = marketVm,
            ocrPreference = ocrPref,
            defaultPriceWindow = PriceComparisonWindow.fromStored(activeProfile.priceComparisonWindow),
            hideBalances = activeProfile.hideBalancesDefault,
            initialReceipt = scannerInitialReceipt,
            receiptTargetTxId = receiptTargetTxId,
            onSelectReceiptTargetTxId = sessionCoordinator::setReceiptTargetTxId,
            onCart = {
                sessionCoordinator.closeOcrScanner()
                sessionCoordinator.openMarket(review = false)
            },
            onDismiss = sessionCoordinator::closeOcrScanner,
        )
    }

    if (importsOnly) {
        ModalBottomSheet(onDismissRequest = { importsOnly = false }) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text("Importar", style = CidoTextStyles.headline)
                listOf(
                    "Extrato OFX" to onLaunchOfx,
                    "Planilha CSV" to onLaunchCsv,
                    "Comprovante em PDF ou foto" to onLaunchReceipt,
                ).forEach { (label, open) ->
                    TextButton(onClick = { importsOnly = false; open() }) { Text(label) }
                }
            }
        }
    }

    if (showFabMenu) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { onShowFabMenuChange(false) },
            sheetState = sheetState,
            containerColor = CidoTheme.neutrals.bgSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CidoSpacing.lg)
                    .padding(bottom = CidoSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                Text(
                    text = "Adicionar ao Cido",
                    style = CidoTextStyles.title,
                    color = CidoTheme.neutrals.textPrimary,
                    modifier = Modifier.padding(bottom = CidoSpacing.xs),
                )
                Button(
                    onClick = {
                        onShowFabMenuChange(false)
                        sessionCoordinator.openOcrScanner(initialReceipt = false)
                    },
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Escanear etiqueta (OCR)", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        onShowFabMenuChange(false)
                        onShowManualDialogChange(true)
                    },
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Lançamento manual", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        onShowFabMenuChange(false)
                        showInstallmentDialog = true
                    },
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Compra parcelada", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        onShowFabMenuChange(false)
                        editingRecurringBill = null
                        showRecurringDialog = true
                    },
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Conta fixa", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        onShowFabMenuChange(false)
                        onLaunchOfx()
                    },
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Importar extrato .OFX", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        onShowFabMenuChange(false)
                        onLaunchCsv()
                    },
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Importar extrato .CSV (;)", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        onShowFabMenuChange(false)
                        onLaunchReceipt()
                    },
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Importar comprovante (.PDF / foto)", maxLines = 1) }
                TextButton(
                    onClick = { onShowFabMenuChange(false) },
                    modifier = Modifier
                        .align(Alignment.End)
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Fechar") }
            }
        }
    }

    if (showManualDialog || showInstallmentDialog || showRecurringDialog) {
        val allAccounts by sessionCoordinator.allAccounts.collectAsStateWithLifecycle(initialValue = emptyList())
        val categories by sessionCoordinator.categories.collectAsStateWithLifecycle(initialValue = emptyList())

        if (showManualDialog) {
            val controller = sessionCoordinator.manualEntry
            val entry by controller.state.collectAsStateWithLifecycle()
            LaunchedEffect(controller) { controller.open() }
            LaunchedEffect(entry.completed) {
                if (entry.completed) {
                    controller.consumeCompletion()
                    onShowManualDialogChange(false)
                }
            }
            if (entry.loading) {
                AlertDialog(onDismissRequest = { onShowManualDialogChange(false) },
                    title = { Text("Novo lançamento") }, text = { Text("Abrindo rascunho protegido...") },
                    confirmButton = { TextButton(onClick = { onShowManualDialogChange(false) }) { Text("Fechar") } })
            } else ManualTransactionDialog(
                accounts = allAccounts,
                categories = categories,
                draft = entry.draft,
                onDraftChange = controller::update,
                saving = entry.saving,
                persisted = entry.persisted,
                errorMessage = entry.errorMessage,
                inaccessible = entry.inaccessible,
                onDiscard = controller::discard,
                onDismiss = { onShowManualDialogChange(false) },
                onSave = { _, _, _, catId, _, _, accountId, _, _, _ -> controller.save(accountId, catId) },
            )
        }

        if (showInstallmentDialog) {
            InstallmentPurchaseDialog(
                accounts = allAccounts,
                categories = categories,
                onDismiss = { showInstallmentDialog = false },
                onConfirm = { accId, catId, desc, cents, date, total, start, remainingOnly ->
                    showInstallmentDialog = false
                    scope.launch {
                        runCatching {
                            sessionCoordinator.createInstallmentPlan(
                                accountId = accId,
                                categoryId = catId,
                                description = desc,
                                totalAmountCents = cents,
                                purchaseDate = date,
                                totalInstallments = total,
                                startingInstallment = start,
                                amountIsRemainingOnly = remainingOnly,
                            )
                        }.onFailure { err ->
                            sessionCoordinator.showMessage(err.message ?: "Não foi possível salvar o parcelamento.")
                        }
                    }
                },
            )
        }

        if (showRecurringDialog) {
            RecurringBillEditorDialog(
                existing = editingRecurringBill,
                accounts = allAccounts,
                categories = categories,
                onDismiss = {
                    showRecurringDialog = false
                    editingRecurringBill = null
                },
                onSave = { existingId, name, accId, catId, cents, freq, dueDay, startDate, reminderDays ->
                    showRecurringDialog = false
                    editingRecurringBill = null
                    scope.launch {
                        runCatching {
                            sessionCoordinator.saveRecurringBill(
                                existingId = existingId,
                                name = name,
                                accountId = accId,
                                categoryId = catId,
                                amountCents = cents,
                                frequency = freq,
                                dueDay = dueDay,
                                startDate = startDate,
                                reminderDaysBefore = reminderDays,
                                selectedYearMonthIso = yearMonth,
                            )
                        }.onFailure { err ->
                            sessionCoordinator.showMessage(err.message ?: "Não foi possível salvar a conta fixa.")
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun BiometricLockScreen(
    message: String?,
    busy: Boolean,
    onUnlockClick: () -> Unit,
    onConfigureClick: () -> Unit,
) {
    Surface(
        color = CidoTheme.neutrals.bgCanvas,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(CidoSpacing.xl),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CidoBrandMark(size = 56.dp)
            Text(
                text = "Cido bloqueado",
                style = CidoTextStyles.headline,
                color = CidoTheme.neutrals.textPrimary,
                modifier = Modifier.padding(top = CidoSpacing.md),
            )
            Button(
                onClick = onUnlockClick,
                enabled = !busy,
                shape = CidoShapes.control,
                modifier = Modifier
                    .padding(top = CidoSpacing.lg)
                    .heightIn(min = CidoSpacing.minTouchTarget),
            ) { Text("Desbloquear") }
            message?.let { Text(it, modifier = Modifier.padding(top = CidoSpacing.md)) }
            TextButton(onClick = onConfigureClick, enabled = !busy) { Text("Configurar segurança do aparelho") }
        }
    }
}
