package br.com.jotta.ui.navigation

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import br.com.jotta.core.data.importing.CsvImportMapping
import br.com.jotta.core.data.local.entity.LocalProfileEntity
import br.com.jotta.core.data.local.entity.RecurringBillEntity
import br.com.jotta.core.domain.recurring.RecurrenceSeriesStatus
import br.com.jotta.ui.recorrencias.RecurringBillEditorDialog
import br.com.jotta.core.designsystem.components.JotaBrandMark
import br.com.jotta.core.designsystem.theme.JotaShapes
import br.com.jotta.core.designsystem.theme.JotaSpacing
import br.com.jotta.core.designsystem.theme.JotaTextStyles
import br.com.jotta.core.designsystem.theme.JotaTheme
import br.com.jotta.core.designsystem.theme.JotaThemeTokens
import br.com.jotta.core.domain.model.OcrPricePreference
import br.com.jotta.core.domain.model.ThemeMode
import br.com.jotta.core.domain.model.ThemePreset
import br.com.jotta.core.domain.price.PriceComparisonWindow
import br.com.jotta.di.AppContainer
import br.com.jotta.ui.cartoes.InstallmentPurchaseDialog
import br.com.jotta.ui.cofre.CofreScreen
import br.com.jotta.ui.consultor.ConsultorScreen
import br.com.jotta.ui.contas.CsvImportReviewDialog
import br.com.jotta.ui.contas.OfxImportReviewDialog
import br.com.jotta.ui.extrato.ExtratoFilter
import br.com.jotta.ui.extrato.ExtratoScreen
import br.com.jotta.ui.extrato.ManualTransactionDialog
import br.com.jotta.ui.ocr.OcrScannerScreen
import br.com.jotta.ui.onboarding.OnboardingScreen
import br.com.jotta.ui.resumo.ResumoScreen
import br.com.jotta.ui.state.JotaAppState
import br.com.jotta.ui.state.PendingCsvImport
import br.com.jotta.ui.state.PendingOfxImport
import kotlinx.coroutines.launch

enum class JotaTab(val label: String) {
    RESUMO("Resumo"),
    EXTRATO("Extrato"),
    CONSULTOR("Consultor"),
    COFRE("Cofre"),
}

