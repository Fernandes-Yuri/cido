package br.com.cido.core.domain.price

fun interface ProductIdentityLookup {
    fun parse(entry: HistoricalProductPrice): ParsedProductIdentity
}

/** One calculation only; never share across threads, changed brand dictionaries or history updates. */
class ProductIdentityCache(
    knownUserBrands: Set<String> = emptySet(),
    private val maximumEntries: Int = 50_000,
) : ProductIdentityLookup {
    init { require(maximumEntries in 1..50_000) }
    private val brands = knownUserBrands.toSet()
    private val preparedBrands = BrazilianBrandLexicon.prepareBrands(brands)
    private data class Key(val label: String, val brand: String?, val perKg: Boolean)
    private val values = object : LinkedHashMap<Key, ParsedProductIdentity>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, ParsedProductIdentity>?): Boolean = size > maximumEntries
    }

    override fun parse(entry: HistoricalProductPrice): ParsedProductIdentity =
        values.getOrPut(Key(entry.label, entry.brandRaw, entry.measureSignature.isPerKg)) {
            ProductIdentityParser.parse(entry.label, entry.brandRaw, knownUserBrands = brands,
                isPerKgHint = entry.measureSignature.isPerKg, preparedBrands = preparedBrands)
        }
}
