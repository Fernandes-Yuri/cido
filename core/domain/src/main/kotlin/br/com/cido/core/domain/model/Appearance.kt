package br.com.cido.core.domain.model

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
    fun toJson() = items.joinToString(",", "[", "]") {
        "\"" + (if (it.visible) "" else "-") + it.block.name + "\""
    }

    companion object {
        private val defaults = DashboardBlock.entries.map { BlockSetting(it) }
        private val token = Regex("\"(-?)([A-Z_]+)\"")
        fun parse(json: String?): DashboardLayoutConfig {
            if (json == null || json.length > 1024) return DashboardLayoutConfig()
            val raw = json.trim()
            if (!raw.startsWith("[") || !raw.endsWith("]")) return DashboardLayoutConfig()
            val settings = linkedMapOf<DashboardBlock, BlockSetting>()
            for (part in raw.drop(1).dropLast(1).split(',')) {
                val match = token.matchEntire(part.trim()) ?: return DashboardLayoutConfig()
                val block = DashboardBlock.entries.find { it.name == match.groupValues[2] } ?: continue
                if (block !in settings) settings[block] = BlockSetting(block, match.groupValues[1].isEmpty())
            }
            return DashboardLayoutConfig(settings.values + defaults.filter { it.block !in settings })
        }
    }
}
