package br.com.cido.ui.consultor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.cido.core.designsystem.components.CidoSurfaceCard
import br.com.cido.core.designsystem.components.MoneyText
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.assistant.AssistantReply
import br.com.cido.core.domain.normalize.PtBrNormalizer

data class AssistantChatMessage(
    val id: String,
    val fromUser: Boolean,
    val text: String,
    val title: String? = null,
    val headlineCents: Long? = null,
    val suggestions: List<String> = emptyList(),
    val footer: String? = null,
)

@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.assistantChatItems(
    messages: List<AssistantChatMessage>,
    inputText: String,
    onInputTextChange: (String) -> Unit,
    onSend: (String) -> Unit,
    onClearChat: () -> Unit,
    hideBalances: Boolean,
    voiceControls: (@Composable () -> Unit)? = null,
    extraFooterCard: (@Composable () -> Unit)? = null,
    onSpeakMessage: ((String) -> Unit)? = null,
) {
    item {
        CidoSurfaceCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Conversa local", style = CidoTextStyles.title, color = CidoTheme.neutrals.textPrimary)
                if (messages.isNotEmpty()) {
                    TextButton(onClick = onClearChat) { Text("Limpar") }
                }
            }
            Text(
                "Pergunte em português sobre saldo, categorias, estabelecimentos, limites, metas ou IRPF. Cálculos feitos localmente em centavos.",
                style = CidoTextStyles.label,
                color = CidoTheme.neutrals.textSecondary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
            ) {
                listOf(
                    "Qual meu saldo do mês?",
                    "Qual meu saldo livre?",
                    "Maiores gastos",
                    "Como estão meus limites?",
                    "E no mês passado?",
                ).forEach { prompt ->
                    FilterChip(
                        selected = false,
                        onClick = { onSend(prompt) },
                        label = { Text(prompt) },
                    )
                }
            }
        }
    }

    if (extraFooterCard != null) {
        item { extraFooterCard() }
    }

    items(messages, key = { it.id }) { msg ->
        ChatBubbleItem(
            message = msg,
            hideBalances = hideBalances,
            onSuggestionClick = onSend,
            onSpeak = onSpeakMessage,
        )
    }

    item {
        CidoSurfaceCard {
            OutlinedTextField(
                value = inputText,
                onValueChange = onInputTextChange,
                label = { Text("Pergunte ao Cido") },
                placeholder = { Text("Ex.: Quanto gastei em alimentação?") },
                singleLine = false,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (voiceControls != null) {
                    voiceControls()
                }
                Button(
                    enabled = inputText.isNotBlank(),
                    onClick = { onSend(inputText.trim()) },
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Enviar") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatBubbleItem(
    message: AssistantChatMessage,
    hideBalances: Boolean,
    onSuggestionClick: (String) -> Unit,
    onSpeak: ((String) -> Unit)?,
) {
    val neutrals = CidoTheme.neutrals
    val bgColor = if (message.fromUser) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        neutrals.bgSurface
    }
    val textColor = if (message.fromUser) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        neutrals.textPrimary
    }
    val displayedText = if (hideBalances && !message.fromUser) {
        PtBrNormalizer.maskMonetaryAmountsInText(message.text)
    } else {
        message.text
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        modifier = Modifier
            .fillMaxWidth()
            .background(neutrals.bgCanvas),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CidoSpacing.md),
            verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
        ) {
            message.title?.let { title ->
                Text(title, style = CidoTextStyles.title, color = textColor)
            }
            message.headlineCents?.let { cents ->
                MoneyText(cents, hideBalances, style = CidoTextStyles.moneyHero, color = textColor)
            }
            Text(displayedText, style = CidoTextStyles.body, color = textColor)
            if (message.suggestions.isNotEmpty() && !message.fromUser) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    message.suggestions.forEach { option ->
                        FilterChip(
                            selected = false,
                            onClick = { onSuggestionClick(option) },
                            label = { Text(option) },
                        )
                    }
                }
            }
            if (!message.fromUser && (message.footer != null || onSpeak != null)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        message.footer ?: AssistantReply.DEFAULT_FOOTER,
                        style = CidoTextStyles.label,
                        color = neutrals.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    if (onSpeak != null) {
                        TextButton(onClick = {
                            val spokenBase = listOfNotNull(message.title, message.headlineCents?.let {
                                PtBrNormalizer.formatMoneyCents(it)
                            }, message.text).joinToString(". ")
                            onSpeak(spokenBase)
                        }) { Text("Ouvir") }
                    }
                }
            }
        }
    }
}
