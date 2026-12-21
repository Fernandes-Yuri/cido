package br.com.jotta.core.vault.kdf

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Argon2IdPasswordKdfInstrumentedTest {
    private val kdf: PasswordKdf = Argon2IdPasswordKdf()
    private val salt = ByteArray(KdfParams.SALT_LENGTH_BYTES) { index -> (index + 1).toByte() }

    @Test
    fun deriveKey_isDeterministic_andSensitiveToPassword() {
        val params = KdfParams(memoryKiB = 8_192, iterations = 1, parallelism = 1)
        val passwordA = "synthetic-password-alpha".toByteArray(StandardCharsets.UTF_8)
        val passwordB = "synthetic-password-bravo".toByteArray(StandardCharsets.UTF_8)

        val keyA1 = kdf.deriveKey(passwordA, salt, params)
        val keyA2 = kdf.deriveKey(passwordA, salt, params)
        val keyB = kdf.deriveKey(passwordB, salt, params)

        assertEquals(32, keyA1.size)
        assertArrayEquals(keyA1, keyA2)
        assertFalse(keyA1.contentEquals(keyB))
    }

    @Test
    fun deriveKey_productionParams_succeedWithoutOom() {
        val password = "synthetic-production-param-check".toByteArray(StandardCharsets.UTF_8)
        val key = kdf.deriveKey(password, salt, KdfParams())

        assertEquals(32, key.size)
        assertTrue(key.any { it != 0.toByte() })
    }
}
