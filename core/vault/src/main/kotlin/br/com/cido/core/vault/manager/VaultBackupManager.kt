package br.com.cido.core.vault.manager

import android.content.Context
import android.database.sqlite.SQLiteDatabase as PlatformSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.entity.BackupHistoryEntity
import br.com.cido.core.domain.model.BackupDestination
import br.com.cido.core.domain.model.BackupOperation
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.vault.format.VaultCodec
import br.com.cido.core.vault.format.VaultException
import br.com.cido.core.vault.format.VaultHeader
import br.com.cido.core.vault.format.VaultPasswordPolicy
import br.com.cido.core.vault.kdf.KdfParams
import br.com.cido.core.vault.provider.BackupProvider
import br.com.cido.core.vault.provider.BackupWriteResult
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SQLiteDatabase as CipherSQLiteDatabase

data class VaultExportResult(
    val header: VaultHeader,
    val writeResult: BackupWriteResult,
    val vaultSha256Hex: String,
)

data class VaultRestorePreview(
    val header: VaultHeader,
    val transactionCount: Int,
    val accountCount: Int,
    val categoryCount: Int,
    val requiresSchemaMigration: Boolean,
    val shoppingSessionCount: Int = 0,
    val shoppingItemCount: Int = 0,
    val budgetCount: Int = 0,
    val goalCount: Int = 0,
    val allowlistCount: Int = 0,
    val installmentPlanCount: Int = 0,
    val installmentEntryCount: Int = 0,
    val recurringBillCount: Int = 0,
    val recurringOccurrenceCount: Int = 0,
)

class PreparedVaultRestore internal constructor(
    val preview: VaultRestorePreview,
    internal val stagingDir: File,
    internal val plainFile: File,
    val vaultSha256Hex: String,
) : Closeable {
    override fun close() {
        stagingDir.deleteRecursively()
    }
}

data class VaultRestoreResult(
    val preview: VaultRestorePreview,
    val restoredSchemaVersion: Int,
    val vaultSha256Hex: String,
)

/**
 * Coordinates consistent `.vault` exports and the 7-step staging/rollback restore protocol.
 *
 * All temporary plaintext SQLite snapshots live strictly under [Context.getNoBackupFilesDir] and
 * are deleted in `finally`.
 */
