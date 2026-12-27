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

    val Summary = icon("Resumo", "M3 4H21V11H3ZM3 15H10V20H3ZM14 15H21V20H14Z")
    val Statement = icon("Extrato", "M5 3H19V21L15 19L12 21L9 19L5 21ZM9 8H15M9 12H13")
    val Advisor = icon("Consultor", "M3 14V20H21M7 15L12 10L16 13L21 7M7 2V8M4 5H10")
    val Vault = icon("Cofre", "M5 3H19Q21 3 21 5V19Q21 21 19 21H5Q3 21 3 19V5Q3 3 5 3ZM7 12A4 4 0 1 0 15 12A4 4 0 1 0 7 12M18 9V15M11 10V14")
    val Food = icon("Alimentação", "M4 3V8Q4 11 7 11Q10 11 10 8V3M7 3V21M19 3Q14 6 15 14H19M19 3V21")
    val Home = icon("Moradia", "M2 11L12 3L22 11M5 10V21H10V15H14V21H19V10")
    val Transport = icon("Transporte", "M3 17V12L6 5H18L21 12V17ZM3 12H21M6 17V20M18 17V20M6 14.5H8M16 14.5H18")
    val Health = icon("Saúde", "M12 21L4 13C-2 6 7 0 12 7C17 0 26 6 20 13ZM9 12H15M12 9V15")
    val Leisure = icon("Lazer", "M12 2L15 9L22 10L17 15L18 22L12 18L6 22L7 15L2 10L9 9Z")
    val Mic = icon("Ditar", "M9 6A3 3 0 0 1 15 6V12A3 3 0 0 1 9 12ZM5 11A7 7 0 0 0 19 11M12 18V21M9 21H15")
    val Shopping = icon("Compras", "M5 8H19L21 21H3ZM8 10V7A4 4 0 0 1 16 7V10")
    val Study = icon("Educação", "M2 8L12 3L22 8L12 13ZM6 11V17Q12 21 18 17V11M22 8V16")
    val Transfer = icon("Transferências", "M3 8H20L16 4M21 16H4L8 20")
    val Income = icon("Receitas", "M6 3V15M2 11L6 15L10 11M4 20H21V7H12M16 12H18")
    val Other = icon("Outros", "M4 12H6M11 12H13M18 12H20")

    val selectableCategoryKeys: List<Pair<String, String>> = listOf(
        "utensils" to "Alimentação",
        "home" to "Moradia",
        "car" to "Transporte",
        "heart" to "Saúde",
        "smile" to "Lazer",
        "bag" to "Compras",
        "book" to "Educação",
        "receipt" to "Serviços",
        "wallet" to "Receita",
        "arrow_left_right" to "Transferência",
        "dots" to "Outros",
    )

    fun byKey(iconKey: String, fallbackCategoryId: String = ""): ImageVector = when (iconKey) {
        "utensils", "shopping_cart", "delivery", "coffee" -> Food
        "home", "key", "building", "bolt", "wifi", "wrench" -> Home
        "car", "fuel", "taxi", "bus", "parking" -> Transport
        "heart", "pill", "stethoscope", "shield_heart" -> Health
        "smile", "repeat", "plane", "gamepad" -> Leisure
        "bag", "shirt", "cpu", "lamp" -> Shopping
        "book", "book_open", "graduation" -> Study
        "receipt", "bank", "smartphone", "shield", "landmark" -> Statement
        "wallet", "briefcase", "laptop", "trending_up", "percent", "rotate_ccw", "store", "gift" -> Income
        "arrow_left_right", "target", "sliders" -> Transfer
        "dots", "tag" -> Other
        else -> category(fallbackCategoryId)
    }

    fun category(id: String) = when (id) {
        "cat_alimentacao" -> Food
        "cat_moradia" -> Home
        "cat_transporte" -> Transport
        "cat_saude" -> Health
        "cat_lazer" -> Leisure
        "cat_compras" -> Shopping
        "cat_educacao" -> Study
        "cat_servicos" -> Statement
        "cat_renda_principal", "cat_renda_extra" -> Income
        "cat_transferencias" -> Transfer
        else -> Other
    }
}