@Composable
fun JotaAppRoot(
    container: AppContainer,
    activity: FragmentActivity,
    onFlagSecureChanged: (Boolean) -> Unit,
) {
    val appState = remember(container) { JotaAppState(container) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(appState) {
        appState.initialize()
    }

    val isReady by appState.isReady.collectAsState()
    val profile by appState.profile.collectAsState(initial = null)
    val yearMonth by appState.selectedYearMonth.collectAsState()
    val statusMessage by appState.statusMessage.collectAsState()

    var previewPreset by remember { mutableStateOf(JotaThemeTokens.defaultPreset) }
    var previewMode by remember { mutableStateOf(ThemeMode.SYSTEM) }
    var previewDynamic by remember { mutableStateOf(false) }

    val activePreset = if (profile?.onboardingCompletedAt != null) {
        runCatching { ThemePreset.valueOf(profile!!.themePreset) }.getOrDefault(JotaThemeTokens.defaultPreset)
    } else {
        previewPreset
    }
    val activeMode = if (profile?.onboardingCompletedAt != null) {
        runCatching { ThemeMode.valueOf(profile!!.themeMode) }.getOrDefault(ThemeMode.SYSTEM)
    } else {
        previewMode
    }
    val activeDynamic = if (profile?.onboardingCompletedAt != null) {
        profile!!.dynamicColorEnabled
    } else {
        previewDynamic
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
    val biometricEnabled = profile?.biometricLockEnabled == true
    val graceSeconds = profile?.biometricGraceSeconds ?: container.defaultBiometricGraceSeconds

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

    var currentTab by remember { mutableStateOf(if (activity.intent.action == "br.com.jotta.BACKUP") JotaTab.COFRE else JotaTab.RESUMO) }
    var extratoFilter by remember { mutableStateOf(ExtratoFilter.ALL) }
    var showFabMenu by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }
    var showOcrScanner by remember { mutableStateOf(false) }
    var openScannerInCart by remember { mutableStateOf(false) }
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

    JotaTheme(
        preset = activePreset,
        mode = activeMode,
        dynamicColorEnabled = activeDynamic,
    ) {
        when {
            !isReady || profile == null -> {
                Surface(
                    color = JotaTheme.neutrals.bgCanvas,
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
                    selectedPreset = previewPreset,
                    selectedMode = previewMode,
                    dynamicColorEnabled = previewDynamic,
                    onPreviewThemeChange = { p, m, d ->
                        previewPreset = p
                        previewMode = m
                        previewDynamic = d
                    },
                    onComplete = { p, m, d, bio ->
                        scope.launch {
                            appState.completeOnboarding(p, m, d, bio)
                        }
                    },
                    onRestoreBackup = {
                        scope.launch {
                            currentTab = JotaTab.COFRE
                            appState.completeOnboarding(previewPreset, previewMode, previewDynamic, false)
                        }
                    },
                )
            }

            else -> {
                JotaMainScaffold(
                    appState = appState,
                    activeProfile = profile!!,
                    yearMonth = yearMonth,
                    snackbarHostState = snackbarHostState,
                    currentTab = currentTab,
                    onSelectTab = { currentTab = it },
                    extratoFilter = extratoFilter,
                    onSelectExtratoFilter = { extratoFilter = it },
                    showFabMenu = showFabMenu,
                    onShowFabMenuChange = { showFabMenu = it },
                    showManualDialog = showManualDialog,
                    onShowManualDialogChange = { showManualDialog = it },
                    showOcrScanner = showOcrScanner,
                    onShowOcrScannerChange = { show ->
                        if (!show) openScannerInCart = false
                        showOcrScanner = show
                    },
                    openScannerInCart = openScannerInCart,
                    onOpenScannerInCart = {
                        openScannerInCart = true
                        showOcrScanner = true
                    },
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
private fun JotaMainScaffold(
    appState: JotaAppState,
    activeProfile: LocalProfileEntity,
    yearMonth: String,
    snackbarHostState: SnackbarHostState,
    currentTab: JotaTab,
    onSelectTab: (JotaTab) -> Unit,
    extratoFilter: ExtratoFilter,
    onSelectExtratoFilter: (ExtratoFilter) -> Unit,
    showFabMenu: Boolean,
    onShowFabMenuChange: (Boolean) -> Unit,
    showManualDialog: Boolean,
    onShowManualDialogChange: (Boolean) -> Unit,
    showOcrScanner: Boolean,
    onShowOcrScannerChange: (Boolean) -> Unit,
    openScannerInCart: Boolean,
    onOpenScannerInCart: () -> Unit,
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
    var showInstallmentDialog by remember { mutableStateOf(false) }
    var showRecurringDialog by remember { mutableStateOf(false) }
    var editingRecurringBill by remember { mutableStateOf<RecurringBillEntity?>(null) }

    LaunchedEffect(yearMonth, recurringBills.size) {
        appState.ensureRecurringOccurrencesForMonth(yearMonth)
    }
    val categories by appState.categories.collectAsState(initial = emptyList())
    val transactions by appState.transactions.collectAsState(initial = emptyList())
    val budgets by appState.budgets.collectAsState(initial = emptyList())
    val goals by appState.goals.collectAsState(initial = emptyList())
    val openDuplicates by appState.openDuplicates.collectAsState(initial = emptyList())
    val openShoppingSession by appState.openShoppingSession.collectAsState(initial = null)
    val openShoppingItems by appState.openShoppingItems.collectAsState(initial = emptyList())

    Scaffold(
        containerColor = JotaTheme.neutrals.bgCanvas,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (currentTab == JotaTab.RESUMO || currentTab == JotaTab.EXTRATO) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                ) {
                    SmallFloatingActionButton(
                        onClick = { onShowFabMenuChange(true) },
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Mais opções de lançamento")
                    }
                    FloatingActionButton(
                        onClick = { onShowOcrScannerChange(true) },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Icon(Icons.Filled.ShoppingCart, contentDescription = "Escanear etiqueta (OCR)")
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar(
                containerColor = JotaTheme.neutrals.bgSurface,
                contentColor = JotaTheme.neutrals.textPrimary,
            ) {
                JotaTab.entries.forEach { tab ->
                    val icon = when (tab) {
                        JotaTab.RESUMO -> Icons.Filled.Home
                        JotaTab.EXTRATO -> Icons.AutoMirrored.Filled.List
                        JotaTab.CONSULTOR -> Icons.Filled.Info
                        JotaTab.COFRE -> Icons.Filled.Lock
                    }
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { onSelectTab(tab) },
                        icon = { Icon(icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (currentTab) {
                JotaTab.RESUMO -> ResumoScreen(
                    appState = appState,
                    yearMonth = yearMonth,
                    hideBalances = activeProfile.hideBalancesDefault,
                    flagSecureEnabled = activeProfile.flagSecureEnabled,
                    categories = categories,
                    transactions = transactions,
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
                    onContinueShoppingList = { onShowOcrScannerChange(true) },
                    onReviewShoppingList = onOpenScannerInCart,
                    onPreviousMonth = appState::selectPreviousMonth,
                    onNextMonth = appState::selectNextMonth,
                    onToggleHideBalances = { scope.launch { appState.toggleHideBalances() } },
                    onOpenDuplicates = {
                        onSelectExtratoFilter(ExtratoFilter.DUPLICATES)
                        onSelectTab(JotaTab.EXTRATO)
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

                JotaTab.EXTRATO -> ExtratoScreen(
                    appState = appState,
                    hideBalances = activeProfile.hideBalancesDefault,
                    accounts = allAccounts,
                    categories = categories,
                    transactions = transactions,
                    openDuplicates = openDuplicates,
                    openShoppingSession = openShoppingSession,
                    openShoppingItems = openShoppingItems,
                    onContinueShoppingList = { onShowOcrScannerChange(true) },
                    onReviewShoppingList = onOpenScannerInCart,
                    selectedFilter = extratoFilter,
                    onSelectFilter = onSelectExtratoFilter,
                    onMergeDuplicate = { id -> scope.launch { appState.mergeDuplicate(id) } },
                    onResolveDuplicate = { id, res -> scope.launch { appState.resolveDuplicate(id, res) } },
                    onUpdateTransaction = { tx, cents, dir, occurredMs, cp, cat, sub, notes, saveRule, accId ->
                        scope.launch {
                            appState.updateTransaction(tx, cents, dir, occurredMs, cp, cat, sub, notes, saveRule, accId)
                        }
                    },
                    onDeleteTransaction = { txId ->
                        scope.launch { appState.deleteTransaction(txId) }
                    },
                )

                JotaTab.CONSULTOR -> ConsultorScreen(
                    transactions = transactions,
                    appState = appState,
                    yearMonth = yearMonth,
                    hideBalances = activeProfile.hideBalancesDefault,
                    defaultPriceWindow = PriceComparisonWindow.fromStored(activeProfile.priceComparisonWindow),
                    categories = categories,
                    openDuplicatesCount = openDuplicates.size,
                    refreshKey = transactions.size + budgets.size,
                )

                JotaTab.COFRE -> CofreScreen(
                    appState = appState,
                    profile = activeProfile,
                )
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
            initialOpenCart = openScannerInCart,
            onDismiss = { onShowOcrScannerChange(false) },
        )
    }

    if (showFabMenu) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { onShowFabMenuChange(false) },
            sheetState = sheetState,
            containerColor = JotaTheme.neutrals.bgSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = JotaSpacing.lg)
                    .padding(bottom = JotaSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                Text(
                    text = "Adicionar ao Jota",
                    style = JotaTextStyles.title,
                    color = JotaTheme.neutrals.textPrimary,
                    modifier = Modifier.padding(bottom = JotaSpacing.xs),
                )
                Button(
                    onClick = {
                        onShowFabMenuChange(false)
                        onShowOcrScannerChange(true)
                    },
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Escanear etiqueta (OCR)", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        onShowFabMenuChange(false)
                        onShowManualDialogChange(true)
                    },
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Lançamento manual", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        onShowFabMenuChange(false)
                        showInstallmentDialog = true
                    },
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Compra parcelada", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        onShowFabMenuChange(false)
                        editingRecurringBill = null
                        showRecurringDialog = true
                    },
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Conta fixa", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        onShowFabMenuChange(false)
                        onLaunchOfx()
                    },
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Importar extrato .OFX", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        onShowFabMenuChange(false)
                        onLaunchCsv()
                    },
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Importar extrato .CSV (;)", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        onShowFabMenuChange(false)
                        onLaunchReceipt()
                    },
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Importar comprovante (.PDF / foto)", maxLines = 1) }
                TextButton(
                    onClick = { onShowFabMenuChange(false) },
                    modifier = Modifier
                        .align(Alignment.End)
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Fechar") }
            }
        }
    }

    if (showManualDialog) {
        ManualTransactionDialog(
            accounts = allAccounts,
            categories = categories,
            onDismiss = { onShowManualDialogChange(false) },
            onSave = { cents, dir, cp, catId, notes, occurredAtMs, accountId ->
                onShowManualDialogChange(false)
                scope.launch {
                    appState.recordManualTransaction(cents, dir, cp, catId, null, notes, occurredAtMs, accountId)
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
        color = JotaTheme.neutrals.bgCanvas,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(JotaSpacing.xl),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            JotaBrandMark(size = 56.dp)
            Text(
                text = "Jota bloqueado",
                style = JotaTextStyles.headline,
                color = JotaTheme.neutrals.textPrimary,
                modifier = Modifier.padding(top = JotaSpacing.md),
            )
            Button(
                onClick = onUnlockClick,
                shape = JotaShapes.control,
                modifier = Modifier
                    .padding(top = JotaSpacing.lg)
                    .heightIn(min = JotaSpacing.minTouchTarget),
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
        .setTitle("Desbloquear Jota")
        .setSubtitle("Confirme sua identidade para acessar seus dados locais.")
        .setAllowedAuthenticators(authenticators)
        .build()
    prompt.authenticate(info)
}
