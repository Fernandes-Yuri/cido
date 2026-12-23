package br.com.cido.ui.onboarding

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import br.com.cido.core.designsystem.components.CidoBrandMark
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.designsystem.theme.CidoThemeTokens
import br.com.cido.core.domain.model.ThemeMode
import br.com.cido.core.domain.model.ThemePreset

@Composable
fun OnboardingScreen(
    selectedPreset: ThemePreset,
    selectedMode: ThemeMode,
    dynamicColorEnabled: Boolean,
    onPreviewThemeChange: (ThemePreset, ThemeMode, Boolean) -> Unit,
    onComplete: (ThemePreset, ThemeMode, Boolean, Boolean) -> Unit,
    onRestoreBackup: () -> Unit = {},
) {
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    var biometricEnabled by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(neutrals.bgCanvas)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(CidoSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(CidoSpacing.lg),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CidoBrandMark(size = 36.dp)
                Text(
                    text = "Cido",
                    style = CidoTextStyles.headline,
                    color = neutrals.textPrimary,
                )
            }
            TextButton(
                onClick = {
                    onComplete(
                        CidoThemeTokens.defaultPreset,
                        ThemeMode.SYSTEM,
                        false,
                        false,
                    )
                },
                modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
            ) {
                Text("Pular")
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
            PrincipleCard("100% local", "Seus dados ficam apenas neste aparelho, criptografados.", semantics.neutralInfoContainer, semantics.neutralInfo)
            PrincipleCard("Sem servidor", "Nenhuma conta, rastreador ou envio automático para a nuvem.", semantics.incomeContainer, semantics.income)
            PrincipleCard("Gratuito", "Sem anúncios, assinaturas ou funcionalidades travadas.", semantics.neutralInfoContainer, semantics.neutralInfo)
        }

        Surface(
            shape = CidoShapes.card,
            color = neutrals.bgSurface,
            border = BorderStroke(1.dp, neutrals.borderHairline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(CidoSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.md),
            ) {
                Text(text = "Aparência", style = CidoTextStyles.title, color = neutrals.textPrimary)
                Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                    CidoThemeTokens.presets.forEach { spec ->
                        val isSelected = spec.preset == selectedPreset
                        Surface(
                            shape = CidoShapes.control,
                            color = if (isSelected) neutrals.bgSurfaceMuted else neutrals.bgSurface,
                            border = BorderStroke(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else neutrals.borderHairline,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = CidoSpacing.minTouchTarget)
                                .clickable {
                                    onPreviewThemeChange(spec.preset, selectedMode, dynamicColorEnabled)
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = CidoSpacing.md, vertical = CidoSpacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.md),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(Color(spec.primaryLight)),
                                )
                                Text(
                                    text = spec.labelPtBr,
                                    style = CidoTextStyles.body,
                                    color = neutrals.textPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                if (spec.preset == CidoThemeTokens.defaultPreset) {
                                    Text(
                                        text = "Padrão",
                                        style = CidoTextStyles.label,
                                        color = neutrals.textSecondary,
                                    )
                                }
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                    listOf(
                        ThemeMode.LIGHT to "Claro",
                        ThemeMode.DARK to "Escuro",
                        ThemeMode.SYSTEM to "Sistema",
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = selectedMode == mode,
                            onClick = { onPreviewThemeChange(selectedPreset, mode, dynamicColorEnabled) },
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Cores dinâmicas", style = CidoTextStyles.body, color = neutrals.textPrimary)
                            Text("Semânticos financeiros permanecem protegidos.", style = CidoTextStyles.label, color = neutrals.textSecondary)
                        }
                        Switch(
                            checked = dynamicColorEnabled,
                            onCheckedChange = { onPreviewThemeChange(selectedPreset, selectedMode, it) },
                        )
                    }
                }
            }
        }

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
                    Text("Bloqueio biométrico", style = CidoTextStyles.title, color = neutrals.textPrimary)
                    Text(
                        "Opcional. Pede autenticação após 60s em segundo plano.",
                        style = CidoTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                }
                Switch(
                    checked = biometricEnabled,
                    onCheckedChange = { biometricEnabled = it },
                )
            }
        }

        Button(
            onClick = {
                onComplete(selectedPreset, selectedMode, dynamicColorEnabled, biometricEnabled)
            },
            shape = CidoShapes.control,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = CidoSpacing.minTouchTarget),
        ) {
            Text("Entrar no Cido")
        }
        OutlinedButton(
            onClick = onRestoreBackup,
            shape = CidoShapes.control,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = CidoSpacing.minTouchTarget),
        ) {
            Text("Já tenho backup (Restaurar no Cofre)")
        }
        Spacer(modifier = Modifier.height(CidoSpacing.md))
    }
}

@Composable
private fun PrincipleCard(
    title: String,
    subtitle: String,
    containerColor: Color,
    accentColor: Color,
) {
    Surface(
        shape = CidoShapes.card,
        color = containerColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(CidoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
        ) {
            Text(text = title, style = CidoTextStyles.title, color = accentColor)
            Text(text = subtitle, style = CidoTextStyles.body, color = CidoTheme.neutrals.textPrimary)
        }
    }
}
