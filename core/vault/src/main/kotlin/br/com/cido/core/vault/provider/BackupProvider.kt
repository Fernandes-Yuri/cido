package br.com.cido.core.vault.provider

import br.com.cido.core.domain.model.BackupDestination
import java.io.InputStream
import java.io.OutputStream

data class BackupWriteResult(
    val uriString: String,
    val fileName: String,
    val byteSize: Long,
)

data class BackupRemoteRef(
    val id: String,
    val fileName: String,
    val byteSize: Long? = null,
    val modifiedAtEpochMs: Long? = null,
)

data class BackupReadResult(
    val ref: BackupRemoteRef,
    val byteSize: Long,
)

/**
 * Storage-agnostic transport for encrypted `.vault` files.
 *
 * v1 ships [LocalSafBackupProvider] (zero storage permissions, zero Play Services).
 * Future BYOS providers (such as `GoogleDriveAppDataProvider` in v1.1) implement this contract.
 */
interface BackupProvider {
    val destination: BackupDestination

    suspend fun write(
        suggestedName: String,
        sourceStream: InputStream,
    ): BackupWriteResult

    suspend fun listAvailable(): List<BackupRemoteRef>

    suspend fun read(
        ref: BackupRemoteRef,
        targetStream: OutputStream,
    ): BackupReadResult
}

private val automaticName = Regex("""(?:cido|jota)-auto-\d{13}\.vault""")

fun expiredAutomatic(files: List<BackupRemoteRef>): List<BackupRemoteRef> = files
    .filter { automaticName.matches(it.fileName) }
    .distinctBy { it.id }
    .sortedByDescending { it.fileName.substringAfter("-auto-") }
    .drop(5)
