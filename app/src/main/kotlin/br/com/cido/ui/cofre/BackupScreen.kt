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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import br.com.cido.security.LocalSensitiveActionAuthenticator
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
import br.com.cido.core.vault.provider.BackupRemoteRef
import br.com.cido.ui.state.CidoUiFormatters
import br.com.cido.ui.state.CofreViewModel
import br.com.cido.vault.DriveAuthOutcome
import br.com.cido.vault.GoogleDriveAuthHelper
import br.com.cido.core.designsystem.components.CidoSurfaceCard

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun BackupScreen(appState: CofreViewModel, back: () -> Unit) {
    val context = LocalContext.current
    val authenticator = LocalSensitiveActionAuthenticator.current
    val operations = appState.backupOperations
    val operation by operations.state.collectAsStateWithLifecycle()
    val isDriveBusy = operation.busyMessage != null
    val busyMessage = operation.busyMessage
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    val backupHistory by appState.backupHistory.collectAsStateWithLifecycle(initialValue = emptyList())
    val isDriveConnected by appState.isGoogleDriveConnected.collectAsStateWithLifecycle()
    val latestBackup = backupHistory.firstOrNull()


    var pendingExportUri by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRestoreUri by rememberSaveable { mutableStateOf<String?>(null) }
    var exportRequested by rememberSaveable { mutableStateOf(false) }
    var manualExportPassword by rememberSaveable { mutableStateOf(false) }
    var setupBiometric by rememberSaveable { mutableStateOf(false) }
    var choosingExportDocument by rememberSaveable { mutableStateOf(false) }
    var pendingDriveRestoreRef by remember { mutableStateOf<BackupRemoteRef?>(null) }
    fun cancelExport() {
        pendingExportUri?.let { operations.discardNewDocument(Uri.parse(it)) }
        pendingExportUri = null
        exportRequested = false
        manualExportPassword = false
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
    ) { uri ->
        choosingExportDocument = false
        pendingExportUri = uri?.toString()
        exportRequested = uri != null
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> pendingRestoreUri = uri?.toString() }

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
                        choosingExportDocument = true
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
            CidoSurfaceCard {
                Text("Biometria no backup manual", style = CidoTextStyles.title)
                Text(
                    if (operation.biometricEnabled) "Ativada neste aparelho. Cada exportação pede a biometria ou o PIN do celular."
                    else "Opcional: autorize a senha-mestre neste celular para exportar com biometria ou PIN.",
                )
                Text("A senha fica cifrada no aparelho. Guarde-a fora dele: outro celular e a reinstalação exigem a senha. O backup automático tem autorização separada.", style = CidoTextStyles.label)
                OutlinedButton(onClick = { setupBiometric = true }, enabled = !isDriveBusy) {
                    Text(if (operation.biometricEnabled) "Trocar senha autorizada" else "Configurar biometria")
                }
                if (operation.biometricEnabled) {
                    TextButton(onClick = {
                        authenticator.authenticate("Remover autorização de backup") { operations.disableBiometric() }
                    }, enabled = !isDriveBusy) { Text("Remover autorização deste aparelho") }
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
                                onClick = { pendingExportUri = null; exportRequested = true },
                                enabled = !isDriveBusy,
                                shape = CidoShapes.control,
                                modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
                            ) { Text("Enviar .vault", maxLines = 1) }

                            OutlinedButton(
                                onClick = {
                                    operations.listDrive()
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
    if (exportRequested && operation.biometricEnabled && !manualExportPassword) {
        AlertDialog(
            onDismissRequest = ::cancelExport,
            title = { Text("Autorizar backup") },
            text = { Text("Use a senha-mestre autorizada neste aparelho ou digite outra senha para esta cópia.") },
            confirmButton = {
                TextButton(onClick = {
                    val uri = pendingExportUri?.let(Uri::parse)
                    pendingExportUri = null
                    exportRequested = false
                    var started = false
                    authenticator.authenticate("Autorizar exportação do backup", onFinished = {
                        if (!started && uri != null) operations.discardNewDocument(uri)
                    }) {
                        started = true
                        operations.export(uri)
                    }
                }) { Text("Biometria ou PIN") }
            },
            dismissButton = {
                Column {
                    TextButton(onClick = { manualExportPassword = true }) { Text("Usar outra senha") }
                    TextButton(onClick = ::cancelExport) { Text("Cancelar") }
                }
            },
        )
    }

    if (exportRequested && (!operation.biometricEnabled || manualExportPassword)) {
        VaultPasswordDialog(
            title = "Senha-mestre para exportar .vault",
            confirmLabel = "Exportar",
            enforceMinimum = true,
            onDismiss = ::cancelExport,
            onConfirm = { password ->
                val uri = pendingExportUri?.let(Uri::parse)
                pendingExportUri = null
                exportRequested = false
                manualExportPassword = false
                operations.export(uri, password)
            },
        )
    }

    if (setupBiometric) {
        VaultPasswordDialog(
            title = "Autorizar senha neste aparelho",
            confirmLabel = "Autorizar com biometria/PIN",
            enforceMinimum = true,
            onDismiss = { setupBiometric = false },
            onConfirm = { password ->
                setupBiometric = false
                authenticator.authenticate("Autorizar senha do backup neste aparelho", onFinished = { password.fill('\u0000') }) {
                    operations.configureBiometric(password.copyOf())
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
                operations.prepare(Uri.parse(uri), null, password)
            },
        )
    }

    if (!isDriveBusy && !exportRequested && !setupBiometric && !choosingExportDocument) {
        operation.preview?.let { preview ->
            RestoreConfirmation(
                preview = preview,
                current = requireNotNull(operation.currentCounts),
                dismiss = operations::discardRestore,
                saveCurrent = {
                    choosingExportDocument = true
                    exportLauncher.launch(VaultCodec.suggestedVaultFileName(CidoDatabase.CURRENT_SCHEMA_VERSION))
                },
                confirm = {
                    authenticator.authenticate("Confirmar substituição dos dados") { operations.commitRestore() }
                },
            )
        }
    }

    operation.driveFiles?.let { refs ->
        DriveFilesDialog(refs, operations::dismissDriveFiles) {
            operations.dismissDriveFiles()
            pendingDriveRestoreRef = it
        }
    }
    pendingDriveRestoreRef?.let { ref ->
        VaultPasswordDialog(
            title = "Senha-mestre de ${ref.fileName}",
            confirmLabel = "Baixar e verificar",
            enforceMinimum = false,
            onDismiss = { pendingDriveRestoreRef = null },
            onConfirm = { password ->
                pendingDriveRestoreRef = null
                operations.prepare(null, ref, password)
            },
        )
    }
}
