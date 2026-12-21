package br.com.jotta.core.vault.kdf

import com.lambdapioneer.argon2kt.Argon2Kt
import com.lambdapioneer.argon2kt.Argon2Mode
import com.lambdapioneer.argon2kt.Argon2Version

/**
 * [PasswordKdf] backed by `com.lambdapioneer.argon2kt:argon2kt:1.6.0` (OPEN-03).
 */
class Argon2IdPasswordKdf(
    private val argon2Provider: () -> Argon2Kt = { Argon2Kt() },
) : PasswordKdf {
    private val argon2: Argon2Kt by lazy(argon2Provider)

    override fun deriveKey(
        passwordUtf8: ByteArray,
        salt: ByteArray,
        params: KdfParams,
    ): ByteArray {
        require(passwordUtf8.isNotEmpty()) { "passwordUtf8 must not be empty" }
        require(salt.size >= KdfParams.SALT_LENGTH_BYTES) {
            "salt must be at least ${KdfParams.SALT_LENGTH_BYTES} bytes"
        }

        val result = argon2.hash(
            mode = Argon2Mode.ARGON2_ID,
            password = passwordUtf8,
            salt = salt,
            tCostInIterations = params.iterations,
            mCostInKibibyte = params.memoryKiB,
            parallelism = params.parallelism,
            hashLengthInBytes = params.outputLengthBytes,
            version = Argon2Version.V13,
        )
        return result.rawHashAsByteArray().copyOf()
    }
}
