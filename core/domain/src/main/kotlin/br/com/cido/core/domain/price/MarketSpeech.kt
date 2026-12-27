package br.com.cido.core.domain.price

import br.com.cido.core.domain.model.PriceKind
import br.com.cido.core.domain.normalize.PtBrNormalizer
import java.math.BigDecimal

enum class PriceBasis { EACH, LOT, ASK }

data class SpokenItem(
    val title: String,
    val quantity: Long,
    val cents: Long,
    val kind: PriceKind,
    val perKg: Boolean,
    val basis: PriceBasis,
) {
    // A non-divisible lot is a single bundle. Never round away a cent.
    fun resolved(choice: PriceBasis = basis): SpokenItem {
        require(choice != PriceBasis.ASK)
        if (choice == PriceBasis.EACH) return copy(basis = choice)
        val units = quantity / 1000
        return if (quantity % 1000 == 0L && units > 0 && cents % units == 0L) {
            copy(cents = cents / units, basis = PriceBasis.EACH)
        } else {
            copy(title = "$title · lote de " + formatQuantity(quantity, perKg),
                quantity = 1000, perKg = false, basis = PriceBasis.EACH)
        }
    }
}

fun formatQuantity(milli: Long, kg: Boolean): String {
    if (kg && milli < 1000) return "$milli g"
    return BigDecimal.valueOf(milli, 3).stripTrailingZeros().toPlainString().replace('.', ',') +
        if (kg) " kg" else " un"
}

object MarketSpeech {
    private val numbers = buildMap {
        "zero um dois três quatro cinco seis sete oito nove dez onze doze treze quatorze quinze dezesseis dezessete dezoito dezenove"
            .split(' ').forEachIndexed { n, s -> put(s, n) }
        "vinte trinta quarenta cinquenta sessenta setenta oitenta noventa"
            .split(' ').forEachIndexed { n, s -> put(s, 20 + n * 10) }
        "cem duzentos trezentos quatrocentos quinhentos seiscentos setecentos oitocentos novecentos"
            .split(' ').forEachIndexed { n, s -> put(s, 100 + n * 100) }
        put("uma", 1); put("duas", 2); put("tres", 3); put("catorze", 14); put("cento", 100)
    }
    private val space = Regex("""\s+""")
    private val amount = Regex("""(\d{1,6})(?:[.,](\d{1,2})|(?: rea(?:is|l))? e (\d{1,2})(?: centavos?)?)?(?: rea(?:is|l))?$""")
    private val weight = Regex("""^(\d{1,4}(?:[.,]\d{1,3})?)\s*(kg|quilos?|g|gramas?) (?:de )?(.+)$""")
    private val count = Regex("""^(\d{1,3}) (?:unidades? de )?(.+)$""")
    private val prefix = Regex("""^(?:cido )?(?:(?:anot[ae]|coloca|adiciona|inclui)(?: aí| ai)? )?""")

    fun key(text: String) = PtBrNormalizer.stripAccents(text.lowercase()).trim().replace(space, " ")

