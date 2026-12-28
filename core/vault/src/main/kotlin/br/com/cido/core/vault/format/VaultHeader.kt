package br.com.cido.core.vault.format

import br.com.cido.core.vault.kdf.KdfParams

data class VaultKdfHeader(
    val algorithm: String = ALGORITHM_ARGON2ID,
    val version: Int = ARGON2_VERSION_19,
    val memoryKiB: Int = KdfParams.DEFAULT_MEMORY_KIB,
    val iterations: Int = KdfParams.DEFAULT_ITERATIONS,
    val parallelism: Int = KdfParams.DEFAULT_PARALLELISM,
) {
    fun toKdfParams(): KdfParams {
        if (algorithm != ALGORITHM_ARGON2ID) {
            throw VaultException.InvalidFormat("Algoritmo KDF não suportado: $algorithm")
        }
        if (version != ARGON2_VERSION_19) {
            throw VaultException.InvalidFormat("Versão Argon2id não suportada: $version")
        }
        return try {
            KdfParams(
                memoryKiB = memoryKiB,
                iterations = iterations,
                parallelism = parallelism,
                outputLengthBytes = KdfParams.DEFAULT_OUTPUT_LENGTH_BYTES,
            )
        } catch (e: IllegalArgumentException) {
            throw VaultException.InvalidFormat("Parâmetros KDF inválidos: ${e.message}", e)
        }
    }

    companion object {
        const val ALGORITHM_ARGON2ID = "ARGON2ID"
        const val ARGON2_VERSION_19 = 19

        fun fromKdfParams(params: KdfParams): VaultKdfHeader = VaultKdfHeader(
            algorithm = ALGORITHM_ARGON2ID,
            version = ARGON2_VERSION_19,
            memoryKiB = params.memoryKiB,
            iterations = params.iterations,
            parallelism = params.parallelism,
        )
    }
}

/**
 * Canonical unencrypted metadata header authenticated via AES-256-GCM AAD in `.vault` v1/v2.
 *
 * Uses a pure-Kotlin JSON serializer/parser (no `org.json.JSONObject`) so it runs identically on
 * JVM unit tests and Android runtime.
 */
