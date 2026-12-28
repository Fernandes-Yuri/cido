package br.com.cido.ui.cofre

import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.vault.format.VaultPasswordPolicy
import br.com.cido.ui.state.CofreViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.cido.vault.AutoSchedule
import br.com.cido.vault.Frequency
import br.com.cido.vault.Schedule
import kotlinx.coroutines.launch

@Composable
internal fun VaultPasswordDialog(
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
                        "Guarde a senha-mestre fora deste celular. A autorização biométrica ou automática é opcional e mantém uma cópia cifrada somente neste aparelho. Sem a senha, não há recuperação em outro celular.",
                        style = CidoTextStyles.label,
                        color = CidoTheme.semantics.warning,
                    )
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Senha-mestre") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (enforceMinimum) {
                    OutlinedTextField(
                        value = confirmText,
                        onValueChange = { confirmText = it },
                        label = { Text("Confirmar senha") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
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

@Composable
internal fun CofreHelp(label: String, details: String) {
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Column {
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "$label ▴" else "$label ▾")
        }
        if (expanded) Text(details, style = CidoTextStyles.body, color = CidoTheme.neutrals.textSecondary)
    }
}

@Composable
internal fun AutoBackupSettings(viewModel: CofreViewModel, connected: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backupStatus by remember(context) { AutoSchedule.observeStatus(context) }
        .collectAsStateWithLifecycle(initialValue = AutoSchedule.status(context))
    var active by remember { mutableStateOf(AutoSchedule.read(context)) }
    var plan by remember { mutableStateOf(active) }
    var askPassword by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) viewModel.showMessage("Sem avisos. Confira o resultado no Cofre.")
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
                if (next.frequency != Frequency.OFF && android.os.Build.VERSION.SDK_INT >= 33) {
                    notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }
            } catch (_: Exception) {
                active = AutoSchedule.read(context)
                viewModel.showMessage("Não foi possível salvar. Confira o agendamento e tente novamente.")
            } finally {
                password?.fill('\u0000')
                saving = false
            }
        }
    }

    Column(Modifier.padding(CidoSpacing.md), verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
        Text("Backup automático · ${active.frequency.label}", style = CidoTextStyles.title)
        backupStatus?.let { Text(it, style = CidoTextStyles.label) }
        if (active.frequency != Frequency.OFF) {
            TextButton(enabled = !saving, onClick = {
                AutoSchedule.retryNow(context)
                viewModel.showMessage("Nova tentativa agendada para os destinos pendentes.")
            }) { Text("Tentar destinos pendentes") }
        }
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
                Text("Drive somente com Wi-Fi", Modifier.weight(1f))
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
