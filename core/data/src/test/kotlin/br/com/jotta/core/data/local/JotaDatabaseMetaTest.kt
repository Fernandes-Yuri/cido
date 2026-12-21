package br.com.jotta.core.data.local

import org.junit.Assert.assertEquals
import org.junit.Test

class JotaDatabaseMetaTest {
    @Test
    fun `schema version is bumped to 2 with explicit Migration(1,2)`() {
        assertEquals(2, JotaDatabase.CURRENT_SCHEMA_VERSION)
        assertEquals("jota.db", JotaDatabase.DATABASE_NAME)
        assertEquals(1, JotaMigrations.ALL.size)
        assertEquals(1, JotaMigrations.MIGRATION_1_2.startVersion)
        assertEquals(2, JotaMigrations.MIGRATION_1_2.endVersion)
    }
}