data class VaultHeader(
    val formatVersion: Int = FORMAT_VERSION_V2,
    val appVersion: String,
    val appVersionCode: Int,
    val schemaVersion: Int,
    val createdAtEpochMs: Long,
    val kdf: VaultKdfHeader = VaultKdfHeader(),
    val cipher: String = CIPHER_AES_256_GCM,
    val payloadEncoding: String = PAYLOAD_ENCODING_SQLITE3_RAW,
    val payloadPlainSizeBytes: Long,
    val payloadSha256Hex: String,
    val chunkPlainSizeBytes: Int? = if (formatVersion == FORMAT_VERSION_V2) DEFAULT_CHUNK_PLAIN_SIZE_BYTES else null,
) {
    fun validate(): VaultHeader {
        when (formatVersion) {
            FORMAT_VERSION_V1 -> {
                if (chunkPlainSizeBytes != null) {
                    throw VaultException.InvalidFormat("Cabeçalho .vault v1 não deve definir chunkPlainSizeBytes.")
                }
            }
            FORMAT_VERSION_V2 -> {
                val chunk = chunkPlainSizeBytes
                    ?: throw VaultException.InvalidFormat("Campo chunkPlainSizeBytes obrigatório no .vault v2.")
                if (chunk !in MIN_CHUNK_PLAIN_SIZE_BYTES..MAX_CHUNK_PLAIN_SIZE_BYTES) {
                    throw VaultException.InvalidFormat(
                        "Campo chunkPlainSizeBytes fora do intervalo ($MIN_CHUNK_PLAIN_SIZE_BYTES..$MAX_CHUNK_PLAIN_SIZE_BYTES): $chunk",
                    )
                }
            }
            else -> throw VaultException.InvalidFormat("Versão do formato .vault não suportada: $formatVersion")
        }
        if (appVersion.isBlank()) {
            throw VaultException.InvalidFormat("Campo appVersion ausente ou vazio.")
        }
        if (appVersionCode < 0) {
            throw VaultException.InvalidFormat("Campo appVersionCode inválido: $appVersionCode")
        }
        if (schemaVersion < 1) {
            throw VaultException.InvalidFormat("Campo schemaVersion inválido: $schemaVersion")
        }
        if (createdAtEpochMs < 0L) {
            throw VaultException.InvalidFormat("Campo createdAtEpochMs inválido: $createdAtEpochMs")
        }
        kdf.toKdfParams()
        if (cipher != CIPHER_AES_256_GCM) {
            throw VaultException.InvalidFormat("Cifra .vault não suportada: $cipher")
        }
        if (payloadEncoding != PAYLOAD_ENCODING_SQLITE3_RAW) {
            throw VaultException.InvalidFormat("Codificação de payload não suportada: $payloadEncoding")
        }
        if (payloadPlainSizeBytes <= 0L) {
            throw VaultException.InvalidFormat("Campo payloadPlainSizeBytes inválido: $payloadPlainSizeBytes")
        }
        if (!SHA256_HEX_REGEX.matches(payloadSha256Hex)) {
            throw VaultException.InvalidFormat("Campo payloadSha256Hex inválido.")
        }
        return this
    }

    fun toCanonicalJson(): String = buildString {
        append('{')
        append("\"formatVersion\":").append(formatVersion).append(',')
        append("\"appVersion\":\"").append(escapeJson(appVersion)).append("\",")
        append("\"appVersionCode\":").append(appVersionCode).append(',')
        append("\"schemaVersion\":").append(schemaVersion).append(',')
        append("\"createdAtEpochMs\":").append(createdAtEpochMs).append(',')
        append("\"kdf\":{")
        append("\"algorithm\":\"").append(escapeJson(kdf.algorithm)).append("\",")
        append("\"version\":").append(kdf.version).append(',')
        append("\"memoryKiB\":").append(kdf.memoryKiB).append(',')
        append("\"iterations\":").append(kdf.iterations).append(',')
        append("\"parallelism\":").append(kdf.parallelism)
        append("},")
        append("\"cipher\":\"").append(escapeJson(cipher)).append("\",")
        append("\"payloadEncoding\":\"").append(escapeJson(payloadEncoding)).append("\",")
        append("\"payloadPlainSizeBytes\":").append(payloadPlainSizeBytes).append(',')
        if (formatVersion == FORMAT_VERSION_V2 && chunkPlainSizeBytes != null) {
            append("\"chunkPlainSizeBytes\":").append(chunkPlainSizeBytes).append(',')
        }
        append("\"payloadSha256Hex\":\"").append(escapeJson(payloadSha256Hex.lowercase())).append("\"")
        append('}')
    }

    companion object {
        const val FORMAT_VERSION_V1 = 1
        const val FORMAT_VERSION_V2 = 2
        const val DEFAULT_CHUNK_PLAIN_SIZE_BYTES = 65_536
        const val MIN_CHUNK_PLAIN_SIZE_BYTES = 4_096
        const val MAX_CHUNK_PLAIN_SIZE_BYTES = 1_048_576
        const val CIPHER_AES_256_GCM = "AES_256_GCM"
        const val PAYLOAD_ENCODING_SQLITE3_RAW = "SQLITE3_RAW"

        private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")

        fun fromJson(json: String): VaultHeader {
            val root = try {
                MinimalJsonParser(json).parseObject()
            } catch (e: IllegalArgumentException) {
                throw VaultException.InvalidFormat("Cabeçalho JSON inválido: ${e.message}", e)
            }
            val kdfObj = root["kdf"] as? Map<*, *>
                ?: throw VaultException.InvalidFormat("Objeto 'kdf' ausente no cabeçalho .vault.")

            val chunkSize = if (root.containsKey("chunkPlainSizeBytes")) {
                root.requireInt("chunkPlainSizeBytes")
            } else {
                null
            }

            val header = VaultHeader(
                formatVersion = root.requireInt("formatVersion"),
                appVersion = root.requireString("appVersion"),
                appVersionCode = root.requireInt("appVersionCode"),
                schemaVersion = root.requireInt("schemaVersion"),
                createdAtEpochMs = root.requireLong("createdAtEpochMs"),
                kdf = VaultKdfHeader(
                    algorithm = kdfObj.requireString("algorithm"),
                    version = kdfObj.requireInt("version"),
                    memoryKiB = kdfObj.requireInt("memoryKiB"),
                    iterations = kdfObj.requireInt("iterations"),
                    parallelism = kdfObj.requireInt("parallelism"),
                ),
                cipher = root.requireString("cipher"),
                payloadEncoding = root.requireString("payloadEncoding"),
                payloadPlainSizeBytes = root.requireLong("payloadPlainSizeBytes"),
                payloadSha256Hex = root.requireString("payloadSha256Hex").lowercase(),
                chunkPlainSizeBytes = chunkSize,
            )
            return header.validate()
        }

        private fun Map<*, *>.requireString(key: String): String {
            val value = this[key] as? String
                ?: throw VaultException.InvalidFormat("Campo string '$key' ausente ou inválido.")
            return value
        }

        private fun Map<*, *>.requireLong(key: String): Long {
            val value = this[key] as? Long
                ?: throw VaultException.InvalidFormat("Campo inteiro '$key' ausente ou inválido.")
            return value
        }

        private fun Map<*, *>.requireInt(key: String): Int {
            val value = requireLong(key)
            if (value !in Int.MIN_VALUE..Int.MAX_VALUE) {
                throw VaultException.InvalidFormat("Campo inteiro '$key' fora do intervalo: $value")
            }
            return value.toInt()
        }

        private fun escapeJson(value: String): String = buildString(value.length + 4) {
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) {
                        append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
                }
            }
        }
    }
}

