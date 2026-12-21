package br.com.jotta.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * 4dp base spacing grid and touch-target minimums for the "Cofre Silencioso" design system.
 */
object JotaSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val minTouchTarget = 48.dp
}

/**
 * Flat tonal surface geometry (`1dp` hairline borders, subtle corner radii).
 */
object JotaShapes {
    val card = RoundedCornerShape(12.dp)
    val sheet = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    val dialog = RoundedCornerShape(16.dp)
    val control = RoundedCornerShape(8.dp)
    val pill = RoundedCornerShape(999.dp)

    val materialShapes = Shapes(
        small = control,
        medium = card,
        large = dialog,
    )
}
