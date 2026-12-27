package br.com.cido.core.domain.ocr

import br.com.cido.core.domain.model.PriceKind
import br.com.cido.core.domain.normalize.PtBrNormalizer

object BrazilianStorePrograms {
    data class Program(val name: String, val kind: PriceKind)

    private val clubs = listOf(
        "Cliente Mais", "Pão de Açúcar Mais", "Stix",
        "Mateus Mais", "Mart Mais", "Dom Mais", "Amigo Giassi",
        "Save Ganhe", "Oba Bem Querer", "Cliente Bem Querer", "Cliente Bem-Estar",
        "Cliente Bem +", "Preço Cooperado", "Cooperado", "Simbora",
        "Zona Sul Você", "Bahamas Mais", "Prime",
        "Meu Carrefour", "Meu BH", "Meu Assaí", "Meu Nagumo",
        "Meu Muffato", "Clubefato", "Guanaclube",
        "Clube Extra", "Clube Mais", "Clube K", "Clube Condor",
        "Clube Angeloni", "Clube Bistek", "Clube Prezunic", "Clube Bretas",
        "Clube GBarbosa", "Clube SV", "Clube Tauste", "Clube Confiança",
        "Com CPF", "CPF no caixa", "Informe seu CPF", "Preço Cliente",
        "Cliente Cadastrado", "Cliente +", "Mais Vantagens", "Ative no App",
        "Preço App", "Exclusivo App", "Clube App", "Clube",
        "Fidelidade",
    )
    private val cards = listOf(
        "Passaí", "Cartão Passaí", "Cartão Atacadão", "Vuon",
        "Vuon Card", "Cartão Carrefour", "Zaffari Card", "Bourbon Card",
        "Só nos Cartões", "Crediffato", "Cartão Cencosud", "Cartão Bretas",
        "Cartão GBarbosa", "Cartão DB", "Cartão Mateus", "Nosso Cartão",
        "Tauste Pay", "Cartão Sam's", "Sócio Sam's",
    )

    // Prefer complete names ("Cartão Passaí") over their shorter aliases.
    private val patterns = (cards.map { Program(it, PriceKind.STORE_CARD) } +
        clubs.map { Program(it, PriceKind.CLUB) })
        .sortedByDescending { it.name.length }
        .map { program ->
            val name = normalize(program.name).split(" ").joinToString("""\s+""") { Regex.escape(it) }
            Regex("""(?<![\p{L}\d])$name(?![\p{L}\d])""") to program
        }

    private fun normalize(text: String) = PtBrNormalizer.stripAccents(text).lowercase().replace('’', '\'')

    fun detect(text: String): Program? {
        val normalized = normalize(text)
        return patterns.firstOrNull { it.first.containsMatchIn(normalized) }?.second
    }
}