/**
 * Tiny strict JSON parser for objects, strings, integers, booleans and nulls (no external deps).
 */
private class MinimalJsonParser(private val input: String) {
    private var pos = 0

    fun parseObject(): Map<String, Any?> {
        skipWhitespace()
        val obj = readObject()
        skipWhitespace()
        if (pos != input.length) {
            throw IllegalArgumentException("Trailing characters at position $pos")
        }
        return obj
    }

    private fun readObject(): Map<String, Any?> {
        expect('{')
        skipWhitespace()
        val map = LinkedHashMap<String, Any?>()
        if (peek() == '}') {
            pos++
            return map
        }
        while (true) {
            skipWhitespace()
            val key = readString()
            skipWhitespace()
            expect(':')
            skipWhitespace()
            map[key] = readValue()
            skipWhitespace()
            when (peek()) {
                ',' -> pos++
                '}' -> {
                    pos++
                    return map
                }
                else -> throw IllegalArgumentException("Expected ',' or '}' at position $pos")
            }
        }
    }

    private fun readValue(): Any? = when (peek()) {
        '{' -> readObject()
        '"' -> readString()
        't' -> readLiteral("true", true)
        'f' -> readLiteral("false", false)
        'n' -> readLiteral("null", null)
        '-', in '0'..'9' -> readInteger()
        else -> throw IllegalArgumentException("Unexpected character '${peek()}' at position $pos")
    }

    private fun readString(): String {
        expect('"')
        val sb = StringBuilder()
        while (pos < input.length) {
            val ch = input[pos++]
            when (ch) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= input.length) throw IllegalArgumentException("Unterminated escape")
                    val esc = input[pos++]
                    when (esc) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > input.length) throw IllegalArgumentException("Invalid unicode escape")
                            val hex = input.substring(pos, pos + 4)
                            sb.append(hex.toInt(16).toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                    }
                }
                else -> {
                    if (ch.code < 0x20) throw IllegalArgumentException("Unescaped control char")
                    sb.append(ch)
                }
            }
        }
        throw IllegalArgumentException("Unterminated string")
    }

    private fun readInteger(): Long {
        val start = pos
        if (peek() == '-') pos++
        if (pos >= input.length || !input[pos].isDigit()) {
            throw IllegalArgumentException("Invalid number at position $pos")
        }
        if (input[pos] == '0') {
            pos++
        } else {
            while (pos < input.length && input[pos].isDigit()) pos++
        }
        val next = peek()
        if (next == '.' || next == 'e' || next == 'E') {
            throw IllegalArgumentException("Floating-point numbers are not supported in VaultHeader")
        }
        return input.substring(start, pos).toLongOrNull()
            ?: throw IllegalArgumentException("Integer overflow at position $start")
    }

    private fun readLiteral(literal: String, value: Any?): Any? {
        if (!input.startsWith(literal, pos)) {
            throw IllegalArgumentException("Expected '$literal' at position $pos")
        }
        pos += literal.length
        return value
    }

    private fun skipWhitespace() {
        while (pos < input.length && (input[pos] == ' ' || input[pos] == '\t' || input[pos] == '\n' || input[pos] == '\r')) {
            pos++
        }
    }

    private fun expect(ch: Char) {
        if (peek() != ch) throw IllegalArgumentException("Expected '$ch' at position $pos")
        pos++
    }

    private fun peek(): Char? = if (pos < input.length) input[pos] else null
}
