package br.com.cido.core.data.catalog

import android.content.Context
import br.com.cido.core.domain.price.DosageUnit
import br.com.cido.core.domain.price.EanSeedCatalog
import br.com.cido.core.domain.price.EanSeedRecord
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.StandardOpenOption

/**
 * Zero-copy, read-only binary-search reader over the compact `CIDOES01` Brazilian EAN seed index.
 *
 * Uses `O(log N)` direct `ByteBuffer` seeks without loading strings or brand tables into heap.
 * All offsets and lengths are bounds-checked defensively so truncated or corrupted assets return
 * `null` cleanly instead of throwing.
 */
class BrEanSeedIndex private constructor(
    private val buffer: ByteBuffer,
    private val brandCount: Int,
    val recordCount: Int,
    private val brandTableOffset: Int,
    private val brandBlobOffset: Int,
    private val entryPoolOffset: Int,
    private val totalByteLength: Int,
) : EanSeedCatalog {

    override fun lookupByGtin(gtinLong: Long): EanSeedRecord? {
        if (gtinLong <= 0L || recordCount <= 0) return null
        return try {
            var low = 0
            var high = recordCount - 1
            while (low <= high) {
                val mid = (low + high) ushr 1
                val indexPos = HEADER_SIZE + mid * INDEX_ENTRY_SIZE
                if (indexPos < HEADER_SIZE || indexPos + INDEX_ENTRY_SIZE > brandTableOffset) {
                    return null
                }
                val candidate = buffer.getLong(indexPos)
                when {
                    candidate < gtinLong -> low = mid + 1
                    candidate > gtinLong -> high = mid - 1
                    else -> {
                        val relOffset = buffer.getInt(indexPos + 8)
                        return decodeEntry(candidate, relOffset)
                    }
                }
            }
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun decodeEntry(gtinLong: Long, relOffset: Int): EanSeedRecord? {
        if (relOffset < 0) return null
        val startLong = entryPoolOffset.toLong() + relOffset.toLong()
        if (startLong < entryPoolOffset.toLong() || startLong + 5L > totalByteLength.toLong()) {
            return null
        }
        var pos = startLong.toInt()
        val brandId = buffer.getShort(pos).toInt() and 0xFFFF
        val measureKind = buffer.get(pos + 2).toInt() and 0xFF
        val packRaw = buffer.getShort(pos + 3).toInt() and 0xFFFF
        pos += 5

        var massMg: Long? = null
        var volumeMicroL: Long? = null
        var dosageMcg: Long? = null
        var dosageUnit: DosageUnit? = null
        if (measureKind != MEASURE_NONE) {
            if (pos.toLong() + 8L > totalByteLength.toLong()) return null
            val measureValue = buffer.getLong(pos)
            pos += 8
            if (measureValue <= 0L) return null
            when (measureKind) {
                MEASURE_MASS_MG -> massMg = measureValue
                MEASURE_VOLUME_MICRO_L -> volumeMicroL = measureValue
                MEASURE_DOSAGE_MCG -> {
                    dosageMcg = measureValue
                    dosageUnit = DosageUnit.MCG
                }
                MEASURE_DOSAGE_UI -> {
                    dosageMcg = measureValue
                    dosageUnit = DosageUnit.UI
                }
                else -> return null
            }
        }

        if (pos >= totalByteLength) return null
        val titleLen = buffer.get(pos).toInt() and 0xFF
        pos += 1
        if (titleLen == 0 || pos.toLong() + titleLen.toLong() > totalByteLength.toLong()) {
            return null
        }
        val titleBytes = ByteArray(titleLen)
        readBytesAt(pos, titleBytes)
        val displayTitle = String(titleBytes, StandardCharsets.UTF_8)

        val brandDisplay = if (brandId == 0) {
            null
        } else {
            decodeBrand(brandId) ?: return null
        }

        val gtinString = when {
            gtinLong < 100_000_000L -> gtinLong.toString().padStart(8, '0')
            gtinLong < 10_000_000_000_000L -> gtinLong.toString().padStart(13, '0')
            else -> gtinLong.toString()
        }

        return EanSeedRecord(
            gtin = gtinString,
            gtinLong = gtinLong,
            displayTitle = displayTitle,
            brandDisplay = brandDisplay,
            massMg = massMg,
            volumeMicroL = volumeMicroL,
            dosageMcg = dosageMcg,
            dosageUnit = dosageUnit,
            packCount = packRaw.takeIf { it > 0 },
        )
    }

    private fun decodeBrand(brandId: Int): String? {
        if (brandId < 1 || brandId > brandCount) return null
        val offsetSlot = brandTableOffset + (brandId - 1) * 4
        if (offsetSlot < brandTableOffset || offsetSlot + 4 > brandBlobOffset) return null
        val relOff = buffer.getInt(offsetSlot)
        if (relOff < 0) return null
        val posLong = brandBlobOffset.toLong() + relOff.toLong()
        if (posLong < brandBlobOffset.toLong() || posLong >= entryPoolOffset.toLong()) return null
        val pos = posLong.toInt()
        val len = buffer.get(pos).toInt() and 0xFF
        if (len == 0 || pos.toLong() + 1L + len.toLong() > entryPoolOffset.toLong()) return null
        val bytes = ByteArray(len)
        readBytesAt(pos + 1, bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }

    private fun readBytesAt(position: Int, destination: ByteArray) {
        for (i in destination.indices) {
            destination[i] = buffer.get(position + i)
        }
    }

    companion object {
        private const val HEADER_SIZE = 28
        private const val INDEX_ENTRY_SIZE = 12
        private const val SUPPORTED_VERSION = 1
        private val MAGIC = "CIDOES01".toByteArray(StandardCharsets.US_ASCII)

        private const val MEASURE_NONE = 0
        private const val MEASURE_MASS_MG = 1
        private const val MEASURE_VOLUME_MICRO_L = 2
        private const val MEASURE_DOSAGE_MCG = 3
        private const val MEASURE_DOSAGE_UI = 4

        const val DEFAULT_ASSET_NAME = "br_ean_seed.bin"

        fun fromByteBuffer(rawBuffer: ByteBuffer): BrEanSeedIndex? {
            return try {
                val buf = rawBuffer.slice().order(ByteOrder.BIG_ENDIAN)
                val available = buf.remaining()
                if (available < HEADER_SIZE) return null

                for (i in MAGIC.indices) {
                    if (buf.get(i) != MAGIC[i]) return null
                }
                val version = buf.getShort(8).toInt() and 0xFFFF
                if (version != SUPPORTED_VERSION) return null

                val brandCount = buf.getShort(10).toInt() and 0xFFFF
                val recordCount = buf.getInt(12)
                val brandTableOffset = buf.getInt(16)
                val entryPoolOffset = buf.getInt(20)
                val totalByteLength = buf.getInt(24)

                if (recordCount < 0 || totalByteLength < HEADER_SIZE || totalByteLength > available) {
                    return null
                }
                val expectedBrandTableOffset = HEADER_SIZE.toLong() + recordCount.toLong() * INDEX_ENTRY_SIZE.toLong()
                if (brandTableOffset.toLong() != expectedBrandTableOffset) return null
                val brandBlobOffsetLong = brandTableOffset.toLong() + brandCount.toLong() * 4L
                if (brandBlobOffsetLong > entryPoolOffset.toLong()) return null
                if (entryPoolOffset.toLong() > totalByteLength.toLong()) return null

                BrEanSeedIndex(
                    buffer = buf.asReadOnlyBuffer().order(ByteOrder.BIG_ENDIAN),
                    brandCount = brandCount,
                    recordCount = recordCount,
                    brandTableOffset = brandTableOffset,
                    brandBlobOffset = brandBlobOffsetLong.toInt(),
                    entryPoolOffset = entryPoolOffset,
                    totalByteLength = totalByteLength,
                )
            } catch (_: RuntimeException) {
                null
            }
        }

        fun fromFile(file: File): BrEanSeedIndex? {
            if (!file.isFile || file.length() < HEADER_SIZE) return null
            return runCatching {
                FileChannel.open(file.toPath(), StandardOpenOption.READ).use { ch ->
                    val mapped = ch.map(FileChannel.MapMode.READ_ONLY, 0L, ch.size())
                    fromByteBuffer(mapped)
                }
            }.getOrNull()
        }

        /**
         * Returns a lazy read-only [EanSeedCatalog] backed by Android assets (`mmap` via `openFd`
         * when uncompressed). Missing or corrupted assets degrade gracefully to [EanSeedCatalog.EMPTY].
         */
        fun fromContextAssets(
            context: Context,
            assetName: String = DEFAULT_ASSET_NAME,
        ): EanSeedCatalog {
            val appContext = context.applicationContext
            val delegate by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
                loadFromAssets(appContext, assetName) ?: EanSeedCatalog.EMPTY
            }
            return object : EanSeedCatalog {
                override fun lookupByGtin(gtinLong: Long): EanSeedRecord? =
                    delegate.lookupByGtin(gtinLong)
            }
        }

        private fun loadFromAssets(context: Context, assetName: String): BrEanSeedIndex? {
            runCatching {
                context.assets.openFd(assetName).use { afd ->
                    afd.createInputStream().use { input ->
                        val mapped = input.channel.map(
                            FileChannel.MapMode.READ_ONLY,
                            afd.startOffset,
                            afd.declaredLength,
                        )
                        return fromByteBuffer(mapped)
                    }
                }
            }
            return runCatching {
                context.assets.open(assetName).use { input ->
                    fromByteBuffer(ByteBuffer.wrap(input.readBytes()))
                }
            }.getOrNull()
        }
    }
}
