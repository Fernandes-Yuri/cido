package br.com.jotta.core.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.jotta.core.designsystem.theme.JotaShapes
import br.com.jotta.core.designsystem.theme.JotaSpacing
import br.com.jotta.core.designsystem.theme.JotaTextStyles
import br.com.jotta.core.designsystem.theme.JotaTheme
import br.com.jotta.core.domain.model.ExactMoneyMath
import br.com.jotta.core.domain.model.OcrPriceCandidate
import br.com.jotta.core.domain.model.PriceKind
import br.com.jotta.core.domain.model.RuleSource
import br.com.jotta.core.domain.normalize.PtBrNormalizer

/**
 * Tabular monetary display with built-in masking and accessible content description.
 */
@Composable
fun MoneyText(
    amountCents: Long,
    masked: Boolean,
    modifier: Modifier = Modifier,
    style: TextStyle = JotaTextStyles.moneyRow,
    signPrefix: String = "",
    color: Color = MaterialTheme.colorScheme.onSurface,
    includeSymbol: Boolean = true,
) {
    val formatted = if (masked) {
        PtBrNormalizer.formatMoneyCents(amountCents, includeSymbol = includeSymbol, masked = true)
    } else {
        "$signPrefix${PtBrNormalizer.formatMoneyCents(amountCents, includeSymbol = includeSymbol, masked = false)}"
    }
    val accessibilityLabel = if (masked) {
        "Valor oculto"
    } else {
        "Valor $formatted"
    }

    Text(
        text = formatted,
        style = style.copy(fontFeatureSettings = "tnum"),
        color = color,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.semantics { contentDescription = accessibilityLabel },
    )
}

/**
 * Monthly category budget progress bar with protected semantic thresholds (80% warning, 100% alert).
 */
@Composable
fun BudgetProgressBar(
    categoryName: String,
    spentCents: Long,
    limitCents: Long,
    modifier: Modifier = Modifier,
    warnPercent: Int = 80,
    alertPercent: Int = 100,
    masked: Boolean = false,
) {
    val semantics = JotaTheme.semantics
    val neutrals = JotaTheme.neutrals
    val usagePercent = if (limitCents <= 0L) 0 else ((spentCents * 100L) / limitCents).toInt()
    val progressFraction = (usagePercent / 100f).coerceIn(0f, 1f)
    val barColor = when {
        usagePercent >= alertPercent -> semantics.expense
        usagePercent >= warnPercent -> semantics.warning
        else -> MaterialTheme.colorScheme.primary
    }
    val statusSuffix = when {
        usagePercent >= alertPercent -> " • limite atingido"
        usagePercent >= warnPercent -> " • atenção"
        else -> ""
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = categoryName,
                style = JotaTextStyles.body,
                color = neutrals.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "$usagePercent%$statusSuffix",
                style = JotaTextStyles.label.copy(fontFeatureSettings = "tnum"),
                color = if (usagePercent >= warnPercent) barColor else neutrals.textSecondary,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(JotaShapes.pill)
                .background(neutrals.bgSurfaceMuted),
        ) {
            if (progressFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progressFraction)
                        .height(8.dp)
                        .clip(JotaShapes.pill)
                        .background(barColor),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            MoneyText(
                amountCents = spentCents,
                masked = masked,
                style = JotaTextStyles.label,
                color = neutrals.textSecondary,
            )
            MoneyText(
                amountCents = limitCents,
                masked = masked,
                style = JotaTextStyles.label,
                color = neutrals.textSecondary,
            )
        }
    }
}

/**
 * Compact badge identifying the provenance of a classification rule.
 */
@Composable
fun RuleBadge(
    source: RuleSource,
    label: String,
    modifier: Modifier = Modifier,
) {
    val semantics = JotaTheme.semantics
    val (bgColor, fgColor) = when (source) {
        RuleSource.MANUAL_OVERRIDE, RuleSource.USER -> semantics.neutralInfoContainer to semantics.neutralInfo
        RuleSource.LEARNED -> semantics.incomeContainer to semantics.income
        RuleSource.SYSTEM -> JotaTheme.neutrals.bgSurfaceMuted to JotaTheme.neutrals.textSecondary
        RuleSource.FALLBACK -> semantics.warningContainer to semantics.warning
    }
    Surface(
        shape = JotaShapes.pill,
        color = bgColor,
        modifier = modifier,
    ) {
        Text(
            text = label,
            style = JotaTextStyles.label,
            color = fgColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = JotaSpacing.sm, vertical = JotaSpacing.xs),
        )
    }
}

