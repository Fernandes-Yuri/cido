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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.designsystem.components.VaultStatusCard
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.model.BackupDestination
import br.com.cido.core.vault.format.VaultCodec
import br.com.cido.core.vault.manager.PreparedVaultRestore
import br.com.cido.core.vault.provider.BackupRemoteRef
import br.com.cido.ui.state.CidoUiFormatters
import br.com.cido.ui.state.CofreViewModel
import br.com.cido.vault.DriveAuthOutcome
import br.com.cido.vault.GoogleDriveAuthHelper
import kotlinx.coroutines.launch
import br.com.cido.core.designsystem.components.CidoSurfaceCard

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun BackupScreen(appState: CofreViewModel, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    val backupHistory by appState.backupHistory.collectAsStateWithLifecycle(initialValue = emptyList())
    val isDriveConnected by appState.isGoogleDriveConnected.collectAsStateWithLifecycle()
    val latestBackup = backupHistory.firstOrNull()


    var pendingExportUri by remember { mutableStateOf<Uri?>(null) }
    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var preparedRestore by remember { mutableStateOf<PreparedVaultRestore?>(null) }
    var preparedRestoreMeta by remember { mutableStateOf("backup-restaurado.vault" to BackupDestination.LOCAL_SAF) }
    var showDriveExportPassword by remember { mutableStateOf(false) }
    var driveBackupList by remember { mutableStateOf<List<BackupRemoteRef>?>(null) }
    var pendingDriveRestoreRef by remember { mutableStateOf<BackupRemoteRef?>(null) }
    var isDriveBusy by remember { mutableStateOf(false) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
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

    DisposableEffect(Unit) {
        onDispose { preparedRestore?.close() }
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(neutrals.bgCanvas),
        contentPadding = PaddingValues(CidoSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(CidoSpacing.md),
    ) {
        item { VaultHeading("Backup e Google Drive", back) }
        item {
            VaultStatusCard(
                lastBackupLabel = latestBackup?.let {
                    "Última operação (${it.operation}): ${CidoUiFormatters.formatShortDatePtBr(it.createdAt)} • ${it.fileName}"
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
        if (backupHistory.isNotEmpty()) {
            item { Text("Histórico recente", style = CidoTextStyles.title) }
            items(backupHistory, key = { it.id }) { entry ->
                CidoSurfaceCard {
                    val operation = if (entry.operation == "EXPORT") "Exportação" else "Restauração"
                    Text("$operation · ${CidoUiFormatters.formatShortDatePtBr(entry.createdAt)}")
                    Text(entry.fileName, style = CidoTextStyles.label, color = neutrals.textSecondary)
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
        RestoreConfirmation(prepared, dismiss = {
            prepared.close()
            preparedRestore = null
        }) {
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
        }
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
        DriveFilesDialog(refs, { driveBackupList = null }) { pendingDriveRestoreRef = it }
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

}
