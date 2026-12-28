package br.com.cido.core.domain.model

import br.com.cido.core.domain.json.CidoJson
import kotlinx.serialization.encodeToString

enum class SurfaceAtmosphere(val label: String, val dark: Boolean) {
    EDITORIAL_LIGHT("Claro", false), WARM_PAPER("Papel quente", false),
    SLATE_DARK("Ardósia", true), PURE_AMOLED("Preto AMOLED", true),
}

enum class CardVisualStyle(val label: String) {
    SOFT_ELEVATED("Sombra suave"), CRISP_BORDER("Contorno"), MINIMAL_FLAT("Plano"),
}

enum class UiDensity(val label: String) { COMFORTABLE("Confortável"), COMPACT("Compacta") }
enum class AppIconVariant(val label: String) {
    SLATE_INDIGO("Índigo"), EMERALD("Esmeralda"), MONOCHROME_DARK("Grafite"),
    WARM_AMBER("Âmbar"), PLUM("Ameixa"),
}

enum class ExperienceMode(val label: String) { ESSENTIAL("Essencial"), COMPLETE("Completo") }
enum class DashboardBlock(val label: String) {
    KPIS("Indicadores"), INVOICES("Faturas e parcelas"), RECURRING("Contas fixas"),
    BUDGETS("Orçamentos"), GOALS("Metas"),
}

data class BlockSetting(val block: DashboardBlock, val visible: Boolean = true)

// Persist a JSON array of stable names. A leading minus hides a block without losing its position.
data class DashboardLayoutConfig(val items: List<BlockSetting> = defaults) {
    fun toJson(): String = CidoJson.encodeToString(
        items.map { (if (it.visible) "" else "-") + it.block.name },
    )

    companion object {
        private val defaults = DashboardBlock.entries.map { BlockSetting(it) }
        fun parse(json: String?): DashboardLayoutConfig {
            if (json.isNullOrBlank() || json.length > 1024) return DashboardLayoutConfig()
            val encoded = runCatching { CidoJson.decodeFromString<List<String>>(json) }.getOrNull()
                ?: return DashboardLayoutConfig()
            val settings = linkedMapOf<DashboardBlock, BlockSetting>()
            for (rawEntry in encoded) {
                val visible = !rawEntry.startsWith("-")
                val name = if (visible) rawEntry else rawEntry.drop(1)
                val block = DashboardBlock.entries.find { it.name == name } ?: continue
                if (block !in settings) settings[block] = BlockSetting(block, visible)
            }
            return DashboardLayoutConfig(settings.values + defaults.filter { it.block !in settings })
        }
    }
}
