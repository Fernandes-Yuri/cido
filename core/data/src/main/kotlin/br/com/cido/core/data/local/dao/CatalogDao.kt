package br.com.cido.core.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import br.com.cido.core.data.local.entity.CatalogProductEntity
import br.com.cido.core.data.local.entity.ProductPriceObservationEntity

@Dao
interface CatalogDao {
    @Query("SELECT * FROM catalog_products WHERE canonical_key = :key")
    suspend fun product(key: String): CatalogProductEntity?

    @Query("""
        UPDATE product_price_observations SET was_purchased = 1
        WHERE session_id = :sessionId AND id = session_item_id || ':selected'
    """)
    suspend fun markPurchased(sessionId: String)

    @Upsert
    suspend fun save(product: CatalogProductEntity)

    @Upsert
    suspend fun savePrices(prices: List<ProductPriceObservationEntity>)

    @Query("""
        SELECT * FROM product_price_observations
        WHERE product_id = :productId AND pricing_tier = :tier AND observed_at >= :since
        ORDER BY observed_at DESC
    """)
    suspend fun history(productId: String, tier: String, since: Long): List<ProductPriceObservationEntity>

    @Query("""
        SELECT * FROM product_price_observations
        WHERE store_norm = :store AND product_id = :productId AND pricing_tier = :tier AND observed_at >= :since
        ORDER BY observed_at DESC
    """)
    suspend fun storeHistory(store: String, productId: String, tier: String, since: Long): List<ProductPriceObservationEntity>
}
