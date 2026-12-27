package br.com.cido.core.domain.price

import br.com.cido.core.domain.normalize.PtBrNormalizer

enum class ProductNameConfidence {
    HIGH, LOW_CONFIDENCE, USER_VERIFIED;

    companion object {
        private val abbreviated = setOf("lt", "uht", "int", "bisc", "rech", "desnat", "pirac", "trad", "pct")
        private val incomplete = Regex("""[?…]|\.\.\.|[-/]$""")

        fun evaluate(title: String, brand: String?, confirmed: Boolean = false): ProductNameConfidence {
            if (confirmed) return USER_VERIFIED
            val words = PtBrNormalizer.stripAccents(title).lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
            val unclear = words.none { it.length >= 3 } || words.count { it in abbreviated } >= 2 ||
                words.all { word -> word.none { it in "aeiou" } } ||
                title.trim().lowercase() in setOf("item", "produto") || incomplete.containsMatchIn(title) ||
                (!brand.isNullOrBlank() && (brand.count(Char::isLetter) < 2 || incomplete.containsMatchIn(brand)))
            return if (unclear) LOW_CONFIDENCE else HIGH
        }
    }
}
