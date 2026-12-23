package br.com.jotta.core.data.local

import org.junit.Assert.assertEquals
import org.junit.Test

class JotaDatabaseMetaTest {
    @Test
    fun `schema version is bumped to 4 with explicit Migration chain`() {
        assertEquals(4, JotaDatabase.CURRENT_SCHEMA_VERSION)
        assertEquals("jota.db", JotaDatabase.DATABASE_NAME)
        assertEquals(3, JotaMigrations.ALL.size)
        assertEquals(1, JotaMigrations.MIGRATION_1_2.startVersion)
        assertEquals(2, JotaMigrations.MIGRATION_1_2.endVersion)
        assertEquals(2, JotaMigrations.MIGRATION_2_3.startVersion)
        assertEquals(3, JotaMigrations.MIGRATION_2_3.endVersion)
        assertEquals(3, JotaMigrations.MIGRATION_3_4.startVersion)
        assertEquals(4, JotaMigrations.MIGRATION_3_4.endVersion)
    }
}
