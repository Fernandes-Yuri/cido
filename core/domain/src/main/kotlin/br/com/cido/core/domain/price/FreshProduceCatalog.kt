package br.com.cido.core.domain.price

import br.com.cido.core.domain.normalize.PtBrNormalizer
import java.util.Locale

enum class FreshProduceSection {
    HORTIFRUTI,
    ACOUGUE,
    PADARIA_FRIOS,
}

data class FreshProduceItem(
    val displayName: String,
    val section: FreshProduceSection,
    val defaultPerKg: Boolean = true,
) {
    internal val searchKey: String =
        PtBrNormalizer.stripAccents(displayName).lowercase(Locale.ROOT)
}

/**
 * Curated offline list of common Brazilian bulk `/kg` fresh produce, meat, bakery, and deli items
 * for instant manual/voice autocomplete in the dedicated Hortifrúti / Granel track.
 */
object FreshProduceCatalog {
    val ALL: List<FreshProduceItem> = listOf(
        // Hortifrúti
        FreshProduceItem("Banana Prata", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Banana Nanica", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Banana da Terra", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Maçã Gala", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Maçã Fuji", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Tomate Italiano", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Tomate Carmen", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Tomate Cereja", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Batata Inglesa", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Batata Doce", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Cebola Branca", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Cebola Roxa", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Cenoura", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Alho", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Limão Taiti", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Limão Siciliano", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Laranja Pera", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Laranja Lima", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Mamão Formosa", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Mamão Papaia", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Abacate", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Abacaxi Pérola", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Manga Palmer", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Manga Tommy", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Melancia", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Melão Amarelo", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Uva Thompson", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Uva Vitória", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Morango", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Pera Williams", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Abobrinha Italiana", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Berinjela", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Beterraba", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Brócolis", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Couve-Flor", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Chuchu", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Mandioca", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Pepino Japonês", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Pimentão Verde", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Repolho Verde", FreshProduceSection.HORTIFRUTI),
        FreshProduceItem("Alface Crespa", FreshProduceSection.HORTIFRUTI, defaultPerKg = false),
        FreshProduceItem("Alface Americana", FreshProduceSection.HORTIFRUTI, defaultPerKg = false),
        // Açougue
        FreshProduceItem("Peito de Frango", FreshProduceSection.ACOUGUE),
        FreshProduceItem("Coxa e Sobrecoxa", FreshProduceSection.ACOUGUE),
        FreshProduceItem("Filé de Frango", FreshProduceSection.ACOUGUE),
        FreshProduceItem("Patinho Moído", FreshProduceSection.ACOUGUE),
        FreshProduceItem("Acém", FreshProduceSection.ACOUGUE),
        FreshProduceItem("Alcatra", FreshProduceSection.ACOUGUE),
        FreshProduceItem("Contrafilé", FreshProduceSection.ACOUGUE),
        FreshProduceItem("Coxão Mole", FreshProduceSection.ACOUGUE),
        FreshProduceItem("Picanha", FreshProduceSection.ACOUGUE),
        FreshProduceItem("Linguiça Toscana", FreshProduceSection.ACOUGUE),
        FreshProduceItem("Linguiça Calabresa", FreshProduceSection.ACOUGUE),
        FreshProduceItem("Bisteca Suína", FreshProduceSection.ACOUGUE),
        // Padaria & Frios
        FreshProduceItem("Pão Francês", FreshProduceSection.PADARIA_FRIOS),
        FreshProduceItem("Pão de Queijo", FreshProduceSection.PADARIA_FRIOS),
        FreshProduceItem("Queijo Mussarela Fatiado", FreshProduceSection.PADARIA_FRIOS),
        FreshProduceItem("Queijo Prato Fatiado", FreshProduceSection.PADARIA_FRIOS),
        FreshProduceItem("Presunto Fatiado", FreshProduceSection.PADARIA_FRIOS),
        FreshProduceItem("Peito de Peru Fatiado", FreshProduceSection.PADARIA_FRIOS),
    )

    fun suggest(rawQuery: String, limit: Int = 4): List<FreshProduceItem> {
        val query = PtBrNormalizer.stripAccents(rawQuery.trim()).lowercase(Locale.ROOT)
        if (query.length < 2 || limit <= 0) return emptyList()
        val prefixHits = ALL.filter { it.searchKey.startsWith(query) }
        val wordHits = ALL.filter { item ->
            !item.searchKey.startsWith(query) &&
                item.searchKey.split(' ', '-').any { it.startsWith(query) }
        }
        return (prefixHits + wordHits).take(limit)
    }
}