class VaultBackupManager(
    private val context: Context,
    private val codec: VaultCodec = VaultCodec(),
    private val stagingRootDir: File = File(context.noBackupFilesDir, "vault_staging"),
) {
    fun recoverInterruptedRestore(cleanupOrphans: Boolean = false): Boolean {
        val recovered = RestoreJournal(context).recover()
        if (cleanupOrphans) stagingRootDir.listFiles()?.filter {
            it.isDirectory && (it.name.startsWith("restore_") || it.name.startsWith("export_"))
        }?.forEach { it.deleteRecursively() }
        return recovered
    }

    suspend fun export(
        db: CidoDatabase,
        password: CharArray,
        provider: BackupProvider,
        appVersion: String,
        appVersionCode: Int,
        kdfParams: KdfParams = KdfParams(),
        nowEpochMs: Long = System.currentTimeMillis(),
        enforcePasswordPolicy: Boolean = true,
    ): VaultExportResult = withContext(Dispatchers.IO) {
        if (enforcePasswordPolicy) {
            VaultPasswordPolicy.validateForExport(password)
        }
        CidoDatabaseFactory.ensureSqlCipherLoaded()

        val stagingDir = createStagingSubdir("export")
        val plainFile = File(stagingDir, "snapshot.sqlite")
        val vaultFile = File(stagingDir, "export.vault")

        try {
            val supportDb = db.openHelper.writableDatabase
            val userVersion = exportPlaintextSnapshot(supportDb, plainFile)
            verifyQuickCheck(plainFile)

            val plainSizeBytes = plainFile.length()
            val plainSha256Hex = computeFileSha256Hex(plainFile)
            val encoded = plainFile.inputStream().buffered(STREAM_BUFFER_BYTES).use { plainIn ->
                vaultFile.outputStream().buffered(STREAM_BUFFER_BYTES).use { vaultOut ->
                    codec.encodeStream(
                        plainInput = plainIn,
                        payloadPlainSizeBytes = plainSizeBytes,
                        payloadSha256Hex = plainSha256Hex,
                        vaultOutput = vaultOut,
                        password = password,
                        schemaVersion = userVersion,
                        appVersion = appVersion,
                        appVersionCode = appVersionCode,
                        kdfParams = kdfParams,
                        createdAtEpochMs = nowEpochMs,
                        enforcePasswordPolicy = enforcePasswordPolicy,
                    )
                }
            }

            val suggestedName = VaultCodec.suggestedVaultFileName(
                schemaVersion = userVersion,
                epochMs = nowEpochMs,
            )
            val writeResult = vaultFile.inputStream().buffered(STREAM_BUFFER_BYTES).use { stream ->
                provider.write(suggestedName, stream)
            }

            db.backupHistoryDao().insert(
                BackupHistoryEntity(
                    id = EntityId.newUuidV4(),
                    operation = BackupOperation.EXPORT.name,
                    destination = provider.destination.name,
                    fileName = writeResult.fileName,
                    sha256Hex = encoded.vaultSha256Hex,
                    schemaVersion = userVersion,
                    appVersion = appVersion,
                    byteSize = writeResult.byteSize,
                    createdAt = nowEpochMs,
                ),
            )

            VaultExportResult(
                header = encoded.header,
                writeResult = writeResult,
                vaultSha256Hex = encoded.vaultSha256Hex,
            )
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    /**
     * Restore steps 1–5: inspect header, reject future schema before KDF, decrypt into staging
     * via constant-memory streaming, verify SQLite magic + `integrity_check` + `foreign_key_check`,
     * and return preview.
     *
     * Callers must close the returned [PreparedVaultRestore] if cancelling, or pass it to
     * [commitRestore] (which always closes it in `finally`).
     */
    suspend fun prepareRestore(
        vaultStream: InputStream,
        password: CharArray,
        maxSupportedSchemaVersion: Int = CidoDatabase.CURRENT_SCHEMA_VERSION,
    ): PreparedVaultRestore = withContext(Dispatchers.IO) {
        val stagingDir = createStagingSubdir("restore")
        try {
            val vaultDigest = MessageDigest.getInstance("SHA-256")
            val digestInput = DigestInputStream(vaultStream.buffered(STREAM_BUFFER_BYTES), vaultDigest)
            val plainFile = File(stagingDir, "plain.sqlite")

            val header = plainFile.outputStream().buffered(STREAM_BUFFER_BYTES).use { plainOut ->
                codec.decodeStream(
                    vaultInput = digestInput,
                    plainOutput = plainOut,
                    password = password,
                    maxSupportedSchemaVersion = maxSupportedSchemaVersion,
                )
            }
            // Drain any remaining unread bytes (e.g. legacy v1 trailing check already consumed)
            val drain = ByteArray(4_096)
            while (digestInput.read(drain) != -1) { /* ensure full hash */ }
            val vaultSha = VaultCodec.bytesToHex(vaultDigest.digest())

            verifySqliteHeader(plainFile)

            val preview = inspectAndVerifyPlaintext(
                plainFile = plainFile,
                header = header,
                appSchemaVersion = maxSupportedSchemaVersion,
            )

            PreparedVaultRestore(
                preview = preview,
                stagingDir = stagingDir,
                plainFile = plainFile,
                vaultSha256Hex = vaultSha,
            )
        } catch (e: Throwable) {
            stagingDir.deleteRecursively()
            throw e
        }
    }

    /**
     * Restore steps 6–7: snapshot rollback, re-encrypt plaintext with [localDek], run explicit
     * Room migrations in staging, atomically swap into [targetDatabaseName], record `RESTORE` in
     * `backup_history`, and clean staging (or roll back on any failure).
     */
    suspend fun commitRestore(
        prepared: PreparedVaultRestore,
        localDek: ByteArray,
        targetDatabaseName: String = CidoDatabase.DATABASE_NAME,
        activeDatabase: CidoDatabase? = null,
        closeActiveDatabase: () -> Unit = { activeDatabase?.close() },
        appVersion: String,
        destination: BackupDestination = BackupDestination.LOCAL_SAF,
        fileName: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): VaultRestoreResult = withContext(Dispatchers.IO) {
        CidoDatabaseFactory.ensureSqlCipherLoaded()
        val encryptedStagingFile = File(prepared.stagingDir, "encrypted_staging.db")
        val rollbackDir = File(prepared.stagingDir, "rollback")
        val targetDbFile = context.getDatabasePath(targetDatabaseName)
        var swapAttempted = false
        var preserveRecovery = false
        val journal = RestoreJournal(context)

        try {
            // Re-encrypt staging plaintext with the local device DEK and migrate in staging
            // BEFORE closing or touching the active database.
            val sourceVersion = reencryptPlaintextToSqlCipher(
                plainFile = prepared.plainFile,
                encryptedTargetFile = encryptedStagingFile,
                localDek = localDek,
                fallbackVersion = prepared.preview.header.schemaVersion,
            )

            // Open the staged SQLCipher DB with Room to execute explicit Migrations (e.g. 1->2)
            // and partial index callback, then switch back to DELETE journal mode for a clean
            // single-file atomic swap.
            val stagingDb = CidoDatabaseFactory.open(
                context = context,
                passphrase = localDek.copyOf(),
                databaseName = encryptedStagingFile.absolutePath,
            )
            try {
                stagingDb.localProfileDao().get()
                val stagingSupport = stagingDb.openHelper.writableDatabase
                stagingSupport.query("PRAGMA wal_checkpoint(FULL)").use { cursor ->
                    while (cursor.moveToNext()) { /* drain */ }
                }
                stagingSupport.query("PRAGMA journal_mode = DELETE").use { cursor ->
                    while (cursor.moveToNext()) { /* drain */ }
                }
            } finally {
                stagingDb.close()
            }
            deleteSidecarFiles(encryptedStagingFile)

            // Flush & close active database, then create rollback snapshot.
            if (activeDatabase != null) {
                activeDatabase.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { c ->
                    while (c.moveToNext()) { /* drain */ }
                }
            }
            closeActiveDatabase()
            snapshotDatabaseFiles(targetDbFile, rollbackDir)
            journal.prepare(targetDbFile, rollbackDir)

            // Atomic swap.
            swapAttempted = true
            replaceDatabaseFile(sourceFile = encryptedStagingFile, targetFile = targetDbFile)

            // Post-swap smoke verification & RESTORE audit record.
            val restoredDb = CidoDatabaseFactory.open(
                context = context,
                passphrase = localDek.copyOf(),
                databaseName = targetDatabaseName,
            )
            try {
                restoredDb.localProfileDao().get()
                restoredDb.backupHistoryDao().insert(
                    BackupHistoryEntity(
                        id = EntityId.newUuidV4(),
                        operation = BackupOperation.RESTORE.name,
                        destination = destination.name,
                        fileName = fileName,
                        sha256Hex = prepared.vaultSha256Hex,
                        schemaVersion = sourceVersion,
                        appVersion = appVersion,
                        byteSize = prepared.preview.header.payloadPlainSizeBytes,
                        createdAt = nowEpochMs,
                    ),
                )
            } finally {
                restoredDb.close()
            }

            journal.clear()
            VaultRestoreResult(
                preview = prepared.preview,
                restoredSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
                vaultSha256Hex = prepared.vaultSha256Hex,
            )
        } catch (e: Throwable) {
            if (swapAttempted) {
                try {
                    journal.recover()
                } catch (recoveryError: Throwable) {
                    preserveRecovery = true
                    prepared.plainFile.delete()
                    recoveryError.addSuppressed(e)
                    throw VaultException.IntegrityCheckFailed(
                        "Não foi possível concluir a recuperação. A cópia anterior foi preservada; tente reabrir o app.", recoveryError,
                    )
                }
                throw VaultException.RestoreRollbackApplied(
                    "Falha ao finalizar restauração; o banco anterior foi preservado via rollback.",
                    e,
                )
            }
            throw e
        } finally {
            if (!preserveRecovery) prepared.close()
        }
    }

    private fun exportPlaintextSnapshot(
        supportDb: SupportSQLiteDatabase,
        plainFile: File,
    ): Int {
        supportDb.query("PRAGMA wal_checkpoint(FULL)").use { cursor ->
            while (cursor.moveToNext()) { /* drain */ }
        }
        val userVersion = readSingleInt(supportDb, "PRAGMA user_version")
            .takeIf { it > 0 } ?: CidoDatabase.CURRENT_SCHEMA_VERSION

        var attached = false
        try {
            supportDb.execSQL("ATTACH DATABASE '${escapeSqlLiteral(plainFile.absolutePath)}' AS plaintext KEY ''")
            attached = true
            supportDb.query("SELECT sqlcipher_export('plaintext')").use { cursor ->
                while (cursor.moveToNext()) { /* drain */ }
            }
            // sqlcipher_export does not copy PRAGMA user_version.
            supportDb.execSQL("PRAGMA plaintext.user_version = $userVersion")
        } finally {
            if (attached) {
                runCatching { supportDb.execSQL("DETACH DATABASE plaintext") }
            }
        }
        return userVersion
    }

    private fun verifyQuickCheck(plainFile: File) {
        PlatformSQLiteDatabase.openDatabase(
            plainFile.absolutePath,
            null,
            PlatformSQLiteDatabase.OPEN_READONLY,
        ).use { sqliteDb ->
            val rows = mutableListOf<String>()
            sqliteDb.rawQuery("PRAGMA quick_check", null).use { cursor ->
                while (cursor.moveToNext()) {
                    rows.add(cursor.getString(0) ?: "")
                }
            }
            if (rows.size != 1 || !rows.first().equals("ok", ignoreCase = true)) {
                throw VaultException.IntegrityCheckFailed(
                    "PRAGMA quick_check falhou no snapshot: ${rows.joinToString("; ")}",
                )
            }
        }
    }

    private fun verifySqliteHeader(plainFile: File) {
        val prefix = ByteArray(SQLITE_HEADER_MAGIC.size)
        val read = plainFile.inputStream().use { input ->
            var offset = 0
            while (offset < prefix.size) {
                val n = input.read(prefix, offset, prefix.size - offset)
                if (n == -1) break
                offset += n
            }
            offset
        }
        if (read < SQLITE_HEADER_MAGIC.size) {
            throw VaultException.IntegrityCheckFailed("Payload decifrado não é um arquivo SQLite válido.")
        }
        if (!prefix.contentEquals(SQLITE_HEADER_MAGIC)) {
            throw VaultException.IntegrityCheckFailed("Cabeçalho SQLite inválido no payload decifrado.")
        }
    }

    private fun computeFileSha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return VaultCodec.bytesToHex(digest.digest())
    }

    private fun inspectAndVerifyPlaintext(
        plainFile: File,
        header: VaultHeader,
        appSchemaVersion: Int,
    ): VaultRestorePreview {
        return PlatformSQLiteDatabase.openDatabase(
            plainFile.absolutePath,
            null,
            PlatformSQLiteDatabase.OPEN_READONLY,
        ).use { sqliteDb ->
            val integrityRows = mutableListOf<String>()
            sqliteDb.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                while (cursor.moveToNext()) {
                    integrityRows.add(cursor.getString(0) ?: "")
                }
            }
            if (integrityRows.size != 1 || !integrityRows.first().equals("ok", ignoreCase = true)) {
                throw VaultException.IntegrityCheckFailed(
                    "PRAGMA integrity_check falhou: ${integrityRows.joinToString("; ")}",
                )
            }

            sqliteDb.rawQuery("PRAGMA foreign_key_check", null).use { cursor ->
                if (cursor.moveToFirst()) {
                    throw VaultException.IntegrityCheckFailed(
                        "PRAGMA foreign_key_check encontrou inconsistências no backup.",
                    )
                }
            }

            VaultRestorePreview(
                header = header,
                transactionCount = countIfTableExists(sqliteDb, "transactions"),
                accountCount = countIfTableExists(sqliteDb, "accounts"),
                categoryCount = countIfTableExists(sqliteDb, "categories"),
                requiresSchemaMigration = header.schemaVersion < appSchemaVersion,
                shoppingSessionCount = countIfTableExists(sqliteDb, "shopping_sessions"),
                shoppingItemCount = countIfTableExists(sqliteDb, "shopping_session_items"),
                budgetCount = countIfTableExists(sqliteDb, "budgets"),
                goalCount = countIfTableExists(sqliteDb, "goals"),
                allowlistCount = countIfTableExists(sqliteDb, "notification_allowlist"),
                installmentPlanCount = countIfTableExists(sqliteDb, "installment_plans"),
                installmentEntryCount = countIfTableExists(sqliteDb, "installment_entries"),
                recurringBillCount = countIfTableExists(sqliteDb, "recurring_bills"),
                recurringOccurrenceCount = countIfTableExists(sqliteDb, "recurring_occurrences"),
            )
        }
    }

    private fun reencryptPlaintextToSqlCipher(
        plainFile: File,
        encryptedTargetFile: File,
        localDek: ByteArray,
        fallbackVersion: Int,
    ): Int {
        if (encryptedTargetFile.exists()) {
            encryptedTargetFile.delete()
        }
        val userVersion = PlatformSQLiteDatabase.openDatabase(
            plainFile.absolutePath,
            null,
            PlatformSQLiteDatabase.OPEN_READONLY,
        ).use { plainDb ->
            plainDb.rawQuery("PRAGMA user_version", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 0
            }
        }.takeIf { it > 0 } ?: fallbackVersion

        val dekCopy = localDek.copyOf()
        return try {
            // Open the new target DB directly with the binary ByteArray DEK so key derivation
            // matches SupportOpenHelperFactory(localDek) byte-for-byte (including null bytes).
            val encryptedDb = CipherSQLiteDatabase.openOrCreateDatabase(
                encryptedTargetFile,
                dekCopy,
                null,
                null,
            )
            try {
                encryptedDb.disableWriteAheadLogging()
                var attached = false
                try {
                    encryptedDb.rawExecSQL(
                        "ATTACH DATABASE '${escapeSqlLiteral(plainFile.absolutePath)}' AS plaintext KEY ''",
                    )
                    attached = true
                    encryptedDb.rawQuery("SELECT sqlcipher_export('main', 'plaintext')", null).use { cursor ->
                        while (cursor.moveToNext()) { /* drain */ }
                    }
                } finally {
                    if (attached) {
                        runCatching { encryptedDb.rawExecSQL("DETACH DATABASE plaintext") }
                    }
                }
                // sqlcipher_export does not copy PRAGMA user_version.
                encryptedDb.version = userVersion
                userVersion
            } finally {
                encryptedDb.close()
            }
        } finally {
            dekCopy.fill(0)
        }
    }

    private fun snapshotDatabaseFiles(targetDbFile: File, rollbackDir: File) {
        if (!rollbackDir.exists()) rollbackDir.mkdirs()
        SIDE_SUFFIXES.forEach { suffix ->
            val src = File("${targetDbFile.absolutePath}$suffix")
            if (src.exists()) {
                RestoreJournal.durableCopy(src, File(rollbackDir, "${targetDbFile.name}$suffix"))
            }
        }
    }

    private fun replaceDatabaseFile(sourceFile: File, targetFile: File) {
        targetFile.parentFile?.let { parent ->
            if (!parent.exists()) parent.mkdirs()
        }
        deleteSidecarFiles(targetFile)
        RestoreJournal.replaceAtomically(sourceFile, targetFile)
    }

    private fun deleteSidecarFiles(dbFile: File) {
        for (suffix in listOf("-wal", "-shm", "-journal")) {
            val sidecar = File("${dbFile.absolutePath}$suffix")
            if (sidecar.exists()) sidecar.delete()
        }
    }

    private fun countIfTableExists(sqliteDb: PlatformSQLiteDatabase, tableName: String): Int {
        val exists = sqliteDb.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ? LIMIT 1",
            arrayOf(tableName),
        ).use { cursor -> cursor.moveToFirst() }
        if (!exists) return 0
        return sqliteDb.rawQuery("SELECT COUNT(*) FROM `$tableName`", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    private fun readSingleInt(supportDb: SupportSQLiteDatabase, sql: String): Int {
        return supportDb.query(sql).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    private fun escapeSqlLiteral(value: String): String = value.replace("'", "''")

    private fun createStagingSubdir(prefix: String): File {
        if (!stagingRootDir.exists()) stagingRootDir.mkdirs()
        val dir = File(stagingRootDir, "${prefix}_${EntityId.newUuidV4()}")
        if (!dir.mkdirs()) {
            throw VaultException.IntegrityCheckFailed("Não foi possível criar diretório de staging.")
        }
        return dir
    }

    companion object {
        private val SQLITE_HEADER_MAGIC: ByteArray = "SQLite format 3\u0000".toByteArray(StandardCharsets.US_ASCII)
        private val SIDE_SUFFIXES = listOf("", "-wal", "-shm")
        private const val STREAM_BUFFER_BYTES = 65_536
    }
}
