package br.com.cido.core.vault.manager

import android.content.Context
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** Durable rollback of encrypted database files; the journal never contains a key or plaintext DB. */
internal class RestoreJournal(private val context: Context) {
    private val journal = AtomicFile(File(context.noBackupFilesDir, "cido-restore-journal"))

    fun prepare(target: File, rollback: File) {
        val snapshot = File(rollback, target.name)
        val hadOriginal = target.exists()
        check(!hadOriginal || snapshot.isFile) { "Cópia de recuperação não encontrada." }
        val output = journal.startWrite()
        try {
            val data = DataOutputStream(output)
            data.writeInt(1)
            data.writeUTF(target.name)
            data.writeUTF(rollback.canonicalPath)
            data.writeUTF(if (hadOriginal) sha256(snapshot) else "")
            data.writeBoolean(hadOriginal)
            data.flush()
            journal.finishWrite(output)
        } catch (error: Throwable) {
            journal.failWrite(output)
            throw error
        }
    }

    fun clear() = journal.delete()
    fun exists() = journal.baseFile.exists() || File(journal.baseFile.path + ".bak").exists()

    fun recover(): Boolean {
        if (!exists()) return false
        val record = journal.openRead().use { input ->
            val data = DataInputStream(input)
            check(data.readInt() == 1) { "Registro de recuperação inválido." }
            RecoveryRecord(data.readUTF(), data.readUTF(), data.readUTF(), data.readBoolean())
        }
        val (name, directory, hash, hadOriginal) = record
        check(name == File(name).name && name.isNotBlank()) { "Destino de recuperação inválido." }
        val rollback = File(directory).canonicalFile
        check(rollback.toPath().startsWith(File(context.applicationInfo.dataDir).canonicalFile.toPath())) {
            "Cópia de recuperação fora da área privada."
        }
        val target = context.getDatabasePath(name)
        if (!hadOriginal) {
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                val file = File(target.path + suffix)
                check(!file.exists() || file.delete()) { "Não foi possível desfazer a restauração incompleta." }
            }
            clear()
            rollback.parentFile?.takeIf { it.name.startsWith("restore_") }?.deleteRecursively()
            return true
        }
        val snapshot = File(rollback, name)
        check(snapshot.isFile && sha256(snapshot) == hash) { "Cópia de recuperação inválida; arquivos preservados." }
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, "$name-recover-${UUID.randomUUID()}")
        try {
            durableCopy(snapshot, temporary)
            replaceAtomically(temporary, target)
            for (suffix in listOf("-wal", "-shm", "-journal")) {
                val backup = File(rollback, name + suffix)
                val active = File(target.path + suffix)
                if (backup.exists()) durableCopy(backup, active) else active.delete()
            }
            clear()
            // Rollback's parent is this restore's staging directory, including its plaintext.
            rollback.parentFile?.takeIf { it.name.startsWith("restore_") }?.deleteRecursively()
            return true
        } finally {
            temporary.delete()
        }
    }

    private data class RecoveryRecord(val name: String, val directory: String, val hash: String, val hadOriginal: Boolean)

    companion object {
        fun durableCopy(source: File, target: File) {
            source.inputStream().use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output, 65_536)
                    output.fd.sync()
                }
            }
        }

        fun replaceAtomically(source: File, target: File) {
            try {
                Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                // Android's rename replaces the destination atomically on the same filesystem.
                check(source.renameTo(target)) { "Não foi possível substituir o banco com segurança." }
            }
        }

        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val bytes = ByteArray(65_536)
                while (true) {
                    val count = input.read(bytes)
                    if (count < 0) break
                    digest.update(bytes, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}
