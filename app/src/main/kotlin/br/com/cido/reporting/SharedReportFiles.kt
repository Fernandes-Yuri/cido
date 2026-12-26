package br.com.cido.reporting

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Manages ephemeral offline report files stored exclusively inside `cacheDir/shared_reports`.
 */
object SharedReportFiles {
    private const val DIR_NAME = "shared_reports"
    private const val MAX_AGE_MS = 60L * 60L * 1_000L

    fun prepareFile(context: Context, fileName: String): File {
        val dir = File(context.cacheDir, DIR_NAME).apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        dir.listFiles()?.forEach { file ->
            if (file.lastModified() < cutoff) file.delete()
        }
        val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(dir, safeName)
    }

    fun buildShareIntent(context: Context, file: File, mimeType: String, title: String): Intent {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
