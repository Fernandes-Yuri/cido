package br.com.jotta.core.vault.format

import br.com.jotta.core.vault.kdf.Argon2IdPasswordKdf
import br.com.jotta.core.vault.kdf.KdfParams
import br.com.jotta.core.vault.kdf.PasswordKdf
import java.io.ByteArrayOutputStream
import java.io.InputStream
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

data class VaultDecodeResult(
    val header: VaultHeader,
    val payloadPlainBytes: ByteArray,
)

/**
 * Encoder/decoder for the binary `.vault` v1 format:
 * `magic (8 B: "JOTAVLT\x01") || header_len (uint32 BE) || header_json (UTF-8) || salt (16 B) || nonce (12 B) || ciphertext+tag`.
 *
 * The entire prefix `magic || header_len || header_json` is authenticated as AES-256-GCM AAD.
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
    ): VaultEncodeResult {
        if (enforcePasswordPolicy) {
            VaultPasswordPolicy.validateForExport(password)
        }
        require(password.isNotEmpty()) { "password must not be empty" }
        require(payloadPlainBytes.isNotEmpty()) { "payloadPlainBytes must not be empty" }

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
            payloadSha256Hex = sha256Hex(payloadPlainBytes),
        ).validate()

        val headerJsonBytes = header.toCanonicalJson().toByteArray(StandardCharsets.UTF_8)
        if (headerJsonBytes.size > MAX_HEADER_LENGTH_BYTES) {
            throw VaultException.InvalidFormat("Cabeçalho .vault excede o limite de $MAX_HEADER_LENGTH_BYTES bytes.")
        }

        val aad = buildAad(headerJsonBytes)
        val salt = ByteArray(KdfParams.SALT_LENGTH_BYTES).also(secureRandom::nextBytes)
        val nonce = ByteArray(NONCE_LENGTH_BYTES).also(secureRandom::nextBytes)

        var passwordUtf8: ByteArray? = null
        var key32: ByteArray? = null
        val ciphertextAndTag = try {
            passwordUtf8 = encodeUtf8(password)
            key32 = kdf.deriveKey(passwordUtf8, salt, kdfParams)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            val keySpec = SecretKeySpec(key32, KEY_ALGORITHM)
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_LENGTH_BITS, nonce))
            cipher.updateAAD(aad)
            cipher.doFinal(payloadPlainBytes)
        } finally {
            passwordUtf8?.fill(0)
            key32?.fill(0)
        }

        val output = ByteArrayOutputStream(aad.size + salt.size + nonce.size + ciphertextAndTag.size)
        output.write(aad)
        output.write(salt)
        output.write(nonce)
        output.write(ciphertextAndTag)
        val vaultBytes = output.toByteArray()

        return VaultEncodeResult(
            vaultBytes = vaultBytes,
            header = header,
            vaultSha256Hex = sha256Hex(vaultBytes),
        )
    }

    fun inspectHeader(vaultBytes: ByteArray): VaultHeader {
        return parseHeaderSlice(vaultBytes).header
    }

    fun inspectHeader(inputStream: InputStream): VaultHeader {
        val magic = readExactBytes(inputStream, MAGIC_BYTES.size, "Arquivo .vault truncado no magic.")
        verifyMagic(magic)
        val headerLenBytes = readExactBytes(inputStream, HEADER_LENGTH_FIELD_BYTES, "Arquivo .vault truncado no header_len.")
        val headerLen = parseHeaderLength(headerLenBytes)
        val headerJsonBytes = readExactBytes(inputStream, headerLen, "Arquivo .vault truncado no header_json.")
        val headerJson = String(headerJsonBytes, StandardCharsets.UTF_8)
        return VaultHeader.fromJson(headerJson)
    }

    fun decode(
        vaultBytes: ByteArray,
        password: CharArray,
        maxSupportedSchemaVersion: Int,
    ): VaultDecodeResult {
        require(password.isNotEmpty()) { "password must not be empty" }

        val parsed = parseHeaderSlice(vaultBytes)
        val header = parsed.header

        // Reject future schemas BEFORE running expensive Argon2id derivation.
        if (header.schemaVersion > maxSupportedSchemaVersion) {
            throw VaultException.UnsupportedFutureSchema(
                vaultSchemaVersion = header.schemaVersion,
                appSchemaVersion = maxSupportedSchemaVersion,
            )
        }

        val aadEnd = parsed.aad.size
        val minRemaining = KdfParams.SALT_LENGTH_BYTES + NONCE_LENGTH_BYTES + GCM_TAG_LENGTH_BYTES
        if (vaultBytes.size - aadEnd < minRemaining) {
            throw VaultException.InvalidFormat("Arquivo .vault truncado no bloco criptografado.")
        }

        val saltStart = aadEnd
        val nonceStart = saltStart + KdfParams.SALT_LENGTH_BYTES
        val cipherStart = nonceStart + NONCE_LENGTH_BYTES

        val salt = vaultBytes.copyOfRange(saltStart, nonceStart)
        val nonce = vaultBytes.copyOfRange(nonceStart, cipherStart)
        val ciphertextAndTag = vaultBytes.copyOfRange(cipherStart, vaultBytes.size)
        val kdfParams = header.kdf.toKdfParams()

        var passwordUtf8: ByteArray? = null
        var key32: ByteArray? = null
        val plainBytes = try {
            passwordUtf8 = encodeUtf8(password)
            key32 = kdf.deriveKey(passwordUtf8, salt, kdfParams)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            val keySpec = SecretKeySpec(key32, KEY_ALGORITHM)
            cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_LENGTH_BITS, nonce))
            cipher.updateAAD(parsed.aad)
            cipher.doFinal(ciphertextAndTag)
        } catch (e: GeneralSecurityException) {
            throw VaultException.InvalidPasswordOrTampered(e)
        } finally {
            passwordUtf8?.fill(0)
            key32?.fill(0)
        }

        if (plainBytes.size.toLong() != header.payloadPlainSizeBytes) {
            plainBytes.fill(0)
            throw VaultException.IntegrityCheckFailed(
                "Tamanho do payload divergente: esperado ${header.payloadPlainSizeBytes}, obtido ${plainBytes.size}.",
            )
        }
        val actualSha = sha256Hex(plainBytes)
        if (actualSha != header.payloadSha256Hex.lowercase()) {
            plainBytes.fill(0)
            throw VaultException.IntegrityCheckFailed("Checksum SHA-256 do payload não confere.")
        }

        return VaultDecodeResult(header = header, payloadPlainBytes = plainBytes)
    }

    private data class ParsedHeaderSlice(
        val aad: ByteArray,
        val header: VaultHeader,
    )

    private fun parseHeaderSlice(vaultBytes: ByteArray): ParsedHeaderSlice {
        val prefixSize = MAGIC_BYTES.size + HEADER_LENGTH_FIELD_BYTES
        if (vaultBytes.size < prefixSize) {
            throw VaultException.InvalidFormat("Arquivo .vault muito pequeno ou truncado.")
        }
        val magic = vaultBytes.copyOfRange(0, MAGIC_BYTES.size)
        verifyMagic(magic)

        val headerLenBytes = vaultBytes.copyOfRange(MAGIC_BYTES.size, prefixSize)
        val headerLen = parseHeaderLength(headerLenBytes)
        val aadEnd = prefixSize + headerLen
        if (vaultBytes.size < aadEnd) {
            throw VaultException.InvalidFormat("Arquivo .vault truncado no cabeçalho JSON.")
        }

        val aad = vaultBytes.copyOfRange(0, aadEnd)
        val headerJsonBytes = vaultBytes.copyOfRange(prefixSize, aadEnd)
        val header = VaultHeader.fromJson(String(headerJsonBytes, StandardCharsets.UTF_8))
        return ParsedHeaderSlice(aad = aad, header = header)
    }

    private fun verifyMagic(magic: ByteArray) {
        if (!magic.contentEquals(MAGIC_BYTES)) {
            throw VaultException.InvalidFormat("Assinatura magic inválida (arquivo não é um .vault v1).")
        }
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

    private fun buildAad(headerJsonBytes: ByteArray): ByteArray {
        val len = headerJsonBytes.size
        val aad = ByteArray(MAGIC_BYTES.size + HEADER_LENGTH_FIELD_BYTES + len)
        System.arraycopy(MAGIC_BYTES, 0, aad, 0, MAGIC_BYTES.size)
        aad[MAGIC_BYTES.size] = ((len ushr 24) and 0xFF).toByte()
        aad[MAGIC_BYTES.size + 1] = ((len ushr 16) and 0xFF).toByte()
        aad[MAGIC_BYTES.size + 2] = ((len ushr 8) and 0xFF).toByte()
        aad[MAGIC_BYTES.size + 3] = (len and 0xFF).toByte()
        System.arraycopy(headerJsonBytes, 0, aad, MAGIC_BYTES.size + HEADER_LENGTH_FIELD_BYTES, len)
        return aad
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

    private fun readExactBytes(inputStream: InputStream, count: Int, errorMessage: String): ByteArray {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = inputStream.read(buffer, offset, count - offset)
            if (read == -1) {
                throw VaultException.InvalidFormat(errorMessage)
            }
            offset += read
        }
        return buffer
    }

    companion object {
        val MAGIC_BYTES: ByteArray = byteArrayOf(
            'J'.code.toByte(),
            'O'.code.toByte(),
            'T'.code.toByte(),
            'A'.code.toByte(),
            'V'.code.toByte(),
            'L'.code.toByte(),
            'T'.code.toByte(),
            0x01,
        )
        const val HEADER_LENGTH_FIELD_BYTES = 4
        const val MAX_HEADER_LENGTH_BYTES = 65_536
        const val NONCE_LENGTH_BYTES = 12
        const val GCM_TAG_LENGTH_BITS = 128
        const val GCM_TAG_LENGTH_BYTES = 16
        private const val KEY_ALGORITHM = "AES"
        private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"

        private val FILE_NAME_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT)
            .withZone(ZoneOffset.UTC)

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return buildString(digest.size * 2) {
                for (byte in digest) {
                    val v = byte.toInt() and 0xFF
                    append("0123456789abcdef"[v ushr 4])
                    append("0123456789abcdef"[v and 0x0F])
                }
            }
        }

        fun suggestedVaultFileName(
            schemaVersion: Int,
            epochMs: Long = System.currentTimeMillis(),
        ): String {
            val stamp = FILE_NAME_TIME_FORMAT.format(Instant.ofEpochMilli(epochMs))
            return "jota-$stamp-v$schemaVersion.vault"
        }
    }
}
