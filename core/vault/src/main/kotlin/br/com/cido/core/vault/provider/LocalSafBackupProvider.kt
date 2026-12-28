package br.com.cido.core.vault.provider

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import br.com.cido.core.domain.model.BackupDestination
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * Storage Access Framework (SAF) implementation of [BackupProvider].
 *
 * Requires neither broad storage permissions nor Google Play Services.
 * Provide [targetDocumentUri] for single-file creation (`ACTION_CREATE_DOCUMENT`) or [treeUri]
 * for directory-scoped export/listing (`ACTION_OPEN_DOCUMENT_TREE`).
 */
class LocalSafBackupProvider(
    private val context: Context,
    private val treeUri: Uri? = null,
    private val targetDocumentUri: Uri? = null,
) : BackupProvider {
    override val destination: BackupDestination = BackupDestination.LOCAL_SAF

    override suspend fun write(
        suggestedName: String,
        sourceStream: InputStream,
    ): BackupWriteResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val destUri = targetDocumentUri ?: createDocumentInTree(suggestedName)
        var complete = false
        try {
            val bytesWritten = resolver.openOutputStream(destUri, "wt")?.use { output ->
                val buffer = ByteArray(65_536)
                var total = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val count = sourceStream.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    total += count
                }
                total
            } ?: throw IOException("Não foi possível abrir destino SAF para escrita.")
            coroutineContext.ensureActive()
            BackupWriteResult(
                uriString = destUri.toString(),
                fileName = queryDisplayName(destUri) ?: suggestedName,
                byteSize = bytesWritten,
            ).also { complete = true }
        } finally {
            // Only remove a document created by this operation, never a user-supplied URI.
            if (!complete && targetDocumentUri == null) {
                runCatching { DocumentsContract.deleteDocument(resolver, destUri) }
            }
        }
    }

    override suspend fun listAvailable(): List<BackupRemoteRef> = withContext(Dispatchers.IO) {
        val rootTree = treeUri ?: return@withContext emptyList()
        val resolver = context.contentResolver
        val parentDocId = DocumentsContract.getTreeDocumentId(rootTree)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(rootTree, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )

        val results = mutableListOf<BackupRemoteRef>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

            while (cursor.moveToNext()) {
                val displayName = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                if (displayName == null || !displayName.endsWith(".vault", ignoreCase = true)) {
                    continue
                }
                val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                val docUri = DocumentsContract.buildDocumentUriUsingTree(rootTree, docId)
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else null
                val modified = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else null
                results.add(
                    BackupRemoteRef(
                        id = docUri.toString(),
                        fileName = displayName,
                        byteSize = size,
                        modifiedAtEpochMs = modified,
                    ),
                )
            }
        }
        results.sortedByDescending { it.modifiedAtEpochMs ?: 0L }
    }

    override suspend fun read(
        ref: BackupRemoteRef,
        targetStream: OutputStream,
    ): BackupReadResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val uri = Uri.parse(ref.id)
        val bytesRead = resolver.openInputStream(uri)?.use { input ->
            input.copyTo(targetStream)
        } ?: throw IOException("Não foi possível abrir arquivo SAF para leitura: $uri")
        BackupReadResult(ref = ref, byteSize = bytesRead)
    }

    private fun createDocumentInTree(suggestedName: String): Uri {
        val rootTree = treeUri
            ?: throw IllegalStateException("Informe targetDocumentUri ou treeUri para gravar via SAF.")
        val parentDocId = DocumentsContract.getTreeDocumentId(rootTree)
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(rootTree, parentDocId)
        return DocumentsContract.createDocument(
            context.contentResolver,
            parentDocUri,
            MIME_OCTET_STREAM,
            suggestedName,
        ) ?: throw IOException("Não foi possível criar '$suggestedName' na pasta SAF.")
    }

    private fun queryDisplayName(uri: Uri): String? {
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        return runCatching {
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    companion object {
        const val MIME_OCTET_STREAM = "application/octet-stream"
    }
}

/**
 * Simple local directory implementation of [BackupProvider] useful for JVM/instrumented tests
 * and app-private staging/export verification.
 */
class DirectoryBackupProvider(
    private val directory: File,
    override val destination: BackupDestination = BackupDestination.LOCAL_SAF,
) : BackupProvider {
    override suspend fun write(
        suggestedName: String,
        sourceStream: InputStream,
    ): BackupWriteResult = withContext(Dispatchers.IO) {
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Não foi possível criar diretório de backup: ${directory.absolutePath}")
        }
        val safeName = File(suggestedName).name
        val outFile = File(directory, safeName)
        val bytesWritten = outFile.outputStream().use { output ->
            sourceStream.copyTo(output)
        }
        BackupWriteResult(
            uriString = outFile.toURI().toString(),
            fileName = safeName,
            byteSize = bytesWritten,
        )
    }

    override suspend fun listAvailable(): List<BackupRemoteRef> = withContext(Dispatchers.IO) {
        directory.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".vault", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                BackupRemoteRef(
                    id = file.absolutePath,
                    fileName = file.name,
                    byteSize = file.length(),
                    modifiedAtEpochMs = file.lastModified(),
                )
            }
            .orEmpty()
    }

    override suspend fun read(
        ref: BackupRemoteRef,
        targetStream: OutputStream,
    ): BackupReadResult = withContext(Dispatchers.IO) {
        val file = File(ref.id)
        if (!file.isFile) {
            throw IOException("Arquivo .vault não encontrado: ${ref.id}")
        }
        val bytesRead = file.inputStream().use { input ->
            input.copyTo(targetStream)
        }
        BackupReadResult(ref = ref, byteSize = bytesRead)
    }
}
