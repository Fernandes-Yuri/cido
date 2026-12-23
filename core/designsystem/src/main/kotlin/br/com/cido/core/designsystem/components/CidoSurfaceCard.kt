package br.com.cido.core.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.designsystem.theme.LocalCidoVisualStyle
import br.com.cido.core.domain.model.CardVisualStyle
import br.com.cido.core.domain.model.UiDensity

@Composable
fun CidoSurfaceCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val style = LocalCidoVisualStyle.current
    val compact = style.density == UiDensity.COMPACT
    val neutral = CidoTheme.neutrals
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(if (compact) 14.dp else 22.dp),
        color = lerp(neutral.bgSurface, style.accentTint, 0.48f),
        contentColor = neutral.textPrimary,
        border = if (style.cardStyle == CardVisualStyle.CRISP_BORDER) BorderStroke(1.dp, neutral.borderHairline) else null,
        shadowElevation = if (style.cardStyle == CardVisualStyle.SOFT_ELEVATED) 3.dp else 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(if (compact) 12.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
            content = content,
        )
    }
}
