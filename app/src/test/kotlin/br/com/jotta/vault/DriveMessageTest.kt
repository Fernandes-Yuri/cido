package br.com.jotta.vault

import org.junit.Assert.assertTrue
import org.junit.Test

class DriveMessageTest {
    @Test
    fun preservesStatusCode() {
        listOf(10, 16, 12500, 12501, 7, 42).forEach {
            assertTrue(authorizationMessage(it).contains("(código $it)"))
        }
    }
}