    fun normalize(raw: String): String {
        val words = raw.lowercase().replace(Regex("""r?\$"""), " ")
            .replace(Regex("""[.,](?!\d)|[?!;:]"""), " ").trim().replace(space, " ")
            .replace(prefix, "").replace("meio quilo", "500 g").replace("meia dúzia", "6 un")
            .replace(Regex("""\b(?:uma )?d[úu]zia\b"""), "12 un").split(' ')
        val result = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            val token = words[i++]
            var value = numbers[token]
            if (value == null) {
                result.add(token)
                continue
            }
            // Join tens and units, leaving the currency separator in "oito e noventa e nove".
            while (i + 1 < words.size && words[i] == "e") {
                val next = numbers[words[i + 1]] ?: break
                val n = requireNotNull(value)
                if (!(n >= 100 && n % 100 == 0 && next in 1..99 ||
                        n % 100 >= 20 && n % 10 == 0 && next in 1..9)) break
                value = n + next
                i += 2
            }
            result.add(value.toString())
        }
        return result.joinToString(" ")
    }

    fun money(raw: String): Long? {
        val match = amount.matchEntire(normalize(raw)) ?: return null
        val (whole, fraction, spoken) = match.destructured
        return (whole.toLong() * 100 + (spoken.toLongOrNull() ?: fraction.padEnd(2, '0').toLong()))
            .takeIf { it > 0 }
    }

    fun parse(raw: String): SpokenItem? {
        if (raw.length > 400 || '-' in raw) return null
        var text = normalize(raw)
        val tiers = mapOf("clube" to PriceKind.CLUB, "atacado" to PriceKind.WHOLESALE,
            "cartão" to PriceKind.STORE_CARD, "cartao" to PriceKind.STORE_CARD, "varejo" to PriceKind.REGULAR)
        var kind: PriceKind? = null
        for ((name, tier) in tiers) {
            val pattern = Regex("""\b(?:preço )?(?:(?:do|no|de) )?$name\b""")
            if (pattern.containsMatchIn(text)) {
                if (kind != null) return null
                kind = tier
                text = text.replace(pattern, " ").replace(space, " ").trim()
            }
        }
        val each = Regex(""" (?:cada(?: 1| unidade)?|a unidade|por unidade)$""")
        val lot = Regex(""" (?:no total|ao todo|o lote|os \d+|as \d+|juntos|pelos? \d+)$""")
        val kg = Regex("""(?: (?:o |por )?|/)(?:quilo|kg)$""")
        val unit = each.containsMatchIn(text)
        val bundle = lot.find(text)
        val perKg = kg.containsMatchIn(text)
        text = text.replace(each, "").replace(lot, "").replace(kg, "")
        val price = amount.find(text) ?: return null
        val cents = money(price.value) ?: return null
        val before = text.take(price.range.first)
        if (!before.endsWith(" ")) return null
        val at = before.endsWith(" a ")
        var title = before.trim().removeSuffix(" a").removeSuffix(" por").trim()
        var quantity = 1000L
        val weightMatch = weight.matchEntire(title)
        if (weightMatch != null) {
            if (!perKg || bundle != null) return null
            val (n, u, product) = weightMatch.destructured
            quantity = runCatching {
                BigDecimal(n.replace(',', '.')).movePointRight(if (u.startsWith("g")) 0 else 3).longValueExact()
            }.getOrNull() ?: return null
            title = product
        } else if (perKg) {
            return null
        } else if (title.startsWith("12 un de ") || title.startsWith("6 un de ")) {
            title = title.substringAfter(" de ") + " " + title.substringBefore(" de ")
        } else {
            count.matchEntire(title)?.let {
                quantity = it.groupValues[1].toLong() * 1000
                title = it.groupValues[2]
            }
        }
        bundle?.value?.substringAfterLast(' ')?.toLongOrNull()?.let { if (it * 1000 != quantity) return null }
        title = title.replace(Regex("""\bquilos?\b"""), "kg").replace(Regex("""\bgramas?\b"""), "g")
            .replace(Regex("""\blitros?\b"""), "L").replace(Regex("""(\d)(kg|g|ml|l)\b"""), "$1 $2")
        val name = title.replace(Regex("""(?: de)? \d+(?:[.,]\d+)? (?:kg|g|ml|L|l|un)\b"""), "")
        if (quantity !in 1..999000 || name.count(Char::isLetter) < 2 || name.any(Char::isDigit) ||
            Regex("""\b(?:reais|centavos|total|cada|quanto|corrige|tira|finaliza|cancela|pagar)\b""").containsMatchIn(name) ||
            name.endsWith(" de") || name.endsWith(" por")) return null
        val basis = when {
            bundle != null -> PriceBasis.LOT
            unit || at || perKg || quantity == 1000L -> PriceBasis.EACH
            else -> PriceBasis.ASK
        }
        return SpokenItem(title.replaceFirstChar { it.uppercase() }, quantity, cents,
            kind ?: if (perKg) PriceKind.PER_KG else PriceKind.REGULAR, perKg, basis)
    }
}
