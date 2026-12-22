package br.com.jotta.ui.onboarding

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
import br.com.jotta.core.designsystem.components.JotaBrandMark
import br.com.jotta.core.designsystem.theme.JotaShapes
import br.com.jotta.core.designsystem.theme.JotaSpacing
import br.com.jotta.core.designsystem.theme.JotaTextStyles
import br.com.jotta.core.designsystem.theme.JotaTheme
import br.com.jotta.core.designsystem.theme.JotaThemeTokens
import br.com.jotta.core.domain.model.ThemeMode
import br.com.jotta.core.domain.model.ThemePreset

@Composable
fun OnboardingScreen(
    selectedPreset: ThemePreset,
    selectedMode: ThemeMode,
    dynamicColorEnabled: Boolean,
    onPreviewThemeChange: (ThemePreset, ThemeMode, Boolean) -> Unit,
    onComplete: (ThemePreset, ThemeMode, Boolean, Boolean) -> Unit,
    onRestoreBackup: () -> Unit = {},
) {
    val neutrals = JotaTheme.neutrals
    val semantics = JotaTheme.semantics
    var biometricEnabled by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(neutrals.bgCanvas)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(JotaSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(JotaSpacing.lg),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                JotaBrandMark(size = 36.dp)
                Text(
                    text = "Jota",
                    style = JotaTextStyles.headline,
                    color = neutrals.textPrimary,
                )
            }
            TextButton(
                onClick = {
                    onComplete(
                        JotaThemeTokens.defaultPreset,
                        ThemeMode.SYSTEM,
                        false,
                        false,
                    )
                },
                modifier = Modifier.heightIn(min = JotaSpacing.minTouchTarget),
            ) {
                Text("Pular")
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
            PrincipleCard("100% local", "Seus dados ficam apenas neste aparelho, criptografados com SQLCipher.", semantics.neutralInfoContainer, semantics.neutralInfo)
            PrincipleCard("Sem servidor", "Nenhuma conta, rastreador ou envio automático para a nuvem.", semantics.incomeContainer, semantics.income)
            PrincipleCard("Gratuito", "Sem anúncios, assinaturas ou funcionalidades travadas.", semantics.neutralInfoContainer, semantics.neutralInfo)
        }

        Surface(
            shape = JotaShapes.card,
            color = neutrals.bgSurface,
            border = BorderStroke(1.dp, neutrals.borderHairline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(JotaSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.md),
            ) {
                Text(text = "Aparência", style = JotaTextStyles.title, color = neutrals.textPrimary)
                Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
                    JotaThemeTokens.presets.forEach { spec ->
                        val isSelected = spec.preset == selectedPreset
                        Surface(
                            shape = JotaShapes.control,
                            color = if (isSelected) neutrals.bgSurfaceMuted else neutrals.bgSurface,
                            border = BorderStroke(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else neutrals.borderHairline,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = JotaSpacing.minTouchTarget)
                                .clickable {
                                    onPreviewThemeChange(spec.preset, selectedMode, dynamicColorEnabled)
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = JotaSpacing.md, vertical = JotaSpacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(JotaSpacing.md),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(Color(spec.primaryLight)),
                                )
                                Text(
                                    text = spec.labelPtBr,
                                    style = JotaTextStyles.body,
                                    color = neutrals.textPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                if (spec.preset == JotaThemeTokens.defaultPreset) {
                                    Text(
                                        text = "Padrão",
                                        style = JotaTextStyles.label,
                                        color = neutrals.textSecondary,
                                    )
                                }
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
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
                            Text("Cores dinâmicas", style = JotaTextStyles.body, color = neutrals.textPrimary)
                            Text("Semânticos financeiros permanecem protegidos.", style = JotaTextStyles.label, color = neutrals.textSecondary)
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
                    Text("Bloqueio biométrico", style = JotaTextStyles.title, color = neutrals.textPrimary)
                    Text(
                        "Opcional. Pede autenticação após 60s em segundo plano.",
                        style = JotaTextStyles.label,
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
            shape = JotaShapes.control,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = JotaSpacing.minTouchTarget),
        ) {
            Text("Entrar no Jota")
        }
        OutlinedButton(
            onClick = onRestoreBackup,
            shape = JotaShapes.control,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = JotaSpacing.minTouchTarget),
        ) {
            Text("Já tenho backup (Restaurar no Cofre)")
        }
        Spacer(modifier = Modifier.height(JotaSpacing.md))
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
        shape = JotaShapes.card,
        color = containerColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(JotaSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
        ) {
            Text(text = title, style = JotaTextStyles.title, color = accentColor)
            Text(text = subtitle, style = JotaTextStyles.body, color = JotaTheme.neutrals.textPrimary)
        }
    }
}
