package br.com.cido.core.vault.format

import br.com.cido.core.vault.kdf.Argon2IdPasswordKdf
import br.com.cido.core.vault.kdf.KdfParams
import br.com.cido.core.vault.kdf.PasswordKdf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class VaultEncodeResult(
    val vaultBytes: ByteArray,
    val header: VaultHeader,
    val vaultSha256Hex: String,
)

data class VaultStreamEncodeResult(
    val header: VaultHeader,
    val vaultSha256Hex: String,
    val vaultByteSize: Long,
)

data class VaultDecodeResult(
    val header: VaultHeader,
    val payloadPlainBytes: ByteArray,
)

/**
 * Encoder/decoder for binary `.vault` containers:
 *
 * - **v2 (default write format, `CIDOVLT\x02`):** streaming authenticated chunks (`64 KiB` plain
 *   by default) with per-chunk nonce (`baseNonce XOR uint64BE(chunkIndex)`) and per-chunk AAD
 *   (`headerAad || uint64BE(chunkIndex) || isFinal`), preventing tampering, truncation and chunk
 *   reordering while keeping heap usage constant (`O(chunkSize)`).
 * - **v1 (read-only backward compatibility, `CIDOVLT\x01` and `JOTAVLT\x01`):** single AES-256-GCM
 *   block authenticated over `headerAad`.
 */
