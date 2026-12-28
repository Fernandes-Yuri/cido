package br.com.cido.core.data.local

import org.junit.Assert.assertEquals
import org.junit.Test

class CidoDatabaseMetaTest {
    @Test
    fun `schema version is bumped to 11 with explicit Migration chain`() {
        assertEquals(11, CidoDatabase.CURRENT_SCHEMA_VERSION)
        assertEquals("cido.db", CidoDatabase.DATABASE_NAME)
        assertEquals(10, CidoMigrations.ALL.size)
        assertEquals(1, CidoMigrations.MIGRATION_1_2.startVersion)
        assertEquals(2, CidoMigrations.MIGRATION_1_2.endVersion)
        assertEquals(2, CidoMigrations.MIGRATION_2_3.startVersion)
        assertEquals(3, CidoMigrations.MIGRATION_2_3.endVersion)
        assertEquals(3, CidoMigrations.MIGRATION_3_4.startVersion)
        assertEquals(4, CidoMigrations.MIGRATION_3_4.endVersion)
        assertEquals(4, CidoMigrations.MIGRATION_4_5.startVersion)
        assertEquals(5, CidoMigrations.MIGRATION_4_5.endVersion)
        assertEquals(5, CidoMigrations.MIGRATION_5_6.startVersion)
        assertEquals(6, CidoMigrations.MIGRATION_5_6.endVersion)
        assertEquals(6, CidoMigrations.MIGRATION_6_7.startVersion)
        assertEquals(7, CidoMigrations.MIGRATION_6_7.endVersion)
        assertEquals(7, CidoMigrations.MIGRATION_7_8.startVersion)
        assertEquals(8, CidoMigrations.MIGRATION_7_8.endVersion)
        assertEquals(8, CidoMigrations.MIGRATION_8_9.startVersion)
        assertEquals(9, CidoMigrations.MIGRATION_8_9.endVersion)
        assertEquals(9, CidoMigrations.MIGRATION_9_10.startVersion)
        assertEquals(10, CidoMigrations.MIGRATION_9_10.endVersion)
        assertEquals(10, CidoMigrations.MIGRATION_10_11.startVersion)
        assertEquals(11, CidoMigrations.MIGRATION_10_11.endVersion)
    }
}
