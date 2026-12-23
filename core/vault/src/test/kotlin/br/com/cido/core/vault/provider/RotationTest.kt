package br.com.cido.core.vault.provider

import org.junit.Assert.assertEquals
import org.junit.Test

class RotationTest {
    @Test
    fun keepsManualAndNewestFive() {
        val files = (1..7).map {
            val prefix = if (it % 2 == 0) "jota" else "cido"
            BackupRemoteRef("$it", "$prefix-auto-${1700000000000L + it}.vault")
        }
        val manual = listOf(BackupRemoteRef("a", "jota-v3.vault"), BackupRemoteRef("b", "cido-auto-copy.vault"))
        assertEquals(listOf("2", "1"), expiredAutomatic(files + manual).map { it.id })
        assertEquals(emptyList<BackupRemoteRef>(), expiredAutomatic(files.take(5) + manual))
    }
}
