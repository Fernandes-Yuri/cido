package br.com.jotta.core.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * Builds [JotaDatabase] backed by SQLCipher encryption from commit #1.
 */
object JotaDatabaseFactory {
    @Volatile
    private var nativeLoaded: Boolean = false

    fun ensureSqlCipherLoaded() {
        if (!nativeLoaded) {
            synchronized(this) {
                if (!nativeLoaded) {
                    System.loadLibrary("sqlcipher")
                    nativeLoaded = true
                }
            }
        }
    }

    fun open(
        context: Context,
        passphrase: ByteArray,
        databaseName: String = JotaDatabase.DATABASE_NAME,
    ): JotaDatabase {
        ensureSqlCipherLoaded()
        val factory = SupportOpenHelperFactory(passphrase.copyOf())
        return Room.databaseBuilder(
            context.applicationContext,
            JotaDatabase::class.java,
            databaseName,
        )
            .openHelperFactory(factory)
            // Keep a single SQLCipher connection (1x KDF keying per process lifetime) instead of
            // WAL multi-connection pooling, eliminating ~650ms/connection stalls on mid-range ARM.
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .addMigrations(*JotaMigrations.ALL)
            .addCallback(JotaDatabasePartialIndexCallback)
            .build()
    }
}
