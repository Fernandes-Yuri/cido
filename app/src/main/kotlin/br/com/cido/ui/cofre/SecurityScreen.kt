package br.com.cido.ui.cofre

import android.os.Build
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import br.com.cido.BuildConfig
import br.com.cido.security.LocalSensitiveActionAuthenticator
import br.com.cido.assistant.ByokKeyStore
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.designsystem.components.CidoBrandMark
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.model.OcrPricePreference
import br.com.cido.core.domain.price.PriceComparisonWindow
import br.com.cido.ui.state.CofreViewModel
import kotlinx.coroutines.launch
import br.com.cido.core.designsystem.components.CidoSurfaceCard

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun SecurityScreen(viewModel: CofreViewModel, profile: LocalProfileEntity, back: () -> Unit) {
    val context = LocalContext.current
    val authenticator = LocalSensitiveActionAuthenticator.current
    val scope = rememberCoroutineScope()
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    var showTestingHelp by rememberSaveable { mutableStateOf(false) }
    var showPrivacySheet by remember { mutableStateOf(false) }
    var byokEnabled by remember { mutableStateOf(ByokKeyStore.isEnabled(context)) }
    var byokConsented by remember { mutableStateOf(ByokKeyStore.hasConsent(context)) }
    var byokHasKey by remember { mutableStateOf(ByokKeyStore.hasKey(context)) }
    var byokKeyInput by remember { mutableStateOf("") }
    val currentOcrPref = remember(profile.ocrPricePreference) {
        runCatching { OcrPricePreference.valueOf(profile.ocrPricePreference) }.getOrDefault(OcrPricePreference.ASK)
    }
    val currentPriceWindow = remember(profile.priceComparisonWindow) {
        PriceComparisonWindow.fromStored(profile.priceComparisonWindow)
    }

    LazyColumn(
        modifier = Modifier
            .testTag("security-list")
            .fillMaxSize()
            .background(neutrals.bgCanvas),
        contentPadding = PaddingValues(CidoSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(CidoSpacing.md),
    ) {
        item { VaultHeading("Segurança, OCR e privacidade", back) }
        item {
            SettingsToggleCard(
                title = "Proteção de tela",
                subtitle = "Bloqueia capturas de tela e oculta no seletor de apps.",
                checked = profile.flagSecureEnabled,
                onCheckedChange = { enabled ->
                    if (!enabled && profile.biometricLockEnabled) {
                        authenticator.authenticate("Alterar proteção de tela") {
                            viewModel.updateProfile { it.copy(flagSecureEnabled = false) }
                        }
                    } else {
                        scope.launch { viewModel.updateProfile { it.copy(flagSecureEnabled = enabled) } }
                    }
                },
            )
        }

        item {
            SettingsToggleCard(
                title = "Bloqueio biométrico",
                subtitle = "Requer biometria ou bloqueio do aparelho após ${profile.biometricGraceSeconds}s em segundo plano.",
                checked = profile.biometricLockEnabled,
                onCheckedChange = { enabled ->
                    authenticator.authenticate(if (enabled) "Ativar bloqueio do Cido" else "Desativar bloqueio do Cido") {
                        viewModel.updateProfile { it.copy(biometricLockEnabled = enabled) }
                    }
                },
            )
        }

        if (profile.biometricLockEnabled) {
            item {
                Text("Bloquear ao voltar", style = CidoTextStyles.title)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 30, 60, 300).forEach { seconds ->
                        FilterChip(
                            selected = profile.biometricGraceSeconds == seconds,
                            onClick = {
                                authenticator.authenticate("Alterar prazo do bloqueio") {
                                    viewModel.updateProfile { it.copy(biometricGraceSeconds = seconds) }
                                }
                            },
                            label = { Text(if (seconds == 0) "Sempre" else "$seconds s") },
                        )
                    }
                }
            }
        }
        item {
            CidoSurfaceCard {
                Column(
                    modifier = Modifier.fillMaxWidth(),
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
                                    scope.launch { viewModel.updateProfile { it.copy(ocrPricePreference = pref.name) } }
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }
        }

        item {
            CidoSurfaceCard {
                Column(
                    modifier = Modifier.fillMaxWidth(),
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
                                        viewModel.updateProfile { it.copy(priceComparisonWindow = window.name) }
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
            CidoSurfaceCard {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                ) {
                    Text("Assistente & IA opcional (BYOK)", style = CidoTextStyles.title, color = neutrals.textPrimary)
                    Text(
                        "O Cido funciona 100% offline. Se quiser usar sua própria chave Gemini, ela fica protegida no Android Keystore fora do backup .vault e só envia resumos agregados após seu consentimento.",
                        style = CidoTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Ativar IA opcional", style = CidoTextStyles.body, color = neutrals.textPrimary)
                            Text(
                                if (byokHasKey) "Chave salva localmente no Keystore." else "Nenhuma chave configurada.",
                                style = CidoTextStyles.label,
                                color = neutrals.textSecondary,
                            )
                        }
                        Switch(
                            checked = byokEnabled,
                            onCheckedChange = { enabled ->
                                byokEnabled = enabled
                                if (!enabled) byokConsented = false
                                ByokKeyStore.setFlags(context, enabled = byokEnabled, consented = byokConsented)
                            },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Consentimento de envio", style = CidoTextStyles.body, color = neutrals.textPrimary)
                            Text(
                                "Autorizo enviar apenas totais e categorias agregadas quando eu perguntar.",
                                style = CidoTextStyles.label,
                                color = neutrals.textSecondary,
                            )
                        }
                        Switch(
                            checked = byokConsented,
                            enabled = byokEnabled,
                            onCheckedChange = { consented ->
                                byokConsented = consented
                                ByokKeyStore.setFlags(context, enabled = byokEnabled, consented = byokConsented)
                            },
                        )
                    }
                    OutlinedTextField(
                        value = byokKeyInput,
                        onValueChange = { byokKeyInput = it },
                        label = { Text("Chave de API Gemini (opcional)") },
                        placeholder = { Text(if (byokHasKey) "•••••••••• (já salva)" else "Cole sua chave") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                    ) {
                        Button(
                            enabled = byokKeyInput.trim().length >= 10,
                            onClick = {
                                runCatching {
                                    ByokKeyStore.saveKey(context, byokKeyInput)
                                    byokKeyInput = ""
                                    byokHasKey = true
                                    viewModel.showMessage("Chave salva com segurança no Android Keystore (fora do .vault).")
                                }.onFailure { err ->
                                    viewModel.showMessage(err.message ?: "Não foi possível salvar a chave.")
                                }
                            },
                            shape = CidoShapes.control,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = CidoSpacing.minTouchTarget),
                        ) { Text("Salvar chave") }
                        if (byokHasKey) {
                            OutlinedButton(
                                onClick = {
                                    ByokKeyStore.deleteKey(context)
                                    byokHasKey = false
                                    byokEnabled = false
                                    byokConsented = false
                                    byokKeyInput = ""
                                    viewModel.showMessage("Chave e consentimento BYOK removidos.")
                                },
                                shape = CidoShapes.control,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = CidoSpacing.minTouchTarget),
                            ) { Text("Remover") }
                        }
                    }
                }
            }
        }

        item {
            CidoSurfaceCard {
                Column(
                    modifier = Modifier.fillMaxWidth(),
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
                                "Licença Apache-2.0 · Dados locais e serviços opcionais",
                                style = CidoTextStyles.label,
                                color = neutrals.textSecondary,
                            )
                            Text(
                                "Base offline de EANs: Open Food/Beauty/Products Facts (ODbL 1.0)",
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
                    ) { Text("Privacidade e permissões") }
                    OutlinedButton(onClick = { showTestingHelp = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Ajuda para testar e relatar problemas")
                    }

                }
            }
        }
    }

    if (showTestingHelp) {
        AlertDialog(
            onDismissRequest = { showTestingHelp = false },
            title = { Text("Ajuda para testar") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                    Text("Cido ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) • Android API ${android.os.Build.VERSION.SDK_INT}")
                    Text("Versões em teste podem apresentar falhas. Mantenha uma cópia .vault e guarde a senha-mestre fora do celular.")
                    Text("Para mudar do teste interno para o aberto, aguarde o link confirmado e use a mesma conta Google. Saia do interno e então entre no aberto. Mantenha o app instalado e espere a atualização da Play.")
                    Text("Não desinstale, não limpe o armazenamento nem tente instalar uma versão anterior para mudar de teste ou corrigir uma falha: seus dados são locais.")
                    Text("Os relatos no GitHub são públicos. Descreva passos com dados fictícios; não envie extratos, .vault, senhas, chaves, notificações reais ou capturas com dados pessoais.")
                    Text("Se a Play oferecer feedback privado para desenvolvedores, você também pode usar essa opção na página do app. Nenhum relatório é enviado automaticamente.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val uri = android.net.Uri.parse("https://github.com/Fernandes-Yuri/cido/issues/new")
                        .buildUpon().appendQueryParameter("template", "bug_report.yml")
                        .appendQueryParameter("version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                        .appendQueryParameter("android", "API ${android.os.Build.VERSION.SDK_INT}").build()
                    try { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }
                    catch (_: android.content.ActivityNotFoundException) { viewModel.showMessage("Abra github.com/Fernandes-Yuri/cido/issues no navegador para relatar o problema.") }
                }) { Text("Abrir formulário público") }
            },
            dismissButton = { TextButton(onClick = { showTestingHelp = false }) { Text("Fechar") } },
        )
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
                    "Seu banco financeiro fica protegido no aparelho. O Cido não tem backend financeiro próprio nem anúncios. Drive e Gemini são opcionais; os SDKs Google declaram diagnósticos técnicos.",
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
                    "• Microfone (opcional): usado apenas ao tocar em Ditar no Mercado ou Falar no Consultor para ditado local do Android, sem gravar nem enviar áudio.",
                    style = CidoTextStyles.body,
                    color = neutrals.textSecondary,
                )
                Text(
                    "• Rede: Drive recebe backups cifrados; Gemini recebe resumos numéricos autorizados e sua chave para autenticar a chamada. O ML Kit declara métricas de uso/desempenho e informações técnicas do app/aparelho. A política detalha cada serviço.",
                    style = CidoTextStyles.body,
                    color = neutrals.textSecondary,
                )
                Text(
                    "• Widget na tela inicial (opcional): respeita ocultação de valores e bloqueio biométrico.",
                    style = CidoTextStyles.body,
                    color = neutrals.textSecondary,
                )
                Text(
                    "• Biometria/PIN: confirmação nativa para acesso e ações sensíveis. A conveniência de backup manual guarda a senha cifrada neste aparelho; o agendamento tem autorização separada. Guarde a senha fora do celular para restaurar em outro.",
                    style = CidoTextStyles.body,
                    color = neutrals.textSecondary,
                )
                Text(
                    "Backup automático do Android desativado (allowBackup=\"false\"). Limpar o armazenamento ou desinstalar apaga os dados locais. Faça e confira um backup antes; não use essas ações para mudar de faixa de teste.",
                    style = CidoTextStyles.label,
                    color = neutrals.textSecondary,
                )
                Text("Diagnóstico local e rascunhos", style = CidoTextStyles.title, color = neutrals.textPrimary)
                Text("O diagnóstico bancário é cifrado e mínimo por padrão; detalhes exigem autorização por 15 minutos. Rascunhos do novo lançamento são cifrados fora do backup e removidos ao reabrir após sete dias. Nenhum desses registros é enviado automaticamente.", style = CidoTextStyles.label)
                Text("ML Kit: imagens e textos são reconhecidos no aparelho. O fornecedor declara métricas técnicas e identificadores por instalação para diagnóstico e análise de uso. Consulte developers.google.com/ml-kit/android-data-disclosure.", style = CidoTextStyles.label)
                Text("Dados abertos offline", style = CidoTextStyles.title, color = neutrals.textPrimary)
                Text(
                    "O índice local somente-leitura de códigos de barras brasileiros (br_ean_seed.bin) é derivado de Open Food Facts, Open Beauty Facts e Open Products Facts sob a licença ODbL 1.0 (https://opendatacommons.org/licenses/odbl/1-0/) e consultado 100% no aparelho, sem rede. Consulte THIRD_PARTY_LICENSES.txt no repositório para detalhes.",
                    style = CidoTextStyles.label,
                    color = neutrals.textSecondary,
                )
                Text(
                    "Privacidade: https://cido.web.app/privacidade\nTermos: https://cido.web.app/termos",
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
