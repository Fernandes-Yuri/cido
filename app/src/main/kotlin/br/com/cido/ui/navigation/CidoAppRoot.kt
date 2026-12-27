package br.com.cido.ui.navigation

import br.com.cido.ui.cofre.GuidedStart
import br.com.cido.ui.cofre.guideTarget
import br.com.cido.ui.consultor.MarketSubTab
import br.com.cido.ui.market.MarketScreen
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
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
import androidx.compose.animation.Crossfade
import br.com.cido.core.designsystem.components.CidoIcons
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import br.com.cido.core.data.importing.CsvImportMapping
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.data.local.entity.RecurringBillEntity
import br.com.cido.core.domain.recurring.RecurrenceSeriesStatus
import br.com.cido.ui.recorrencias.RecurringBillEditorDialog
import br.com.cido.core.designsystem.components.CidoBrandMark
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.model.OcrPricePreference
import br.com.cido.core.domain.price.PriceComparisonWindow
import br.com.cido.di.AppContainer
import br.com.cido.ui.cartoes.InstallmentPurchaseDialog
import br.com.cido.ui.cofre.CofreScreen
import br.com.cido.ui.consultor.ConsultorScreen
import br.com.cido.ui.contas.CsvImportReviewDialog
import br.com.cido.ui.contas.OfxImportReviewDialog
import br.com.cido.ui.extrato.ExtratoFilter
import br.com.cido.ui.extrato.ExtratoScreen
import br.com.cido.ui.extrato.ManualTransactionDialog
import br.com.cido.ui.ocr.OcrScannerScreen
import br.com.cido.ui.onboarding.*
import br.com.cido.ui.resumo.ResumoScreen
import br.com.cido.ui.state.CidoAppState
import br.com.cido.ui.state.PendingCsvImport
import br.com.cido.ui.state.PendingOfxImport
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
    val appState = remember(container) { CidoAppState(container) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(appState) {
        appState.initialize()
    }

    val isReady by appState.isReady.collectAsState()
    val profile by appState.profile.collectAsState(initial = null)
    val yearMonth by appState.selectedYearMonth.collectAsState()
    val statusMessage by appState.statusMessage.collectAsState()

    val appearance = remember(profile) { profile?.appearance() ?: Appearance() }
    LaunchedEffect(profile?.appIconVariant) {
        if (profile != null && !applyLauncherIcon(activity, appearance.icon)) {
            appState.showMessage("Não foi possível atualizar o ícone. Tente novamente no Estúdio.")
        }
    }

    LaunchedEffect(profile?.flagSecureEnabled) {
        onFlagSecureChanged(profile?.flagSecureEnabled ?: true)
    }

    LaunchedEffect(statusMessage) {
        statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            appState.clearStatusMessage()
        }
    }

    // Biometric lock gate respecting biometric_grace_seconds (default 60s).
    var lastBackgroundMs by remember { mutableLongStateOf(0L) }
    var isLocked by remember { mutableStateOf(false) }
    var assistantResetSignal by remember { mutableStateOf(0) }
    val biometricEnabled = profile?.biometricLockEnabled == true
    val graceSeconds = profile?.biometricGraceSeconds ?: container.defaultBiometricGraceSeconds

    LaunchedEffect(isLocked) {
        if (isLocked) {
            assistantResetSignal += 1
        }
    }

    DisposableEffect(biometricEnabled, graceSeconds) {
        val observer = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                lastBackgroundMs = SystemClock.elapsedRealtime()
            }

            override fun onStart(owner: LifecycleOwner) {
                if (!biometricEnabled) {
                    isLocked = false
                    return
                }
                val elapsedMs = if (lastBackgroundMs == 0L) Long.MAX_VALUE else SystemClock.elapsedRealtime() - lastBackgroundMs
                if (elapsedMs >= graceSeconds * 1_000L) {
                    isLocked = true
                }
            }
        }
        val processLifecycle = ProcessLifecycleOwner.get().lifecycle
        processLifecycle.addObserver(observer)
        onDispose { processLifecycle.removeObserver(observer) }
    }

    var openBackup by rememberSaveable { mutableStateOf(activity.intent.action == "br.com.cido.BACKUP") }
    var currentTab by rememberSaveable { mutableStateOf(if (activity.intent.action == "br.com.cido.BACKUP") CidoTab.COFRE else CidoTab.RESUMO) }
    var extratoFilter by rememberSaveable { mutableStateOf(ExtratoFilter.ALL) }
    var showFabMenu by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }
    var showOcrScanner by remember { mutableStateOf(false) }
    var pendingOfxImport by remember { mutableStateOf<PendingOfxImport?>(null) }
    var pendingCsvImport by remember { mutableStateOf<PendingCsvImport?>(null) }
    val allAccounts by appState.allAccounts.collectAsState(initial = emptyList())

    val ofxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val preview = appState.previewOfxFromUri(uri)
                if (preview == null) {
                    appState.showMessage("Não foi possível ler o arquivo OFX.")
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
                val preview = appState.previewCsvFromUri(uri)
                if (preview == null) {
                    appState.showMessage("Não foi possível ler o arquivo CSV.")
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
            scope.launch { appState.importReceiptFromUri(uri) }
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
            !isReady || profile == null -> {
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
                    onUnlockClick = {
                        promptBiometric(activity) {
                            isLocked = false
                            lastBackgroundMs = 0L
                        }
                    },
                )
            }

            profile!!.onboardingCompletedAt == null -> {
                OnboardingScreen(
                    profile = profile!!,
                    onComplete = { choice, bio ->
                        scope.launch { appState.completeOnboarding(choice, bio) }
                    },
                    onRestoreBackup = {
                        scope.launch {
                            openBackup = true
                            currentTab = CidoTab.COFRE
                            appState.completeOnboarding(appearance, false)
                        }
                    },
                )
            }

            else -> {
                val shortcutAction by pendingShortcutAction.collectAsState()
                LaunchedEffect(shortcutAction) {
                    when (shortcutAction) {
                        "br.com.cido.OPEN_OCR" -> {
                            showOcrScanner = true
                            onConsumeShortcutAction()
                        }
                        "br.com.cido.OPEN_MANUAL" -> {
                            showManualDialog = true
                            onConsumeShortcutAction()
                        }
                        "br.com.cido.BACKUP" -> {
                            openBackup = true
                            currentTab = CidoTab.COFRE
                            onConsumeShortcutAction()
                        }
                    }
                }
                CidoMainScaffold(
                    appState = appState,
                    activeProfile = profile!!,
                    yearMonth = yearMonth,
                    snackbarHostState = snackbarHostState,
                    currentTab = currentTab,
                    openBackup = openBackup,
                    consumeBackup = { openBackup = false },
                    assistantResetSignal = assistantResetSignal,
                    onSelectTab = { currentTab = it },
                    extratoFilter = extratoFilter,
                    onSelectExtratoFilter = { extratoFilter = it },
                    showFabMenu = showFabMenu,
                    onShowFabMenuChange = { showFabMenu = it },
                    showManualDialog = showManualDialog,
                    onShowManualDialogChange = { showManualDialog = it },
                    showOcrScanner = showOcrScanner,
                    onShowOcrScannerChange = { showOcrScanner = it },
                    onLaunchOfx = { ofxLauncher.launch(arrayOf("*/*")) },
                    onLaunchCsv = { csvLauncher.launch(arrayOf("text/*", "*/*")) },
                    onLaunchReceipt = { receiptLauncher.launch(arrayOf("application/pdf", "image/*")) },
                )

                pendingOfxImport?.let { preview ->
                    OfxImportReviewDialog(
                        preview = preview,
                        activeAccounts = allAccounts.filterNot { it.isArchived },
                        onDismiss = { pendingOfxImport = null },
                        onConfirm = { accountId ->
                            pendingOfxImport = null
                            scope.launch { appState.commitOfxImport(preview, accountId) }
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
                            scope.launch { appState.commitCsvImport(preview, mapping, fallbackAccountId) }
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CidoMainScaffold(
    appState: CidoAppState,
    activeProfile: LocalProfileEntity,
    yearMonth: String,
    snackbarHostState: SnackbarHostState,
    currentTab: CidoTab,
    openBackup: Boolean,
    consumeBackup: () -> Unit,
    assistantResetSignal: Int = 0,
    onSelectTab: (CidoTab) -> Unit,
    extratoFilter: ExtratoFilter,
    onSelectExtratoFilter: (ExtratoFilter) -> Unit,
    showFabMenu: Boolean,
    onShowFabMenuChange: (Boolean) -> Unit,
    showManualDialog: Boolean,
    onShowManualDialogChange: (Boolean) -> Unit,
    showOcrScanner: Boolean,
    onShowOcrScannerChange: (Boolean) -> Unit,
    onLaunchOfx: () -> Unit,
    onLaunchCsv: () -> Unit,
    onLaunchReceipt: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val allAccounts by appState.allAccounts.collectAsState(initial = emptyList())
    val installmentPlans by appState.installmentPlans.collectAsState(initial = emptyList())
    val installmentEntries by appState.installmentEntries.collectAsState(initial = emptyList())
    val recurringBills by appState.recurringBills.collectAsState(initial = emptyList())
    val recurringOccurrences by appState.recurringOccurrences.collectAsState(initial = emptyList())
    var importsOnly by remember { mutableStateOf(false) }
    var showInstallmentDialog by remember { mutableStateOf(false) }
    var showRecurringDialog by remember { mutableStateOf(false) }
    var editingRecurringBill by remember { mutableStateOf<RecurringBillEntity?>(null) }

    LaunchedEffect(yearMonth, recurringBills.size) {
        appState.ensureRecurringOccurrencesForMonth(yearMonth)
    }
    val categories by appState.categories.collectAsState(initial = emptyList())
    val monthWindowTransactions by remember(appState, yearMonth) {
        appState.observeMonthWindowTransactions(yearMonth)
    }.collectAsState(initial = emptyList())
    val sixMonthTransactions by remember(appState, yearMonth) {
        appState.observeSixMonthChartTransactions(yearMonth)
    }.collectAsState(initial = emptyList())
    val budgets by appState.budgets.collectAsState(initial = emptyList())
    val goals by appState.goals.collectAsState(initial = emptyList())
    val openDuplicates by appState.openDuplicates.collectAsState(initial = emptyList())
    val openShoppingSession by appState.openShoppingSession.collectAsState(initial = null)
    val openShoppingItems by appState.openShoppingItems.collectAsState(initial = emptyList())

    var market by rememberSaveable { mutableStateOf(false) }
    var review by remember { mutableStateOf(false) }
    var receipt by remember { mutableStateOf(false) }
    var prices by remember { mutableStateOf<MarketSubTab?>(null) }
    GuidedStart(appState, activeProfile.seenTutorialsJson, !showOcrScanner && !openBackup,
        { market = false; onSelectTab(CidoTab.RESUMO) }) {
        if (market && !showOcrScanner) {
            MarketScreen(appState, activeProfile, categories,
                review = review, consumeReview = { review = false },
                back = { review = false; market = false },
                scan = { receipt = it; onShowOcrScannerChange(true) },
                compare = { prices = it; market = false; onSelectTab(CidoTab.CONSULTOR) })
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
                        val tour = br.com.cido.ui.cofre.LocalTour.current
                        NavigationBarItem(
                            modifier = Modifier.guideTarget(tab.label).testTag("tab-${tab.label}"),
                            selected = currentTab == tab,
                            onClick = { tour.advance(tab.label); prices = null; onSelectTab(tab) },
                            icon = { Icon(icon, contentDescription = tab.label) },
                            label = {
                                val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                                Text(tab.label, maxLines = 1, style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = MaterialTheme.typography.labelMedium.fontSize / maxOf(1f, scale / 1.15f)))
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
                            onScan = { market = true },
                            onImport = { importsOnly = true },
                            onReview = {
                                onSelectExtratoFilter(ExtratoFilter.REVIEW)
                                onSelectTab(CidoTab.EXTRATO)
                            },
                            appState = appState,
                            yearMonth = yearMonth,
                            hideBalances = activeProfile.hideBalancesDefault,
                            flagSecureEnabled = activeProfile.flagSecureEnabled,
                            categories = categories,
                            transactions = monthWindowTransactions,
                            budgets = budgets,
                            goals = goals,
                            accounts = allAccounts,
                            installmentPlans = installmentPlans,
                            installmentEntries = installmentEntries,
                            recurringBills = recurringBills,
                            recurringOccurrences = recurringOccurrences,
                            onNewInstallment = { showInstallmentDialog = true },
                            onMarkInvoicePaid = { accId, txId ->
                                scope.launch { appState.markInvoicePaid(accId, yearMonth, txId) }
                            },
                            onReconcileInstallment = { entryId, txId ->
                                scope.launch { appState.reconcileInstallment(entryId, txId) }
                            },
                            onEditFutureInstallments = { planId, cents ->
                                scope.launch { appState.updateFutureInstallments(planId, cents) }
                            },
                            onCancelFutureInstallments = { planId ->
                                scope.launch { appState.cancelFutureInstallments(planId) }
                            },
                            onNewRecurringBill = {
                                editingRecurringBill = null
                                showRecurringDialog = true
                            },
                            onEditRecurringBill = { bill ->
                                editingRecurringBill = bill
                                showRecurringDialog = true
                            },
                            onTogglePauseRecurringBill = { bill ->
                                val next = if (bill.status == RecurrenceSeriesStatus.PAUSED.name) {
                                    RecurrenceSeriesStatus.ACTIVE
                                } else {
                                    RecurrenceSeriesStatus.PAUSED
                                }
                                scope.launch { appState.setRecurringBillStatus(bill.id, next) }
                            },
                            onEndRecurringBill = { bill ->
                                scope.launch { appState.setRecurringBillStatus(bill.id, RecurrenceSeriesStatus.ENDED) }
                            },
                            onPayRecurringOccurrence = { occId, txId ->
                                scope.launch { appState.markRecurringOccurrencePaid(occId, txId) }
                            },
                            openDuplicatesCount = openDuplicates.size,
                            openShoppingSession = openShoppingSession,
                            openShoppingItems = openShoppingItems,
                            onContinueShoppingList = { market = true },
                            onReviewShoppingList = { review = true; market = true },
                            onPreviousMonth = appState::selectPreviousMonth,
                            onNextMonth = appState::selectNextMonth,
                            onToggleHideBalances = { scope.launch { appState.toggleHideBalances() } },
                            onOpenDuplicates = {
                                onSelectExtratoFilter(ExtratoFilter.DUPLICATES)
                                onSelectTab(CidoTab.EXTRATO)
                            },
                            onSaveBudget = { catId, limit ->
                                scope.launch { appState.saveBudget(catId, yearMonth, limit) }
                            },
                            onDeleteBudget = { budgetId ->
                                scope.launch { appState.deleteBudget(budgetId) }
                            },
                            onCreateGoal = { name, target ->
                                scope.launch { appState.createGoal(name, target) }
                            },
                            onUpdateGoal = { goal, name, target ->
                                scope.launch { appState.updateGoal(goal, name, target) }
                            },
                            onDeleteGoal = { goalId ->
                                scope.launch { appState.deleteGoal(goalId) }
                            },
                            onContributeGoal = { goal, add ->
                                scope.launch { appState.contributeToGoal(goal, add) }
                            },
                        )

                        CidoTab.EXTRATO -> ExtratoScreen(
                            onAdd = { onShowFabMenuChange(true) },
                            onScan = { onShowOcrScannerChange(true) },
                            appState = appState,
                            yearMonth = yearMonth,
                            hideBalances = activeProfile.hideBalancesDefault,
                            accounts = allAccounts,
                            categories = categories,
                            openDuplicates = openDuplicates,
                            openShoppingSession = openShoppingSession,
                            openShoppingItems = openShoppingItems,
                            onContinueShoppingList = { market = true },
                            onReviewShoppingList = { review = true; market = true },
                            selectedFilter = extratoFilter,
                            onSelectFilter = onSelectExtratoFilter,
                            onMergeDuplicate = { id -> scope.launch { appState.mergeDuplicate(id) } },
                            onResolveDuplicate = { id, res -> scope.launch { appState.resolveDuplicate(id, res) } },
                            onUpdateTransaction = { tx, cents, dir, occurredMs, cp, cat, sub, notes, saveRule, accId, taxKind, taxId, beneficiary ->
                                scope.launch {
                                    appState.updateTransaction(
                                        tx, cents, dir, occurredMs, cp, cat, sub, notes, saveRule, accId,
                                        taxKind, taxId, beneficiary,
                                    )
                                }
                            },
                            onDeleteTransaction = { txId ->
                                scope.launch { appState.deleteTransaction(txId) }
                            },
                        )

                        CidoTab.CONSULTOR -> ConsultorScreen(
                            initialMarket = prices,
                            transactions = sixMonthTransactions,
                            appState = appState,
                            yearMonth = yearMonth,
                            hideBalances = activeProfile.hideBalancesDefault,
                            defaultPriceWindow = PriceComparisonWindow.fromStored(activeProfile.priceComparisonWindow),
                            accounts = allAccounts,
                            categories = categories,
                            goals = goals,
                            pendingRecurringCents = recurringOccurrences
                                .filter { it.yearMonth == yearMonth && it.status == "PENDING" && it.reconciledTransactionId == null }
                                .sumOf { it.expectedAmountCents },
                            pendingInstallmentsCents = installmentEntries
                                .filter { it.invoiceYearMonth == yearMonth && it.status == "OPEN" && it.reconciledTransactionId == null }
                                .sumOf { it.amountCents },
                            openDuplicatesCount = openDuplicates.size,
                            refreshKey = sixMonthTransactions.size + budgets.size,
                            assistantResetSignal = assistantResetSignal,
                        )

                        CidoTab.COFRE -> CofreScreen(
                            openBackup = openBackup, consumeBackup = consumeBackup,
                            appState = appState,
                            profile = activeProfile,
                        )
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
            appState = appState,
            categories = categories,
            ocrPreference = ocrPref,
            defaultPriceWindow = PriceComparisonWindow.fromStored(activeProfile.priceComparisonWindow),
            hideBalances = activeProfile.hideBalancesDefault,
            initialReceipt = receipt,
            onCart = { receipt = false; market = true; onShowOcrScannerChange(false) },
            onDismiss = { receipt = false; onShowOcrScannerChange(false) },
        )
    }

    if (importsOnly) {
        ModalBottomSheet(onDismissRequest = { importsOnly = false }) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text("Importar", style = CidoTextStyles.headline)
                listOf("Extrato OFX" to onLaunchOfx, "Planilha CSV" to onLaunchCsv,
                    "Comprovante em PDF ou foto" to onLaunchReceipt).forEach { (label, open) ->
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
                        onShowOcrScannerChange(true)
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

    if (showManualDialog) {
        ManualTransactionDialog(
            accounts = allAccounts,
            categories = categories,
            onDismiss = { onShowManualDialogChange(false) },
            onSave = { cents, dir, cp, catId, notes, occurredAtMs, accountId, taxKind, taxId, beneficiary ->
                onShowManualDialogChange(false)
                scope.launch {
                    appState.recordManualTransaction(
                        cents, dir, cp, catId, null, notes, occurredAtMs, accountId,
                        taxKind, taxId, beneficiary,
                    )
                }
            },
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
                        appState.createInstallmentPlan(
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
                        appState.showMessage(err.message ?: "Não foi possível salvar o parcelamento.")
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
                        appState.saveRecurringBill(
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
                        appState.showMessage(err.message ?: "Não foi possível salvar a conta fixa.")
                    }
                }
            },
        )
    }
}

@Composable
private fun BiometricLockScreen(onUnlockClick: () -> Unit) {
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
                shape = CidoShapes.control,
                modifier = Modifier
                    .padding(top = CidoSpacing.lg)
                    .heightIn(min = CidoSpacing.minTouchTarget),
            ) { Text("Desbloquear") }
        }
    }
}

private fun promptBiometric(
    activity: FragmentActivity,
    onAuthenticated: () -> Unit,
) {
    val manager = BiometricManager.from(activity)
    val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL
    if (manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
        onAuthenticated()
        return
    }
    val executor = ContextCompat.getMainExecutor(activity)
    val prompt = BiometricPrompt(
        activity,
        executor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onAuthenticated()
            }
        },
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Desbloquear Cido")
        .setSubtitle("Confirme sua identidade para acessar seus dados locais.")
        .setAllowedAuthenticators(authenticators)
        .build()
    prompt.authenticate(info)
}