/**
 * Selectable chip for OCR multi-price shelf labels (`REGULAR`, `CLUB`, `WHOLESALE`, `PER_KG`, `STRIKETHROUGH_OLD`).
 */
@Composable
fun PriceCandidateChip(
    candidate: OcrPriceCandidate,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantics = JotaTheme.semantics
    val neutrals = JotaTheme.neutrals
    val label = when (candidate.priceKind) {
        PriceKind.REGULAR -> "Regular"
        PriceKind.CLUB -> "Clube/App"
        PriceKind.WHOLESALE -> {
            val minUnits = (candidate.minQuantityMilli / ExactMoneyMath.MILLI_SCALE).coerceAtLeast(2L)
            "Atacado ≥$minUnits"
        }
        PriceKind.PER_KG -> "/kg"
        PriceKind.STRIKETHROUGH_OLD -> "De (antigo)"
    }
    val isOld = candidate.priceKind == PriceKind.STRIKETHROUGH_OLD
    val bgColor = when {
        selected -> MaterialTheme.colorScheme.primary
        candidate.priceKind == PriceKind.CLUB -> semantics.incomeContainer
        candidate.priceKind == PriceKind.WHOLESALE -> semantics.neutralInfoContainer
        else -> neutrals.bgSurface
    }
    val fgColor = when {
        selected -> MaterialTheme.colorScheme.onPrimary
        isOld -> neutrals.textDisabled
        else -> neutrals.textPrimary
    }
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else neutrals.borderHairline
    val formattedPrice = PtBrNormalizer.formatMoneyCents(candidate.priceCents)

    Surface(
        shape = JotaShapes.control,
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .heightIn(min = JotaSpacing.minTouchTarget)
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = "$label $formattedPrice" + if (selected) ", selecionado" else ""
            },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = JotaSpacing.md, vertical = JotaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = JotaTextStyles.label,
                color = if (selected) fgColor else neutrals.textSecondary,
                maxLines = 1,
            )
            Text(
                text = formattedPrice,
                style = JotaTextStyles.moneyRow.copy(
                    textDecoration = if (isOld) TextDecoration.LineThrough else TextDecoration.None,
                ),
                color = fgColor,
                maxLines = 1,
            )
        }
    }
}

/**
 * Large touch-target quantity/weight stepper backed by exact integer [ExactMoneyMath.lineTotalCents].
 */
@Composable
fun QuantityStepper(
    quantityMilli: Long,
    unitPriceCents: Long,
    onQuantityChange: (Long) -> Unit,
    modifier: Modifier = Modifier,
    stepMilli: Long = ExactMoneyMath.MILLI_SCALE,
    unitLabel: String = "un",
) {
    val neutrals = JotaTheme.neutrals
    val lineTotal = ExactMoneyMath.lineTotalCents(unitPriceCents, quantityMilli)
    val quantityDisplay = if (stepMilli == ExactMoneyMath.MILLI_SCALE) {
        "${quantityMilli / ExactMoneyMath.MILLI_SCALE} $unitLabel"
    } else {
        val whole = quantityMilli / ExactMoneyMath.MILLI_SCALE
        val frac = (quantityMilli % ExactMoneyMath.MILLI_SCALE).toString().padStart(3, '0')
        "$whole,$frac $unitLabel"
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = {
                    val next = (quantityMilli - stepMilli).coerceAtLeast(stepMilli)
                    onQuantityChange(next)
                },
                enabled = quantityMilli > stepMilli,
                shape = JotaShapes.control,
                modifier = Modifier
                    .heightIn(min = JotaSpacing.minTouchTarget)
                    .widthIn(min = JotaSpacing.minTouchTarget)
                    .semantics { contentDescription = "Diminuir quantidade" },
            ) {
                Text(text = "−", style = JotaTextStyles.title)
            }
            Text(
                text = quantityDisplay,
                style = JotaTextStyles.title.copy(fontFeatureSettings = "tnum"),
                color = neutrals.textPrimary,
                maxLines = 1,
                softWrap = false,
            )
            OutlinedButton(
                onClick = { onQuantityChange(quantityMilli + stepMilli) },
                shape = JotaShapes.control,
                modifier = Modifier
                    .heightIn(min = JotaSpacing.minTouchTarget)
                    .widthIn(min = JotaSpacing.minTouchTarget)
                    .semantics { contentDescription = "Aumentar quantidade" },
            ) {
                Text(text = "+", style = JotaTextStyles.title)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Total do item",
                style = JotaTextStyles.label,
                color = neutrals.textSecondary,
                maxLines = 1,
                softWrap = false,
            )
            MoneyText(
                amountCents = lineTotal,
                masked = false,
                style = JotaTextStyles.moneyRow,
                color = neutrals.textPrimary,
            )
        }
    }
}

