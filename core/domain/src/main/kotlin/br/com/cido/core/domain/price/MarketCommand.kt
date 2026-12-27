package br.com.cido.core.domain.price

sealed interface MarketCommand {
    data object RemoveLast : MarketCommand
    data object Subtotal : MarketCommand
    data class Remaining(val target: Long?) : MarketCommand
    data class History(val product: String) : MarketCommand
    data class Correct(val product: String, val quantity: Long? = null, val price: Long? = null) : MarketCommand
    data class Add(val item: SpokenItem) : MarketCommand

    companion object {
        private val count = Regex("""(?:na verdade )?(?:eram|sao) (\d{1,3}) (.+)""")
        private val price = Regex("""corrig[ea] (?:o |a )?(.+) para (.+)""")
        private val history = Regex("""(?:qual era o preco|quanto custou) (?:desse |dessa |do |da |o |a )?(.+) da ultima vez""")

        fun parse(raw: String): MarketCommand? {
            val text = MarketSpeech.key(MarketSpeech.normalize(raw))
            if (text in setOf("tira o ultimo item", "remover ultimo item", "remove o ultimo", "desfaz o ultimo item")) return RemoveLast
            if (text in setOf("quanto esta dando a compra", "quanto ta dando", "subtotal", "quanto deu a compra")) return Subtotal
            if (text == "quanto falta") return Remaining(null)
            if (text.startsWith("quanto falta para chegar em ")) {
                return MarketSpeech.money(text.substringAfter("chegar em "))?.let { Remaining(it) }
            }
            history.matchEntire(text)?.let { return History(it.groupValues[1]) }
            count.matchEntire(text)?.let {
                val n = it.groupValues[1].toLong()
                return if (n > 0) Correct(it.groupValues[2], quantity = n * 1000) else null
            }
            price.matchEntire(text)?.let {
                return Correct(it.groupValues[1], price = MarketSpeech.money(it.groupValues[2]) ?: return null)
            }
            if (text.startsWith("quanto ") || text.startsWith("qual ") || text.startsWith("na verdade ")) return null
            return MarketSpeech.parse(raw)?.let { Add(it) }
        }
    }
}

enum class BudgetLevel(val message: String) {
    OK("Dentro do limite"), EIGHTY("80% do limite"), NINETY("90% do limite"),
    FULL("Limite atingido"), OVER("Limite ultrapassado");

    companion object {
        fun forTotal(total: Long, limit: Long): BudgetLevel {
            require(limit > 0)
            return when {
                total > limit -> OVER
                total == limit -> FULL
                total >= limit - limit / 10 -> NINETY
                total >= limit - limit / 5 -> EIGHTY
                else -> OK
            }
        }
    }
}

/** A plan may omit package size. Never collapse different sizes or brands into a single check. */
object PlanMatcher {
    private val measure = Regex("""(?: de)? (\d+(?:[.,]\d+)?)\s*(kg|quilos?|g|gramas?|ml|l|litros?|un)$""")
    private val units = Regex("""^(\d{1,3}) (.+)$""")

    private fun normalized(raw: String): String {
        val name = MarketSpeech.key(MarketSpeech.normalize(raw))
        return name.replace(measure) { m ->
            val unit = when (m.groupValues[2]) {
                "quilo", "quilos" -> "kg"
                "grama", "gramas" -> "g"
                "litro", "litros" -> "l"
                else -> m.groupValues[2]
            }
            " " + m.groupValues[1] + unit
        }
    }

    fun bought(raw: String, cart: List<Pair<String, Long>>, alias: (String) -> String = { it }): Boolean {
        val count = units.matchEntire(MarketSpeech.normalize(raw))
        val expected = count?.groupValues?.get(1)?.toLong()?.times(1000)
        val target = normalized(alias(count?.groupValues?.get(2) ?: raw))
        if (target.isBlank()) return false
        val matches = cart.map { normalized(it.first) to it.second }
            .filter { (name, _) -> name == target || name.replace(measure, "") == target }
        return matches.isNotEmpty() && matches.distinctBy { it.first }.size == 1 &&
            (expected == null || matches.sumOf { it.second } >= expected)
    }
}
