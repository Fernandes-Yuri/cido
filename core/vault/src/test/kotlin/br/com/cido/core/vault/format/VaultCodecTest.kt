package br.com.cido.core.vault.format

import br.com.cido.core.vault.kdf.KdfParams
import br.com.cido.core.vault.kdf.PasswordKdf
import br.com.cido.core.vault.provider.DirectoryBackupProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class VaultCodecTest {
    private class CountingFakeKdf : PasswordKdf {
        var calls: Int = 0

        override fun deriveKey(passwordUtf8: ByteArray, salt: ByteArray, params: KdfParams): ByteArray {
            calls++
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(passwordUtf8)
            digest.update(salt)
            return digest.digest()
        }
    }

    private val fastParams = KdfParams(memoryKiB = 8_192, iterations = 1, parallelism = 1)
    private val samplePayload = "SQLite format 3\u0000synthetic-payload-bytes-for-codec-test".toByteArray(StandardCharsets.ISO_8859_1)

    @Test
    fun `encode creates expected binary layout and round-trips cleanly`() {
        val fakeKdf = CountingFakeKdf()
        val codec = VaultCodec(kdf = fakeKdf)
        val password = "MinhaSenhaForte#2026".toCharArray()

        val encoded = codec.encode(
            payloadPlainBytes = samplePayload,
            password = password,
            schemaVersion = 2,
            appVersion = "1.0.0",
            appVersionCode = 10_000,
            kdfParams = fastParams,
            createdAtEpochMs = 1_766_335_000_000L,
        )

        // Verify magic bytes CIDOVLT\x02
        assertArrayEquals(VaultCodec.MAGIC_BYTES, encoded.vaultBytes.copyOfRange(0, 8))

        // Verify Big-Endian uint32 header_len
        val headerLen = ((encoded.vaultBytes[8].toInt() and 0xFF) shl 24) or
            ((encoded.vaultBytes[9].toInt() and 0xFF) shl 16) or
            ((encoded.vaultBytes[10].toInt() and 0xFF) shl 8) or
            (encoded.vaultBytes[11].toInt() and 0xFF)
        assertTrue(headerLen in 10..VaultCodec.MAX_HEADER_LENGTH_BYTES)

        val inspected = codec.inspectHeader(ByteArrayInputStream(encoded.vaultBytes))
        assertEquals(VaultHeader.FORMAT_VERSION_V2, inspected.formatVersion)
        assertEquals(VaultHeader.DEFAULT_CHUNK_PLAIN_SIZE_BYTES, inspected.chunkPlainSizeBytes)
        assertEquals("1.0.0", inspected.appVersion)
        assertEquals(10_000, inspected.appVersionCode)
        assertEquals(2, inspected.schemaVersion)
        assertEquals(VaultHeader.CIPHER_AES_256_GCM, inspected.cipher)
        assertEquals(VaultHeader.PAYLOAD_ENCODING_SQLITE3_RAW, inspected.payloadEncoding)
        assertEquals(samplePayload.size.toLong(), inspected.payloadPlainSizeBytes)
        assertEquals(VaultCodec.sha256Hex(samplePayload), inspected.payloadSha256Hex)

        val decoded = codec.decode(
            vaultBytes = encoded.vaultBytes,
            password = password,
            maxSupportedSchemaVersion = 2,
        )
        assertArrayEquals(samplePayload, decoded.payloadPlainBytes)
        assertEquals(2, fakeKdf.calls)
    }

    @Test(expected = VaultException.InvalidPasswordOrTampered::class)
    fun swappingValidMagicStillFailsAuthentication() {
        val codec = VaultCodec(kdf = CountingFakeKdf())
        val password = "synthetic-test-only".toCharArray()
        val bytes = codec.encode(
            samplePayload, password, 2, "1.3", 10_000, fastParams,
            formatVersion = VaultHeader.FORMAT_VERSION_V1,
        ).vaultBytes
        assertEquals("CIDOVLT\u0001", String(bytes, 0, 8, StandardCharsets.US_ASCII))
        "JOTAVLT\u0001".toByteArray(StandardCharsets.US_ASCII).copyInto(bytes)
        codec.decode(bytes, password, maxSupportedSchemaVersion = 2)
    }

    @Test
    fun `v2 multi-chunk streaming round-trips and detects tamper swap truncation and trailing bytes`() {
        val codec = VaultCodec(kdf = CountingFakeKdf())
        val password = "MinhaSenhaForte#2026".toCharArray()
        val chunkSize = 65_536
        // 4 chunks: 65536 + 65536 + 65536 + 33392 = 230000 bytes
        val bigPayload = ByteArray(230_000) { i -> ((i * 31 + 7) and 0xFF).toByte() }
        val payloadSha = VaultCodec.sha256Hex(bigPayload)

        val vaultOut = ByteArrayOutputStream()
        val encodeResult = codec.encodeStream(
            plainInput = ByteArrayInputStream(bigPayload),
            payloadPlainSizeBytes = bigPayload.size.toLong(),
            payloadSha256Hex = payloadSha,
            vaultOutput = vaultOut,
            password = password,
            schemaVersion = 10,
            appVersion = "1.8",
            appVersionCode = 10_800,
            kdfParams = fastParams,
            chunkPlainSizeBytes = chunkSize,
        )
        val vaultBytes = vaultOut.toByteArray()
        assertEquals(VaultHeader.FORMAT_VERSION_V2, encodeResult.header.formatVersion)
        assertEquals(VaultCodec.sha256Hex(vaultBytes), encodeResult.vaultSha256Hex)

        // Valid decode
        val plainOut = ByteArrayOutputStream()
        val decodedHeader = codec.decodeStream(
            vaultInput = ByteArrayInputStream(vaultBytes),
            plainOutput = plainOut,
            password = password,
            maxSupportedSchemaVersion = 10,
        )
        assertEquals(10, decodedHeader.schemaVersion)
        assertArrayEquals(bigPayload, plainOut.toByteArray())

        // Offset where chunk 0 starts (magic 8 + headerLen 4 + headerJson + salt 16 + baseNonce 12)
        val headerLen = ((vaultBytes[8].toInt() and 0xFF) shl 24) or
            ((vaultBytes[9].toInt() and 0xFF) shl 16) or
            ((vaultBytes[10].toInt() and 0xFF) shl 8) or
            (vaultBytes[11].toInt() and 0xFF)
        val chunksOffset = 12 + headerLen + 16 + 12
        val cipherChunkLen = chunkSize + VaultCodec.GCM_TAG_LENGTH_BYTES

        // 1. Tamper 1 bit in middle chunk (chunk 1)
        val tamperedMiddle = vaultBytes.copyOf()
        tamperedMiddle[chunksOffset + cipherChunkLen + 100] =
            (tamperedMiddle[chunksOffset + cipherChunkLen + 100].toInt() xor 0x01).toByte()
        try {
            codec.decode(tamperedMiddle, password, maxSupportedSchemaVersion = 10)
            fail("Expected failure on tampered middle chunk")
        } catch (_: VaultException.InvalidPasswordOrTampered) {
            // expected
        }

        // 2. Swap chunk 0 and chunk 1
        val swapped = vaultBytes.copyOf()
        val chunk0 = swapped.copyOfRange(chunksOffset, chunksOffset + cipherChunkLen)
        val chunk1 = swapped.copyOfRange(chunksOffset + cipherChunkLen, chunksOffset + cipherChunkLen * 2)
        System.arraycopy(chunk1, 0, swapped, chunksOffset, cipherChunkLen)
        System.arraycopy(chunk0, 0, swapped, chunksOffset + cipherChunkLen, cipherChunkLen)
        try {
            codec.decode(swapped, password, maxSupportedSchemaVersion = 10)
            fail("Expected failure on reordered chunks")
        } catch (_: VaultException.InvalidPasswordOrTampered) {
            // expected
        }

        // 3. Truncate final chunk
        val truncated = vaultBytes.copyOfRange(0, vaultBytes.size - 1)
        try {
            codec.decode(truncated, password, maxSupportedSchemaVersion = 10)
            fail("Expected failure on truncated stream")
        } catch (_: VaultException.InvalidPasswordOrTampered) {
            // expected
        }

        // 4. Append 1 trailing byte after final chunk
        val trailing = vaultBytes + byteArrayOf(0x42)
        try {
            codec.decode(trailing, password, maxSupportedSchemaVersion = 10)
            fail("Expected failure on trailing byte")
        } catch (_: VaultException.InvalidPasswordOrTampered) {
            // expected
        }
    }

    @Test
    fun `tampering one bit in header JSON (AAD) fails authentication`() {
        val codec = VaultCodec(kdf = CountingFakeKdf())
        val password = "MinhaSenhaForte#2026".toCharArray()
        val encoded = codec.encode(samplePayload, password, 2, "1.0.0", 10_000, fastParams)

        // Flip 1 bit inside appVersion ("1.0.0" -> still valid JSON syntax, different AAD).
        val tampered = encoded.vaultBytes.copyOf()
        val versionIdx = String(tampered, 12, 80, StandardCharsets.UTF_8).indexOf("1.0.0")
        assertTrue(versionIdx >= 0)
        tampered[12 + versionIdx] = '2'.code.toByte()

        try {
            codec.decode(tampered, password, maxSupportedSchemaVersion = 2)
            fail("Expected InvalidPasswordOrTampered when AAD is tampered")
        } catch (_: VaultException.InvalidPasswordOrTampered) {
            // expected
        }
    }

    @Test
    fun `tampering one bit in ciphertext fails authentication`() {
        val codec = VaultCodec(kdf = CountingFakeKdf())
        val password = "MinhaSenhaForte#2026".toCharArray()
        val encoded = codec.encode(samplePayload, password, 2, "1.0.0", 10_000, fastParams)

        val tampered = encoded.vaultBytes.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()

        try {
            codec.decode(tampered, password, maxSupportedSchemaVersion = 2)
            fail("Expected InvalidPasswordOrTampered when ciphertext is tampered")
        } catch (_: VaultException.InvalidPasswordOrTampered) {
            // expected
        }
    }

    @Test
    fun `wrong password fails authentication`() {
        val codec = VaultCodec(kdf = CountingFakeKdf())
        val encoded = codec.encode(samplePayload, "SenhaCorreta#2026".toCharArray(), 2, "1.0.0", 10_000, fastParams)

        try {
            codec.decode(encoded.vaultBytes, "SenhaErrada##2026".toCharArray(), maxSupportedSchemaVersion = 2)
            fail("Expected InvalidPasswordOrTampered for wrong password")
        } catch (_: VaultException.InvalidPasswordOrTampered) {
            // expected
        }
    }

    @Test
    fun `future schemaVersion is rejected before invoking KDF`() {
        val fakeKdf = CountingFakeKdf()
        val codec = VaultCodec(kdf = fakeKdf)
        val password = "MinhaSenhaForte#2026".toCharArray()
        val encoded = codec.encode(samplePayload, password, 99, "1.9.0", 19_000, fastParams)
        fakeKdf.calls = 0

        try {
            codec.decode(encoded.vaultBytes, password, maxSupportedSchemaVersion = 2)
            fail("Expected UnsupportedFutureSchema")
        } catch (e: VaultException.UnsupportedFutureSchema) {
            assertEquals(99, e.vaultSchemaVersion)
            assertEquals(2, e.appSchemaVersion)
            assertEquals(0, fakeKdf.calls)
        }
    }

    @Test
    fun `invalid magic header_len and excessive KDF memory are rejected`() {
        val codec = VaultCodec(kdf = CountingFakeKdf())

        try {
            codec.inspectHeader("NOTVAULT\u0000\u0000\u0000\u0010{}".toByteArray(StandardCharsets.US_ASCII))
            fail("Expected InvalidFormat for invalid magic")
        } catch (_: VaultException.InvalidFormat) {
            // expected
        }

        val badLen = VaultCodec.MAGIC_BYTES + byteArrayOf(0x00, 0x02, 0x00, 0x00) // 131072 > 65536
        try {
            codec.inspectHeader(badLen)
            fail("Expected InvalidFormat for oversized header_len")
        } catch (_: VaultException.InvalidFormat) {
            // expected
        }

        val hugeMemoryJson =
            """{"formatVersion":1,"appVersion":"1.0.0","appVersionCode":10000,"schemaVersion":1,"createdAtEpochMs":1,"kdf":{"algorithm":"ARGON2ID","version":19,"memoryKiB":524288,"iterations":3,"parallelism":1},"cipher":"AES_256_GCM","payloadEncoding":"SQLITE3_RAW","payloadPlainSizeBytes":16,"payloadSha256Hex":"${"0".repeat(64)}"}"""
        try {
            VaultHeader.fromJson(hugeMemoryJson)
            fail("Expected InvalidFormat for excessive Argon2id memoryKiB")
        } catch (_: VaultException.InvalidFormat) {
            // expected
        }
    }

    @Test
    fun `password policy enforces minimum length and classifies strength`() {
        assertEquals(VaultPasswordPolicy.PasswordStrength.TOO_SHORT, VaultPasswordPolicy.evaluateStrength("curta123".toCharArray()))
        assertEquals(VaultPasswordPolicy.PasswordStrength.WEAK, VaultPasswordPolicy.evaluateStrength("abcdefghij".toCharArray()))
        assertEquals(VaultPasswordPolicy.PasswordStrength.FAIR, VaultPasswordPolicy.evaluateStrength("abcde12345".toCharArray()))
        assertEquals(VaultPasswordPolicy.PasswordStrength.STRONG, VaultPasswordPolicy.evaluateStrength("Cofre#2026!Ok".toCharArray()))

        try {
            VaultPasswordPolicy.validateForExport("123456789".toCharArray())
            fail("Expected IllegalArgumentException for password shorter than 10 chars")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `suggestedVaultFileName uses UTC format and DirectoryBackupProvider round-trips`() = runBlocking {
        val name = VaultCodec.suggestedVaultFileName(schemaVersion = 2, epochMs = 1_766_335_000_000L)
        assertTrue(name.startsWith("cido-") && name.endsWith("-v2.vault"))

        val tempDir = Files.createTempDirectory("cido-vault-provider-test").toFile()
        try {
            val provider = DirectoryBackupProvider(tempDir)
            val writeResult = provider.write(name, ByteArrayInputStream(samplePayload))
            assertEquals(name, writeResult.fileName)
            assertEquals(samplePayload.size.toLong(), writeResult.byteSize)

            val list = provider.listAvailable()
            assertEquals(1, list.size)
            assertEquals(name, list.first().fileName)

            val out = ByteArrayOutputStream()
            val readResult = provider.read(list.first(), out)
            assertEquals(samplePayload.size.toLong(), readResult.byteSize)
            assertArrayEquals(samplePayload, out.toByteArray())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `frozen v2 vault fixture exposes valid canonical header with production Argon2id params`() {
        val dir = listOf(File("fixtures/vault"), File("../../fixtures/vault")).firstOrNull { it.isDirectory }
            ?: error("Could not locate fixtures/vault directory from ${File(".").absolutePath}")
        val vaultBytes = File(dir, "v2.vault").readBytes()

        val header = VaultCodec(kdf = CountingFakeKdf()).inspectHeader(vaultBytes)
        assertEquals(1, header.formatVersion)
        assertEquals("1.0.0", header.appVersion)
        assertEquals(10_000, header.appVersionCode)
        assertEquals(2, header.schemaVersion)
        assertEquals(VaultHeader.CIPHER_AES_256_GCM, header.cipher)
        assertEquals(VaultHeader.PAYLOAD_ENCODING_SQLITE3_RAW, header.payloadEncoding)
        assertEquals(65_536, header.kdf.memoryKiB)
        assertEquals(3, header.kdf.iterations)
        assertEquals(1, header.kdf.parallelism)
        assertEquals("99ca3f4389096ecc8be46e289d78f7e048977fe531af27fac0a652c430db7118", header.payloadSha256Hex)
    }

    @Test
    fun `frozen v3 vault fixture exposes valid canonical header with production Argon2id params`() {
        val dir = listOf(File("fixtures/vault"), File("../../fixtures/vault")).firstOrNull { it.isDirectory }
            ?: error("Could not locate fixtures/vault directory from ${File(".").absolutePath}")
        val vaultBytes = File(dir, "v3.vault").readBytes()

        val header = VaultCodec(kdf = CountingFakeKdf()).inspectHeader(vaultBytes)
        assertEquals(1, header.formatVersion)
        assertEquals("1.0", header.appVersion)
        assertEquals(10_000, header.appVersionCode)
        assertEquals(3, header.schemaVersion)
        assertEquals(VaultHeader.CIPHER_AES_256_GCM, header.cipher)
        assertEquals(VaultHeader.PAYLOAD_ENCODING_SQLITE3_RAW, header.payloadEncoding)
        assertEquals(65_536, header.kdf.memoryKiB)
        assertEquals(3, header.kdf.iterations)
        assertEquals(1, header.kdf.parallelism)
        assertEquals("75d91a550ae20fcbc467ef5ce3072b0ae75e7b45b902d565ab658b544049df4f", header.payloadSha256Hex)
    }

    @Test
    fun `frozen v10 vault fixture exposes valid canonical v2 streaming header with production Argon2id params`() {
        val dir = listOf(File("fixtures/vault"), File("../../fixtures/vault")).firstOrNull { it.isDirectory }
            ?: error("Could not locate fixtures/vault directory from ${File(".").absolutePath}")
        val vaultBytes = File(dir, "v10.vault").readBytes()

        val header = VaultCodec(kdf = CountingFakeKdf()).inspectHeader(vaultBytes)
        assertEquals(2, header.formatVersion)
        assertEquals("1.7", header.appVersion)
        assertEquals(10_700, header.appVersionCode)
        assertEquals(10, header.schemaVersion)
        assertEquals(VaultHeader.CIPHER_AES_256_GCM, header.cipher)
        assertEquals(VaultHeader.PAYLOAD_ENCODING_SQLITE3_RAW, header.payloadEncoding)
        assertEquals(65_536, header.chunkPlainSizeBytes)
        assertEquals(495_616L, header.payloadPlainSizeBytes)
        assertEquals(65_536, header.kdf.memoryKiB)
        assertEquals(3, header.kdf.iterations)
        assertEquals(1, header.kdf.parallelism)
        assertEquals("8c2e236be45644e7d62098152021e1839c3e974062ab34e9018ad7d37350a3fa", header.payloadSha256Hex)
    }

    @Test
    fun `frozen v11 vault fixture exposes valid canonical v2 streaming header with production Argon2id params`() {
        val dir = listOf(File("fixtures/vault"), File("../../fixtures/vault")).firstOrNull { it.isDirectory }
            ?: error("Could not locate fixtures/vault directory from ${File(".").absolutePath}")
        val vaultBytes = File(dir, "v11.vault").readBytes()

        val header = VaultCodec(kdf = CountingFakeKdf()).inspectHeader(vaultBytes)
        assertEquals(2, header.formatVersion)
        assertEquals("1.7", header.appVersion)
        assertEquals(10_700, header.appVersionCode)
        assertEquals(11, header.schemaVersion)
        assertEquals(VaultHeader.CIPHER_AES_256_GCM, header.cipher)
        assertEquals(VaultHeader.PAYLOAD_ENCODING_SQLITE3_RAW, header.payloadEncoding)
        assertEquals(65_536, header.chunkPlainSizeBytes)
        assertEquals(516_096L, header.payloadPlainSizeBytes)
        assertEquals(65_536, header.kdf.memoryKiB)
        assertEquals(3, header.kdf.iterations)
        assertEquals(1, header.kdf.parallelism)
        assertEquals("6a36d14615643d791febf683ae6360b257ed21c6fd78e2da6616817e36d7c307", header.payloadSha256Hex)
    }
}
