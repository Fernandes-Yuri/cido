package br.com.jotta.core.vault.kdf

import org.junit.Assert.assertEquals
import org.junit.Test

class KdfParamsTest {
    @Test
    fun `defaults match vault v1 specification`() {
        val params = KdfParams()
        assertEquals(65_536, params.memoryKiB)
        assertEquals(3, params.iterations)
        assertEquals(1, params.parallelism)
        assertEquals(32, params.outputLengthBytes)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects memory above defensive limit`() {
        KdfParams(memoryKiB = KdfParams.MAX_MEMORY_KIB + 1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects non-256-bit key length`() {
        KdfParams(outputLengthBytes = 16)
    }
}
