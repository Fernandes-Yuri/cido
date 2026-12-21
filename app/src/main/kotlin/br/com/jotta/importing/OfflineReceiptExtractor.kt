package br.com.jotta.importing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import br.com.jotta.core.data.repository.JotaRepository
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

data class ExtractedReceiptDocument(
    val text: String,
    val fileSha256Hex: String,
    val pageCount: Int,
    val mimeType: String,
)

/**
 * 100% on-device text extractor for bank receipts (`.pdf` via [PdfRenderer] and images via
 * [InputImage.fromFilePath]) backed by offline ML Kit Text Recognition.
 */
object OfflineReceiptExtractor {
    private const val MAX_FILE_BYTES = 20 * 1024 * 1024 // 20 MiB defensive cap
    private const val MAX_PDF_PAGES = 5
    private const val MAX_RENDER_WIDTH_PX = 1_600

    suspend fun extract(context: Context, uri: Uri): ExtractedReceiptDocument {
        val resolver = context.contentResolver
        val rawMime = resolver.getType(uri).orEmpty().lowercase()
        val isPdf = rawMime == "application/pdf" ||
            uri.lastPathSegment.orEmpty().lowercase().endsWith(".pdf")
        val fileSha256 = computeSha256Hex(context, uri)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

        return try {
            if (isPdf) {
                extractPdf(context, uri, recognizer, fileSha256, rawMime.ifBlank { "application/pdf" })
            } else {
                extractImage(context, uri, recognizer, fileSha256, rawMime.ifBlank { "image/*" })
            }
        } finally {
            runCatching { recognizer.close() }
        }
    }

    private suspend fun extractPdf(
        context: Context,
        uri: Uri,
        recognizer: TextRecognizer,
        fileSha256: String,
        mimeType: String,
    ): ExtractedReceiptDocument {
        val pfd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalStateException("Não foi possível abrir o arquivo PDF.")

        return pfd.use { descriptor ->
            val renderer = PdfRenderer(descriptor)
            renderer.use { pdf ->
                val pageLimit = pdf.pageCount.coerceAtMost(MAX_PDF_PAGES)
                val pagesText = StringBuilder()

                for (pageIndex in 0 until pageLimit) {
                    val page = pdf.openPage(pageIndex)
                    val bitmap = renderPageToBitmap(page)
                    page.close()
                    try {
                        val pageText = recognizeText(recognizer, InputImage.fromBitmap(bitmap, 0))
                        if (pageText.isNotBlank()) {
                            if (pagesText.isNotEmpty()) pagesText.append('\n')
                            pagesText.append(pageText)
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }

                ExtractedReceiptDocument(
                    text = pagesText.toString(),
                    fileSha256Hex = fileSha256,
                    pageCount = pageLimit,
                    mimeType = mimeType,
                )
            }
        }
    }

    private suspend fun extractImage(
        context: Context,
        uri: Uri,
        recognizer: TextRecognizer,
        fileSha256: String,
        mimeType: String,
    ): ExtractedReceiptDocument {
        val image = InputImage.fromFilePath(context, uri)
        val text = recognizeText(recognizer, image)
        return ExtractedReceiptDocument(
            text = text,
            fileSha256Hex = fileSha256,
            pageCount = 1,
            mimeType = mimeType,
        )
    }

    private fun renderPageToBitmap(page: PdfRenderer.Page): Bitmap {
        val srcW = page.width.coerceAtLeast(1)
        val srcH = page.height.coerceAtLeast(1)
        val (targetW, targetH) = if (srcW > MAX_RENDER_WIDTH_PX) {
            MAX_RENDER_WIDTH_PX to ((srcH.toLong() * MAX_RENDER_WIDTH_PX) / srcW).toInt().coerceAtLeast(1)
        } else {
            val upscaleW = (srcW * 2).coerceAtMost(MAX_RENDER_WIDTH_PX)
            val upscaleH = ((srcH.toLong() * upscaleW) / srcW).toInt().coerceAtLeast(1)
            upscaleW to upscaleH
        }
        val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(Color.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bitmap
    }

    private suspend fun recognizeText(recognizer: TextRecognizer, image: InputImage): String =
        suspendCancellableCoroutine { continuation ->
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    if (continuation.isActive) {
                        continuation.resume(result.text)
                    }
                }
                .addOnFailureListener { error ->
                    if (continuation.isActive) {
                        continuation.resumeWithException(error)
                    }
                }
        }

    private fun computeSha256Hex(context: Context, uri: Uri): String {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Não foi possível ler o comprovante selecionado.")
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8_192)
        var totalBytes = 0

        stream.use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                totalBytes += read
                if (totalBytes > MAX_FILE_BYTES) {
                    throw IllegalArgumentException("Arquivo excede o limite de 20 MB.")
                }
                digest.update(buffer, 0, read)
            }
        }
        if (totalBytes == 0) {
            return JotaRepository.sha256Hex(uri.toString())
        }
        val hash = digest.digest()
        return buildString(hash.size * 2) {
            for (b in hash) {
                val v = b.toInt() and 0xFF
                append("0123456789abcdef"[v ushr 4])
                append("0123456789abcdef"[v and 0x0F])
            }
        }
    }
}
