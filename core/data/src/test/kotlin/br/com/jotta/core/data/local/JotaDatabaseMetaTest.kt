package br.com.jotta.core.data.local

import org.junit.Assert.assertEquals
import org.junit.Test

class JotaDatabaseMetaTest {
    @Test
    fun `schema version starts at 1 with canonical database name`() {
        assertEquals(1, JotaDatabase.CURRENT_SCHEMA_VERSION)
        assertEquals("jota.db", JotaDatabase.DATABASE_NAME)
    }
}
