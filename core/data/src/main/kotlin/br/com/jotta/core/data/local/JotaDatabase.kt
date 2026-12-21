package br.com.jotta.core.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import br.com.jotta.core.data.local.dao.LocalProfileDao
import br.com.jotta.core.data.local.entity.LocalProfileEntity

/**
 * Primary encrypted Room database for Jota.
 *
 * Schema export is mandatory from commit #1. Destructive migration fallbacks are strictly
 * prohibited; every future schema bump must ship with an explicit Migration, exported JSON
 * under core/data/schemas/, and a SQLCipher-backed MigrationTestHelper test.
 */
@Database(
    entities = [
        LocalProfileEntity::class,
    ],
    version = JotaDatabase.CURRENT_SCHEMA_VERSION,
    exportSchema = true,
)
abstract class JotaDatabase : RoomDatabase() {
    abstract fun localProfileDao(): LocalProfileDao

    companion object {
        const val DATABASE_NAME = "jota.db"
        const val CURRENT_SCHEMA_VERSION = 1
    }
}
