package br.com.jotta.core.vault.kdf

/**
 * Cryptographic parameters for deriving the 32-byte `.vault` encryption key.
 *
 * Defaults match the `.vault` v1 specification: Argon2id v19, 64 MiB, 3 iterations, parallelism 1.
 */
data class KdfParams(
    val memoryKiB: Int = DEFAULT_MEMORY_KIB,
    val iterations: Int = DEFAULT_ITERATIONS,
    val parallelism: Int = DEFAULT_PARALLELISM,
    val outputLengthBytes: Int = DEFAULT_OUTPUT_LENGTH_BYTES,
) {
    init {
        require(memoryKiB in MIN_MEMORY_KIB..MAX_MEMORY_KIB) {
            "memoryKiB must be between $MIN_MEMORY_KIB and $MAX_MEMORY_KIB"
        }
        require(iterations in 1..MAX_ITERATIONS) {
            "iterations must be between 1 and $MAX_ITERATIONS"
        }
        require(parallelism in 1..MAX_PARALLELISM) {
            "parallelism must be between 1 and $MAX_PARALLELISM"
        }
        require(outputLengthBytes == DEFAULT_OUTPUT_LENGTH_BYTES) {
            "outputLengthBytes must be $DEFAULT_OUTPUT_LENGTH_BYTES"
        }
    }

    companion object {
        const val MIN_MEMORY_KIB = 8
        const val DEFAULT_MEMORY_KIB = 65_536
        const val MAX_MEMORY_KIB = 262_144
        const val DEFAULT_ITERATIONS = 3
        const val MAX_ITERATIONS = 16
        const val DEFAULT_PARALLELISM = 1
        const val MAX_PARALLELISM = 8
        const val DEFAULT_OUTPUT_LENGTH_BYTES = 32
        const val SALT_LENGTH_BYTES = 16
    }
}

/**
 * Abstraction over the password-based KDF used by `.vault`.
 *
 * Keeps the third-party Argon2id implementation strictly encapsulated inside `:core:vault`.
 */
interface PasswordKdf {
    fun deriveKey(
        passwordUtf8: ByteArray,
        salt: ByteArray,
        params: KdfParams = KdfParams(),
    ): ByteArray
}
