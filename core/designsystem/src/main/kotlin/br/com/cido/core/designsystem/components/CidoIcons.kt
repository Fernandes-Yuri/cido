package br.com.cido.core.designsystem.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

object CidoIcons {
    private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(path).toNodes(),
            stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        ).build()

    val Add = icon("Lançar", "M5 12H19M12 5V19")
    val Scan = icon("Escanear", "M3 8V4H8M16 4H21V8M3 16V20H8M16 20H21V16M3 12H21")
    val Import = icon("Importar", "M12 3V15M7 10L12 15L17 10M4 15V20H20V15")
    val Cards = icon("Cartões", "M5 5H19Q21 5 21 7V17Q21 19 19 19H5Q3 19 3 17V7Q3 5 5 5ZM3 10H21M7 15H10")
    val Eye = icon("Mostrar", "M2 12Q12 -2 22 12Q12 26 2 12ZM9 12A3 3 0 1 0 15 12A3 3 0 1 0 9 12")
    val Hidden = icon("Ocultar", "M3 3L21 21M3 12Q4 9 6 8M10 6Q17 5 22 12L19 16M3 12Q8 20 15 18")
    val Secure = icon("Proteção", "M12 2L20 5V11Q20 18 12 22Q4 18 4 11V5ZM8 12L11 15L16 9")
    val Trend = icon("Evolução", "M3 18L10 11L14 15L21 6M15 6H21V12")
    val Bars = icon("Indicador", "M5 19V12M12 19V5M19 19V9")
}