/**
 * Side-by-side comparison card for resolving probable duplicate transactions without data loss.
 */
@Composable
fun DuplicateComparisonCard(
    primaryTitle: String,
    primarySubtitle: String,
    candidateTitle: String,
    candidateSubtitle: String,
    amountCents: Long,
    scoreMilli: Int,
    masked: Boolean,
    onMergeKeepPrimary: () -> Unit,
    onKeepBoth: () -> Unit,
    onIgnore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantics = JotaTheme.semantics
    val neutrals = JotaTheme.neutrals
    val scorePercent = (scoreMilli / 10).coerceIn(0, 100)

    Surface(
        shape = JotaShapes.card,
        color = neutrals.bgSurface,
        border = BorderStroke(1.dp, semantics.warning),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(JotaSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(JotaSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = JotaShapes.pill,
                    color = semantics.warningContainer,
                ) {
                    Text(
                        text = "Similaridade $scorePercent%",
                        style = JotaTextStyles.label.copy(fontFeatureSettings = "tnum"),
                        color = semantics.warning,
                        modifier = Modifier.padding(horizontal = JotaSpacing.sm, vertical = JotaSpacing.xs),
                    )
                }
                MoneyText(
                    amountCents = amountCents,
                    masked = masked,
                    style = JotaTextStyles.moneyRow,
                    color = neutrals.textPrimary,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs)) {
                Text(text = "1. $primaryTitle", style = JotaTextStyles.body, color = neutrals.textPrimary)
                Text(text = primarySubtitle, style = JotaTextStyles.label, color = neutrals.textSecondary)
            }
            Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs)) {
                Text(text = "2. $candidateTitle", style = JotaTextStyles.body, color = neutrals.textPrimary)
                Text(text = candidateSubtitle, style = JotaTextStyles.label, color = neutrals.textSecondary)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                Button(
                    onClick = onMergeKeepPrimary,
                    shape = JotaShapes.control,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.heightIn(min = JotaSpacing.minTouchTarget),
                ) {
                    Text(text = "Mesclar")
                }
                OutlinedButton(
                    onClick = onKeepBoth,
                    shape = JotaShapes.control,
                    modifier = Modifier.heightIn(min = JotaSpacing.minTouchTarget),
                ) {
                    Text(text = "Manter ambas")
                }
                TextButton(
                    onClick = onIgnore,
                    modifier = Modifier.heightIn(min = JotaSpacing.minTouchTarget),
                ) {
                    Text(text = "Ignorar")
                }
            }
        }
    }
}

/**
 * Sovereignty status summary card for the Cofre screen. Displays metadata in JetBrains Mono.
 */
@Composable
fun VaultStatusCard(
    lastBackupLabel: String?,
    sha256Hex: String?,
    schemaVersion: Int,
    modifier: Modifier = Modifier,
    sqlCipherActive: Boolean = true,
) {
    val semantics = JotaTheme.semantics
    val neutrals = JotaTheme.neutrals

    Surface(
        shape = JotaShapes.card,
        color = neutrals.bgSurface,
        border = BorderStroke(1.dp, neutrals.borderHairline),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(JotaSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Cofre Local Criptografado",
                    style = JotaTextStyles.title,
                    color = neutrals.textPrimary,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = JotaSpacing.sm),
                )
                Surface(
                    shape = JotaShapes.pill,
                    color = if (sqlCipherActive) semantics.incomeContainer else semantics.warningContainer,
                ) {
                    Text(
                        text = if (sqlCipherActive) "SQLCipher ativo" else "Verificar",
                        style = JotaTextStyles.label,
                        color = if (sqlCipherActive) semantics.income else semantics.warning,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = JotaSpacing.sm, vertical = JotaSpacing.xs),
                    )
                }
            }
            Text(
                text = lastBackupLabel ?: "Nenhum backup .vault registrado ainda.",
                style = JotaTextStyles.body,
                color = neutrals.textSecondary,
            )
            Text(
                text = "Base local criptografada · formato v$schemaVersion",
                style = JotaTextStyles.monoMeta,
                color = neutrals.textSecondary,
            )
            if (!sha256Hex.isNullOrBlank()) {
                Text(
                    text = "sha256: ${sha256Hex.take(16)}…${sha256Hex.takeLast(8)}",
                    style = JotaTextStyles.monoMeta,
                    color = neutrals.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