class VaultCodec(
    private val kdf: PasswordKdf = Argon2IdPasswordKdf(),
    private val secureRandom: SecureRandom = SecureRandom(),
) {
    fun encode(
        payloadPlainBytes: ByteArray,
        password: CharArray,
        schemaVersion: Int,
        appVersion: String,
        appVersionCode: Int,
        kdfParams: KdfParams = KdfParams(),
        createdAtEpochMs: Long = System.currentTimeMillis(),
        enforcePasswordPolicy: Boolean = true,
        formatVersion: Int = VaultHeader.FORMAT_VERSION_V2,
        chunkPlainSizeBytes: Int = VaultHeader.DEFAULT_CHUNK_PLAIN_SIZE_BYTES,
    ): VaultEncodeResult {
        require(payloadPlainBytes.isNotEmpty()) { "payloadPlainBytes must not be empty" }
        val out = ByteArrayOutputStream(payloadPlainBytes.size + 512)
        val shaHex = sha256Hex(payloadPlainBytes)
        val streamResult = if (formatVersion == VaultHeader.FORMAT_VERSION_V1) {
            encodeV1(
                payloadPlainBytes = payloadPlainBytes,
                payloadSha256Hex = shaHex,
                vaultOutput = out,
                password = password,
                schemaVersion = schemaVersion,
                appVersion = appVersion,
                appVersionCode = appVersionCode,
                kdfParams = kdfParams,
                createdAtEpochMs = createdAtEpochMs,
                enforcePasswordPolicy = enforcePasswordPolicy,
            )
        } else {
            encodeStream(
                plainInput = ByteArrayInputStream(payloadPlainBytes),
                payloadPlainSizeBytes = payloadPlainBytes.size.toLong(),
                payloadSha256Hex = shaHex,
                vaultOutput = out,
                password = password,
                schemaVersion = schemaVersion,
                appVersion = appVersion,
                appVersionCode = appVersionCode,
                kdfParams = kdfParams,
                createdAtEpochMs = createdAtEpochMs,
                chunkPlainSizeBytes = chunkPlainSizeBytes,
                enforcePasswordPolicy = enforcePasswordPolicy,
            )
        }
        return VaultEncodeResult(
            vaultBytes = out.toByteArray(),
            header = streamResult.header,
            vaultSha256Hex = streamResult.vaultSha256Hex,
        )
    }

    /**
     * Streams plaintext from [plainInput] into [vaultOutput] as a `.vault v2` (`CIDOVLT\x02`)
     * container with constant `O(chunkPlainSizeBytes)` heap usage.
     */
    fun encodeStream(
        plainInput: InputStream,
        payloadPlainSizeBytes: Long,
        payloadSha256Hex: String,
        vaultOutput: OutputStream,
        password: CharArray,
        schemaVersion: Int,
        appVersion: String,
        appVersionCode: Int,
        kdfParams: KdfParams = KdfParams(),
        createdAtEpochMs: Long = System.currentTimeMillis(),
        chunkPlainSizeBytes: Int = VaultHeader.DEFAULT_CHUNK_PLAIN_SIZE_BYTES,
        enforcePasswordPolicy: Boolean = true,
    ): VaultStreamEncodeResult {
        if (enforcePasswordPolicy) {
            VaultPasswordPolicy.validateForExport(password)
        }
        require(password.isNotEmpty()) { "password must not be empty" }
        require(payloadPlainSizeBytes > 0L) { "payloadPlainSizeBytes must be positive" }

        val header = VaultHeader(
            formatVersion = VaultHeader.FORMAT_VERSION_V2,
            appVersion = appVersion,
            appVersionCode = appVersionCode,
            schemaVersion = schemaVersion,
            createdAtEpochMs = createdAtEpochMs,
            kdf = VaultKdfHeader.fromKdfParams(kdfParams),
            cipher = VaultHeader.CIPHER_AES_256_GCM,
            payloadEncoding = VaultHeader.PAYLOAD_ENCODING_SQLITE3_RAW,
            payloadPlainSizeBytes = payloadPlainSizeBytes,
            payloadSha256Hex = payloadSha256Hex.lowercase(),
            chunkPlainSizeBytes = chunkPlainSizeBytes,
        ).validate()

        val headerJsonBytes = header.toCanonicalJson().toByteArray(StandardCharsets.UTF_8)
        if (headerJsonBytes.size > MAX_HEADER_LENGTH_BYTES) {
            throw VaultException.InvalidFormat("Cabeçalho .vault excede o limite de $MAX_HEADER_LENGTH_BYTES bytes.")
        }

        val headerAad = buildAad(MAGIC_BYTES, headerJsonBytes)
        val salt = ByteArray(KdfParams.SALT_LENGTH_BYTES).also(secureRandom::nextBytes)
        val baseNonce = ByteArray(NONCE_LENGTH_BYTES).also(secureRandom::nextBytes)

        val vaultDigest = MessageDigest.getInstance("SHA-256")
        val plainDigest = MessageDigest.getInstance("SHA-256")
        var totalWritten = 0L

        fun emit(bytes: ByteArray, offset: Int = 0, len: Int = bytes.size) {
            vaultOutput.write(bytes, offset, len)
            vaultDigest.update(bytes, offset, len)
            totalWritten += len.toLong()
        }

        var passwordUtf8: ByteArray? = null
        var key32: ByteArray? = null
        val plainBuf = ByteArray(chunkPlainSizeBytes)
        val chunkAad = ByteArray(headerAad.size + CHUNK_INDEX_BYTES + 1)
        System.arraycopy(headerAad, 0, chunkAad, 0, headerAad.size)

        try {
            passwordUtf8 = encodeUtf8(password)
            key32 = kdf.deriveKey(passwordUtf8, salt, kdfParams)
            val keySpec = SecretKeySpec(key32, KEY_ALGORITHM)

            emit(headerAad)
            emit(salt)
            emit(baseNonce)

            val totalChunks = (payloadPlainSizeBytes + chunkPlainSizeBytes - 1L) / chunkPlainSizeBytes
            var remaining = payloadPlainSizeBytes
            for (chunkIndex in 0L until totalChunks) {
                val expectedPlainLen = minOf(chunkPlainSizeBytes.toLong(), remaining).toInt()
                val read = readExactInto(plainInput, plainBuf, expectedPlainLen)
                if (read != expectedPlainLen) {
                    throw VaultException.IntegrityCheckFailed(
                        "Stream de origem truncado no bloco $chunkIndex (esperado $expectedPlainLen bytes, lido $read).",
                    )
                }
                plainDigest.update(plainBuf, 0, expectedPlainLen)
                remaining -= expectedPlainLen.toLong()

                val isFinal = chunkIndex == totalChunks - 1L
                val chunkNonce = deriveChunkNonce(baseNonce, chunkIndex)
                writeChunkMetadata(chunkAad, headerAad.size, chunkIndex, isFinal)

                val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_LENGTH_BITS, chunkNonce))
                cipher.updateAAD(chunkAad)
                val encryptedChunk = cipher.doFinal(plainBuf, 0, expectedPlainLen)
                emit(encryptedChunk)
            }

            if (plainInput.read() != -1) {
                throw VaultException.IntegrityCheckFailed("Stream de origem contém bytes além de payloadPlainSizeBytes.")
            }

            val actualPlainSha = bytesToHex(plainDigest.digest())
            if (actualPlainSha != header.payloadSha256Hex.lowercase()) {
                throw VaultException.IntegrityCheckFailed("Checksum SHA-256 do payload de origem não confere.")
            }
        } finally {
            passwordUtf8?.fill(0)
            key32?.fill(0)
            plainBuf.fill(0)
            vaultOutput.flush()
        }

        return VaultStreamEncodeResult(
            header = header,
            vaultSha256Hex = bytesToHex(vaultDigest.digest()),
            vaultByteSize = totalWritten,
        )
    }

    private fun encodeV1(
        payloadPlainBytes: ByteArray,
        payloadSha256Hex: String,
        vaultOutput: OutputStream,
        password: CharArray,
        schemaVersion: Int,
        appVersion: String,
        appVersionCode: Int,
        kdfParams: KdfParams,
        createdAtEpochMs: Long,
        enforcePasswordPolicy: Boolean,
    ): VaultStreamEncodeResult {
        if (enforcePasswordPolicy) {
            VaultPasswordPolicy.validateForExport(password)
        }
        require(password.isNotEmpty()) { "password must not be empty" }

        val header = VaultHeader(
            formatVersion = VaultHeader.FORMAT_VERSION_V1,
            appVersion = appVersion,
            appVersionCode = appVersionCode,
            schemaVersion = schemaVersion,
            createdAtEpochMs = createdAtEpochMs,
            kdf = VaultKdfHeader.fromKdfParams(kdfParams),
            cipher = VaultHeader.CIPHER_AES_256_GCM,
            payloadEncoding = VaultHeader.PAYLOAD_ENCODING_SQLITE3_RAW,
            payloadPlainSizeBytes = payloadPlainBytes.size.toLong(),
            payloadSha256Hex = payloadSha256Hex.lowercase(),
            chunkPlainSizeBytes = null,
        ).validate()

        val headerJsonBytes = header.toCanonicalJson().toByteArray(StandardCharsets.UTF_8)
        if (headerJsonBytes.size > MAX_HEADER_LENGTH_BYTES) {
            throw VaultException.InvalidFormat("Cabeçalho .vault excede o limite de $MAX_HEADER_LENGTH_BYTES bytes.")
        }

        val aad = buildAad(MAGIC_BYTES_V1, headerJsonBytes)
        val salt = ByteArray(KdfParams.SALT_LENGTH_BYTES).also(secureRandom::nextBytes)
        val nonce = ByteArray(NONCE_LENGTH_BYTES).also(secureRandom::nextBytes)

        var passwordUtf8: ByteArray? = null
        var key32: ByteArray? = null
        val ciphertextAndTag = try {
            passwordUtf8 = encodeUtf8(password)
            key32 = kdf.deriveKey(passwordUtf8, salt, kdfParams)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key32, KEY_ALGORITHM), GCMParameterSpec(GCM_TAG_LENGTH_BITS, nonce))
            cipher.updateAAD(aad)
            cipher.doFinal(payloadPlainBytes)
        } finally {
            passwordUtf8?.fill(0)
            key32?.fill(0)
        }

        val digest = MessageDigest.getInstance("SHA-256")
        var totalWritten = 0L
        fun emit(bytes: ByteArray) {
            vaultOutput.write(bytes)
            digest.update(bytes)
            totalWritten += bytes.size.toLong()
        }
        emit(aad)
        emit(salt)
        emit(nonce)
        emit(ciphertextAndTag)
        vaultOutput.flush()

        return VaultStreamEncodeResult(
            header = header,
            vaultSha256Hex = bytesToHex(digest.digest()),
            vaultByteSize = totalWritten,
        )
    }

    fun inspectHeader(vaultBytes: ByteArray): VaultHeader {
        return parseHeaderSlice(ByteArrayInputStream(vaultBytes)).header
    }

    fun inspectHeader(inputStream: InputStream): VaultHeader {
        return parseHeaderSlice(inputStream).header
    }

    fun decode(
        vaultBytes: ByteArray,
        password: CharArray,
        maxSupportedSchemaVersion: Int,
    ): VaultDecodeResult {
        val out = ByteArrayOutputStream()
        val header = decodeStream(
            vaultInput = ByteArrayInputStream(vaultBytes),
            plainOutput = out,
            password = password,
            maxSupportedSchemaVersion = maxSupportedSchemaVersion,
        )
        return VaultDecodeResult(header = header, payloadPlainBytes = out.toByteArray())
    }

    /**
     * Reads and authenticates a `.vault` stream (v2 streaming chunks or legacy v1 single-block),
     * writing verified plaintext directly into [plainOutput]. Rejects future schemas BEFORE KDF.
     */
    fun decodeStream(
        vaultInput: InputStream,
        plainOutput: OutputStream,
        password: CharArray,
        maxSupportedSchemaVersion: Int,
    ): VaultHeader {
        require(password.isNotEmpty()) { "password must not be empty" }

        val parsed = parseHeaderSlice(vaultInput)
        val header = parsed.header

        // Reject future schemas BEFORE running expensive Argon2id derivation.
        if (header.schemaVersion > maxSupportedSchemaVersion) {
            throw VaultException.UnsupportedFutureSchema(
                vaultSchemaVersion = header.schemaVersion,
                appSchemaVersion = maxSupportedSchemaVersion,
            )
        }

        return when (parsed.magicVersion) {
            VaultHeader.FORMAT_VERSION_V2 -> {
                decodeV2Stream(parsed, vaultInput, plainOutput, password)
            }
            VaultHeader.FORMAT_VERSION_V1 -> {
                decodeV1Stream(parsed, vaultInput, plainOutput, password)
            }
            else -> throw VaultException.InvalidFormat("Versão magic desconhecida: ${parsed.magicVersion}")
        }
    }

    private fun decodeV2Stream(
        parsed: ParsedHeaderSlice,
        vaultInput: InputStream,
        plainOutput: OutputStream,
        password: CharArray,
    ): VaultHeader {
        val header = parsed.header
        val chunkSize = header.chunkPlainSizeBytes
            ?: throw VaultException.InvalidFormat("Campo chunkPlainSizeBytes ausente no .vault v2.")
        val salt = readExactBytesOrNull(vaultInput, KdfParams.SALT_LENGTH_BYTES)
            ?: throw VaultException.InvalidFormat("Arquivo .vault truncado no salt.")
        val baseNonce = readExactBytesOrNull(vaultInput, NONCE_LENGTH_BYTES)
            ?: throw VaultException.InvalidFormat("Arquivo .vault truncado no nonce.")
        val kdfParams = header.kdf.toKdfParams()

        val totalChunks = (header.payloadPlainSizeBytes + chunkSize - 1L) / chunkSize
        val chunkCipherBuf = ByteArray(chunkSize + GCM_TAG_LENGTH_BYTES)
        val chunkAad = ByteArray(parsed.aad.size + CHUNK_INDEX_BYTES + 1)
        System.arraycopy(parsed.aad, 0, chunkAad, 0, parsed.aad.size)
        val plainDigest = MessageDigest.getInstance("SHA-256")
        var totalPlainBytes = 0L

        var passwordUtf8: ByteArray? = null
        var key32: ByteArray? = null
        try {
            passwordUtf8 = encodeUtf8(password)
            key32 = kdf.deriveKey(passwordUtf8, salt, kdfParams)
            val keySpec = SecretKeySpec(key32, KEY_ALGORITHM)

            var remaining = header.payloadPlainSizeBytes
            for (chunkIndex in 0L until totalChunks) {
                val expectedPlainLen = minOf(chunkSize.toLong(), remaining).toInt()
                val expectedCipherLen = expectedPlainLen + GCM_TAG_LENGTH_BYTES
                val read = readExactInto(vaultInput, chunkCipherBuf, expectedCipherLen)
                if (read != expectedCipherLen) {
                    throw VaultException.InvalidPasswordOrTampered(
                        IllegalStateException("Bloco $chunkIndex truncado."),
                    )
                }

                val isFinal = chunkIndex == totalChunks - 1L
                val chunkNonce = deriveChunkNonce(baseNonce, chunkIndex)
                writeChunkMetadata(chunkAad, parsed.aad.size, chunkIndex, isFinal)

                val plainChunk = try {
                    val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
                    cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_LENGTH_BITS, chunkNonce))
                    cipher.updateAAD(chunkAad)
                    cipher.doFinal(chunkCipherBuf, 0, expectedCipherLen)
                } catch (e: GeneralSecurityException) {
                    throw VaultException.InvalidPasswordOrTampered(e)
                }

                try {
                    plainDigest.update(plainChunk)
                    plainOutput.write(plainChunk)
                    totalPlainBytes += plainChunk.size.toLong()
                    remaining -= plainChunk.size.toLong()
                } finally {
                    plainChunk.fill(0)
                }
            }

            if (vaultInput.read() != -1) {
                throw VaultException.InvalidPasswordOrTampered(
                    IllegalStateException("Bytes inesperados após o último bloco autenticado."),
                )
            }
        } finally {
            passwordUtf8?.fill(0)
            key32?.fill(0)
            chunkCipherBuf.fill(0)
            plainOutput.flush()
        }

        if (totalPlainBytes != header.payloadPlainSizeBytes) {
            throw VaultException.IntegrityCheckFailed(
                "Tamanho do payload divergente: esperado ${header.payloadPlainSizeBytes}, obtido $totalPlainBytes.",
            )
        }
        val actualSha = bytesToHex(plainDigest.digest())
        if (actualSha != header.payloadSha256Hex.lowercase()) {
            throw VaultException.IntegrityCheckFailed("Checksum SHA-256 do payload não confere.")
        }
        return header
    }

    private fun decodeV1Stream(
        parsed: ParsedHeaderSlice,
        vaultInput: InputStream,
        plainOutput: OutputStream,
        password: CharArray,
    ): VaultHeader {
        val header = parsed.header
        val salt = readExactBytesOrNull(vaultInput, KdfParams.SALT_LENGTH_BYTES)
            ?: throw VaultException.InvalidFormat("Arquivo .vault truncado no salt.")
        val nonce = readExactBytesOrNull(vaultInput, NONCE_LENGTH_BYTES)
            ?: throw VaultException.InvalidFormat("Arquivo .vault truncado no nonce.")
        val ciphertextAndTag = vaultInput.readBytes()
        if (ciphertextAndTag.size < GCM_TAG_LENGTH_BYTES) {
            throw VaultException.InvalidFormat("Arquivo .vault truncado no bloco criptografado.")
        }
        val kdfParams = header.kdf.toKdfParams()

        var passwordUtf8: ByteArray? = null
        var key32: ByteArray? = null
        val plainBytes = try {
            passwordUtf8 = encodeUtf8(password)
            key32 = kdf.deriveKey(passwordUtf8, salt, kdfParams)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key32, KEY_ALGORITHM), GCMParameterSpec(GCM_TAG_LENGTH_BITS, nonce))
            cipher.updateAAD(parsed.aad)
            cipher.doFinal(ciphertextAndTag)
        } catch (e: GeneralSecurityException) {
            throw VaultException.InvalidPasswordOrTampered(e)
        } finally {
            passwordUtf8?.fill(0)
            key32?.fill(0)
        }

        try {
            if (plainBytes.size.toLong() != header.payloadPlainSizeBytes) {
                throw VaultException.IntegrityCheckFailed(
                    "Tamanho do payload divergente: esperado ${header.payloadPlainSizeBytes}, obtido ${plainBytes.size}.",
                )
            }
            val actualSha = sha256Hex(plainBytes)
            if (actualSha != header.payloadSha256Hex.lowercase()) {
                throw VaultException.IntegrityCheckFailed("Checksum SHA-256 do payload não confere.")
            }
            plainOutput.write(plainBytes)
            plainOutput.flush()
        } finally {
            plainBytes.fill(0)
        }
        return header
    }

    private data class ParsedHeaderSlice(
        val magicVersion: Int,
        val aad: ByteArray,
        val header: VaultHeader,
    )

    private fun parseHeaderSlice(inputStream: InputStream): ParsedHeaderSlice {
        val magic = readExactBytesOrNull(inputStream, MAGIC_BYTES.size)
            ?: throw VaultException.InvalidFormat("Arquivo .vault truncado no magic.")
        val magicVersion = resolveMagicVersion(magic)

        val headerLenBytes = readExactBytesOrNull(inputStream, HEADER_LENGTH_FIELD_BYTES)
            ?: throw VaultException.InvalidFormat("Arquivo .vault truncado no header_len.")
        val headerLen = parseHeaderLength(headerLenBytes)
        val headerJsonBytes = readExactBytesOrNull(inputStream, headerLen)
            ?: throw VaultException.InvalidFormat("Arquivo .vault truncado no header_json.")
        val header = VaultHeader.fromJson(String(headerJsonBytes, StandardCharsets.UTF_8))

        if (header.formatVersion != magicVersion) {
            throw VaultException.InvalidPasswordOrTampered(
                IllegalStateException("Magic v$magicVersion diverge do cabeçalho formatVersion=${header.formatVersion}."),
            )
        }

        val aad = buildAad(magic, headerJsonBytes)
        return ParsedHeaderSlice(magicVersion = magicVersion, aad = aad, header = header)
    }

    private fun resolveMagicVersion(magic: ByteArray): Int = when {
        magic.contentEquals(MAGIC_BYTES) -> VaultHeader.FORMAT_VERSION_V2
        magic.contentEquals(MAGIC_BYTES_V1) || magic.contentEquals(LEGACY_MAGIC_BYTES_V1) -> VaultHeader.FORMAT_VERSION_V1
        else -> throw VaultException.InvalidFormat("Assinatura magic inválida (arquivo não é um .vault suportado).")
    }

    private fun parseHeaderLength(bytes: ByteArray): Int {
        val value = ((bytes[0].toLong() and 0xFF) shl 24) or
            ((bytes[1].toLong() and 0xFF) shl 16) or
            ((bytes[2].toLong() and 0xFF) shl 8) or
            (bytes[3].toLong() and 0xFF)
        if (value <= 0L || value > MAX_HEADER_LENGTH_BYTES.toLong()) {
            throw VaultException.InvalidFormat("header_len inválido: $value (limite: $MAX_HEADER_LENGTH_BYTES).")
        }
        return value.toInt()
    }

    private fun buildAad(magic: ByteArray, headerJsonBytes: ByteArray): ByteArray {
        val len = headerJsonBytes.size
        val aad = ByteArray(magic.size + HEADER_LENGTH_FIELD_BYTES + len)
        System.arraycopy(magic, 0, aad, 0, magic.size)
        aad[magic.size] = ((len ushr 24) and 0xFF).toByte()
        aad[magic.size + 1] = ((len ushr 16) and 0xFF).toByte()
        aad[magic.size + 2] = ((len ushr 8) and 0xFF).toByte()
        aad[magic.size + 3] = (len and 0xFF).toByte()
        System.arraycopy(headerJsonBytes, 0, aad, magic.size + HEADER_LENGTH_FIELD_BYTES, len)
        return aad
    }

    private fun deriveChunkNonce(baseNonce: ByteArray, chunkIndex: Long): ByteArray {
        val nonce = baseNonce.copyOf()
        for (i in 0 until 8) {
            val shift = (7 - i) * 8
            nonce[4 + i] = (nonce[4 + i].toInt() xor ((chunkIndex ushr shift) and 0xFFL).toInt()).toByte()
        }
        return nonce
    }

    private fun writeChunkMetadata(targetAad: ByteArray, offset: Int, chunkIndex: Long, isFinal: Boolean) {
        for (i in 0 until 8) {
            val shift = (7 - i) * 8
            targetAad[offset + i] = ((chunkIndex ushr shift) and 0xFFL).toByte()
        }
        targetAad[offset + 8] = if (isFinal) 1 else 0
    }

    private fun encodeUtf8(password: CharArray): ByteArray {
        val encoder = StandardCharsets.UTF_8.newEncoder()
        val byteBuffer: ByteBuffer = encoder.encode(CharBuffer.wrap(password))
        val out = ByteArray(byteBuffer.remaining())
        byteBuffer.get(out)
        if (byteBuffer.hasArray()) {
            byteBuffer.array().fill(0)
        }
        return out
    }

    private fun readExactBytesOrNull(inputStream: InputStream, count: Int): ByteArray? {
        val buffer = ByteArray(count)
        return if (readExactInto(inputStream, buffer, count) == count) buffer else null
    }

    private fun readExactInto(inputStream: InputStream, buffer: ByteArray, count: Int): Int {
        var offset = 0
        while (offset < count) {
            val read = inputStream.read(buffer, offset, count - offset)
            if (read == -1) break
            offset += read
        }
        return offset
    }

    companion object {
        val MAGIC_BYTES: ByteArray = "CIDOVLT\u0002".toByteArray(StandardCharsets.US_ASCII)
        val MAGIC_BYTES_V1: ByteArray = "CIDOVLT\u0001".toByteArray(StandardCharsets.US_ASCII)
        private val LEGACY_MAGIC_BYTES_V1: ByteArray = "JOTAVLT\u0001".toByteArray(StandardCharsets.US_ASCII)
        const val HEADER_LENGTH_FIELD_BYTES = 4
        const val MAX_HEADER_LENGTH_BYTES = 65_536
        const val NONCE_LENGTH_BYTES = 12
        const val CHUNK_INDEX_BYTES = 8
        const val GCM_TAG_LENGTH_BITS = 128
        const val GCM_TAG_LENGTH_BYTES = 16
        private const val KEY_ALGORITHM = "AES"
        private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"

        private val FILE_NAME_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT)
            .withZone(ZoneOffset.UTC)

        fun sha256Hex(bytes: ByteArray): String =
            bytesToHex(MessageDigest.getInstance("SHA-256").digest(bytes))

        fun bytesToHex(digest: ByteArray): String = buildString(digest.size * 2) {
            for (byte in digest) {
                val v = byte.toInt() and 0xFF
                append("0123456789abcdef"[v ushr 4])
                append("0123456789abcdef"[v and 0x0F])
            }
        }

        fun suggestedVaultFileName(
            schemaVersion: Int,
            epochMs: Long = System.currentTimeMillis(),
        ): String {
            val stamp = FILE_NAME_TIME_FORMAT.format(Instant.ofEpochMilli(epochMs))
            return "cido-$stamp-v$schemaVersion.vault"
        }
    }
}
