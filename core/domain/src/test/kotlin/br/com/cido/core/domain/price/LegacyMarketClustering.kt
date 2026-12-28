package br.com.cido.core.domain.price

/** Frozen pre-1.9 grouping oracle for differential parity and opt-in remote benchmarks only. */
internal object LegacyMarketClustering {
    fun clusterEquivalentItems(
        items: List<HistoricalProductPrice>,
        aliases: List<ProductAliasRule>,
        knownUserBrands: Set<String>,
        requireSameBrand: Boolean,
    ): List<List<HistoricalProductPrice>> {
        val clusters = mutableListOf<MutableList<HistoricalProductPrice>>()
        val parsedCache = items.associate { item ->
            item.itemId to ProductIdentityParser.parse(
                rawLabel = item.label,
                explicitBrand = item.brandRaw,
                knownUserBrands = knownUserBrands,
                isPerKgHint = item.measureSignature.isPerKg,
            )
        }

        for (item in items) {
            val itemIdentity = parsedCache.getValue(item.itemId)
            val targetCluster = clusters.firstOrNull { cluster ->
                val rep = cluster.first()
                val repIdentity = parsedCache.getValue(rep.itemId)
                areCompatible(item, itemIdentity, rep, repIdentity, aliases, requireSameBrand)
            }
            if (targetCluster != null) {
                targetCluster.add(item)
            } else {
                clusters.add(mutableListOf(item))
            }
        }
        return clusters
    }

    private fun areCompatible(
        a: HistoricalProductPrice,
        aId: ParsedProductIdentity,
        b: HistoricalProductPrice,
        bId: ParsedProductIdentity,
        aliases: List<ProductAliasRule>,
        requireSameBrand: Boolean,
    ): Boolean {
        if (a.tier != b.tier || a.minQtyMilli != b.minQtyMilli) return false
        if (hasAlias(a.canonicalProductKey, b.canonicalProductKey, ProductAliasRelation.NOT_SAME, aliases)) {
            return false
        }
        if (!a.measureSignature.isStrictlyComparableWith(b.measureSignature)) {
            return false
        }
        if (aId.criticalQualifiers != bId.criticalQualifiers) {
            return false
        }
        if (requireSameBrand) {
            val brandA = a.brandNorm?.trim()?.lowercase().orEmpty()
            val brandB = b.brandNorm?.trim()?.lowercase().orEmpty()
            if (brandA != brandB) return false
        }
        if (a.canonicalProductKey == b.canonicalProductKey) return true
        return hasAlias(a.canonicalProductKey, b.canonicalProductKey, ProductAliasRelation.SAME_PRODUCT, aliases)
    }

    private fun hasAlias(
        keyA: String,
        keyB: String,
        relation: ProductAliasRelation,
        aliases: List<ProductAliasRule>,
    ): Boolean {
        if (keyA.isBlank() || keyB.isBlank() || aliases.isEmpty()) return false
        return aliases.any { rule ->
            rule.relation == relation && (
                (rule.sourceKey == keyA && rule.targetKey == keyB) ||
                    (rule.sourceKey == keyB && rule.targetKey == keyA)
                )
        }
    }

}
