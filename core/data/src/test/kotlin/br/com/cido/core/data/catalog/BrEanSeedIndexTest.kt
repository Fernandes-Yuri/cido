package br.com.cido.core.data.catalog

import br.com.cido.core.domain.price.EanSeedRecord
import br.com.cido.core.domain.price.EanSeedResolver
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrEanSeedIndexTest {
    private fun locateSeedAsset(): File =
        listOf(
            File("src/main/assets/br_ean_seed.bin"),
            File("core/data/src/main/assets/br_ean_seed.bin"),
        ).firstOrNull { it.isFile }
            ?: error("Could not locate br_ean_seed.bin from ${File(".").absolutePath}")

    @Test
    fun `real Brazilian EAN seed asset is compact, sorted, fast, and resolves known products`() {
        val asset = locateSeedAsset()
        val size = asset.length()
        assertTrue("Expected seed asset in 800KB..1.6MB, got $size", size in 800_000L..1_600_000L)

        val index = requireNotNull(BrEanSeedIndex.fromFile(asset))
        assertTrue("Expected >= 15,000 Brazilian records, got ${index.recordCount}", index.recordCount >= 15_000)

        // Spot-check real Brazilian SKUs verified in the ODbL seed dump
        val coca = requireNotNull(index.lookupByCode("7894900011517"))
        assertEquals("7894900011517", coca.gtin)
        assertEquals("Coca-Cola", coca.brandDisplay)
        assertEquals(2_000_000L, coca.volumeMicroL)

        val cafe = requireNotNull(index.lookupByCode("7896005800027"))
        assertEquals("3 Corações", cafe.brandDisplay)
        assertEquals(250_000L, cafe.massMg)

        // Zero-padded 14-digit SEFAZ GTIN-14 resolves to the same EAN-13 entry
        val sefazCoca = requireNotNull(index.lookupByCode("07894900011517"))
        assertEquals(coca.gtin, sefazCoca.gtin)

        // Missing, out-of-range, and scale variable-measure barcodes return null
        assertNull(index.lookupByGtin(7890000000005L))
        assertNull(index.lookupByGtin(0L))
        assertNull(index.lookupByGtin(-1L))
        assertNull(index.lookupByGtin(Long.MAX_VALUE))
        assertNull(index.lookupByCode("2012340014905"))

        // Verify strict ascending order across header index
        val raw = ByteBuffer.wrap(asset.readBytes()).order(ByteOrder.BIG_ENDIAN)
        var prev = -1L
        val sampleGtins = LongArray(1_000)
        val rng = Random(42)
        for (i in 0 until index.recordCount) {
            val g = raw.getLong(28 + i * 12)
            assertTrue("Non-ascending GTIN at index $i: $g <= $prev", g > prev)
            prev = g
        }
        for (k in sampleGtins.indices) {
            val idx = rng.nextInt(index.recordCount)
            sampleGtins[k] = raw.getLong(28 + idx * 12)
        }

        // Warm-up
        repeat(50) { assertNotNull(index.lookupByGtin(sampleGtins[it])) }

        val startNs = System.nanoTime()
        for (g in sampleGtins) {
            assertNotNull(index.lookupByGtin(g))
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        val avgMs = elapsedMs / sampleGtins.size
        assertTrue("Expected < 0.1 ms average lookup, got $avgMs ms ($elapsedMs ms total)", avgMs < 0.1)
    }

    @Test
    fun `defensively rejects corrupted headers, truncations, and mangled offsets without crashing`() {
        val bytes = locateSeedAsset().readBytes()

        // Bad magic
        val badMagic = bytes.copyOf().also { it[0] = 'X'.code.toByte() }
        assertNull(BrEanSeedIndex.fromByteBuffer(ByteBuffer.wrap(badMagic)))

        // Unsupported version
        val badVersion = bytes.copyOf().also {
            it[8] = 0
            it[9] = 9
        }
        assertNull(BrEanSeedIndex.fromByteBuffer(ByteBuffer.wrap(badVersion)))

        // Truncated buffers
        assertNull(BrEanSeedIndex.fromByteBuffer(ByteBuffer.wrap(bytes.copyOf(10))))
        assertNull(BrEanSeedIndex.fromByteBuffer(ByteBuffer.wrap(bytes.copyOf(100))))
        assertNull(BrEanSeedIndex.fromByteBuffer(ByteBuffer.wrap(bytes.copyOf(bytes.size / 2))))

        // Mangled entry offset in the middle of the index returns null safely
        val mangledOffset = bytes.copyOf()
        val midEntryOffsetPos = 28 + (100 * 12) + 8
        val midGtin = ByteBuffer.wrap(mangledOffset).order(ByteOrder.BIG_ENDIAN).getLong(28 + 100 * 12)
        mangledOffset[midEntryOffsetPos] = 0x7F
        mangledOffset[midEntryOffsetPos + 1] = 0x7F
        val mangledIndex = requireNotNull(BrEanSeedIndex.fromByteBuffer(ByteBuffer.wrap(mangledOffset)))
        assertNull(mangledIndex.lookupByGtin(midGtin))
    }

    @Test
    fun `anti-shrinkflation overrides stale seed measure with observed shelf or receipt measure`() {
        val seed = EanSeedRecord(
            gtin = "7891000100103",
            gtinLong = 7891000100103L,
            displayTitle = "Biscoito Recheado Chocolate 90g",
            brandDisplay = "Nestlé",
            massMg = 90_000L,
        )
        val resolved = EanSeedResolver.mergeWithObservation(
            seed = seed,
            observedLabel = "Biscoito Recheado Chocolate 80g",
        )
        assertTrue(resolved.measureOverriddenByObservation)
        assertEquals(80_000L, resolved.identity.measureSignature.massMg)
        assertTrue(resolved.identity.canonicalProductKey.endsWith("|m=80000"))
        assertTrue("Expected updated 80g in title, got '${resolved.displayTitle}'", resolved.displayTitle.contains("80g"))
        assertTrue("Old 90g should be replaced, got '${resolved.displayTitle}'", !resolved.displayTitle.contains("90g"))

        // Matching measure keeps seed untouched
        val same = EanSeedResolver.mergeWithObservation(
            seed = seed,
            observedLabel = "BISC RECH CHOC 90G",
        )
        assertTrue(!same.measureOverriddenByObservation)
        assertEquals(90_000L, same.identity.measureSignature.massMg)
        assertEquals("Biscoito Recheado Chocolate 90g", same.displayTitle)
    }
}
