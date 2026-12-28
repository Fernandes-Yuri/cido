package br.com.cido.core.vault.provider

import br.com.cido.core.domain.model.BackupDestination
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Provides a fresh OAuth 2.0 access token scoped strictly to `drive.appdata`.
 */
fun interface DriveAccessTokenProvider {
    suspend fun getAccessToken(): String
}

data class DriveHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DriveHttpRequest) return false
        return method == other.method &&
            url == other.url &&
            headers == other.headers &&
            body.contentEquals(other.body)
    }

    override fun hashCode(): Int {
        var result = method.hashCode()
        result = 31 * result + url.hashCode()
        result = 31 * result + headers.hashCode()
        result = 31 * result + (body?.contentHashCode() ?: 0)
        return result
    }
}

data class DriveHttpResponse(
    val statusCode: Int,
    val body: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DriveHttpResponse) return false
        return statusCode == other.statusCode && body.contentEquals(other.body)
    }

    override fun hashCode(): Int = 31 * statusCode + body.contentHashCode()
}

/**
 * Minimal HTTP abstraction so [GoogleDriveAppDataProvider] stays testable on JVM and free of
 * Google Play Services or heavy HTTP client dependencies.
 */
interface DriveHttpTransport {
    suspend fun execute(request: DriveHttpRequest): DriveHttpResponse

    suspend fun executeStreamUpload(
        method: String,
        url: String,
        headers: Map<String, String>,
        writer: (OutputStream) -> Long,
    ): Pair<DriveHttpResponse, Long> {
        val out = ByteArrayOutputStream()
        val payloadSize = writer(out)
        val response = execute(DriveHttpRequest(method, url, headers, out.toByteArray()))
        return response to payloadSize
    }

    suspend fun executeStreamDownload(
        url: String,
        headers: Map<String, String>,
        targetStream: OutputStream,
    ): Pair<DriveHttpResponse, Long> {
        val response = execute(DriveHttpRequest("GET", url, headers))
        if (response.statusCode in 200..299) {
            targetStream.write(response.body)
            targetStream.flush()
            return response to response.body.size.toLong()
        }
        return response to 0L
    }
}

/**
 * Error hierarchy for Google Drive `appDataFolder` operations. Access tokens are never embedded
 * in exception messages.
 */
sealed class DriveProviderException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause) {
    class AuthExpired(message: String = "Sessão do Google Drive expirada. Conecte novamente.") :
        DriveProviderException(message)

    class NotFound(message: String = "Backup não encontrado no Google Drive.") :
        DriveProviderException(message)

    class HttpFailure(val statusCode: Int, message: String) :
        DriveProviderException(message)

    class NetworkFailure(message: String, cause: Throwable? = null) :
        DriveProviderException(message, cause)
}

/**
 * Standard TLS-only [DriveHttpTransport] backed by [HttpURLConnection].
 */
class HttpUrlConnectionDriveTransport(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
) : DriveHttpTransport {
    override suspend fun execute(request: DriveHttpRequest): DriveHttpResponse =
        withContext(Dispatchers.IO) {
            require(request.url.startsWith("https://")) {
                "Somente URLs HTTPS são permitidas para backup no Google Drive."
            }
            val connection = try {
                (URL(request.url).openConnection() as HttpURLConnection).apply {
                    requestMethod = request.method
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    useCaches = false
                    instanceFollowRedirects = true
                    request.headers.forEach { (key, value) -> setRequestProperty(key, value) }
                    val payload = request.body
                    if (payload != null) {
                        doOutput = true
                        setFixedLengthStreamingMode(payload.size)
                        outputStream.use { out ->
                            out.write(payload)
                            out.flush()
                        }
                    }
                }
            } catch (e: IOException) {
                throw DriveProviderException.NetworkFailure("Falha de rede ao conectar ao Google Drive.", e)
            }

            try {
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
                DriveHttpResponse(statusCode = status, body = bytes)
            } catch (e: IOException) {
                throw DriveProviderException.NetworkFailure("Falha de rede ao ler resposta do Google Drive.", e)
            } finally {
                connection.disconnect()
            }
        }

    override suspend fun executeStreamUpload(
        method: String,
        url: String,
        headers: Map<String, String>,
        writer: (OutputStream) -> Long,
    ): Pair<DriveHttpResponse, Long> = withContext(Dispatchers.IO) {
        require(url.startsWith("https://")) {
            "Somente URLs HTTPS são permitidas para backup no Google Drive."
        }
        val connection = try {
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
                instanceFollowRedirects = true
                doOutput = true
                setChunkedStreamingMode(65_536)
                headers.forEach { (key, value) -> setRequestProperty(key, value) }
            }
        } catch (e: IOException) {
            throw DriveProviderException.NetworkFailure("Falha de rede ao conectar ao Google Drive.", e)
        }
        try {
            val payloadSize = connection.outputStream.buffered(65_536).use { out ->
                val n = writer(out)
                out.flush()
                n
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            DriveHttpResponse(statusCode = status, body = bytes) to payloadSize
        } catch (e: IOException) {
            throw DriveProviderException.NetworkFailure("Falha de rede ao enviar backup para o Google Drive.", e)
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun executeStreamDownload(
        url: String,
        headers: Map<String, String>,
        targetStream: OutputStream,
    ): Pair<DriveHttpResponse, Long> = withContext(Dispatchers.IO) {
        require(url.startsWith("https://")) {
            "Somente URLs HTTPS são permitidas para backup no Google Drive."
        }
        val connection = try {
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
                instanceFollowRedirects = true
                headers.forEach { (key, value) -> setRequestProperty(key, value) }
            }
        } catch (e: IOException) {
            throw DriveProviderException.NetworkFailure("Falha de rede ao conectar ao Google Drive.", e)
        }
        try {
            val status = connection.responseCode
            if (status in 200..299) {
                val copied = connection.inputStream.buffered(65_536).use { input ->
                    val n = input.copyTo(targetStream, bufferSize = 65_536)
                    targetStream.flush()
                    n
                }
                DriveHttpResponse(statusCode = status, body = ByteArray(0)) to copied
            } else {
                val bytes = connection.errorStream?.use { it.readBytes() } ?: ByteArray(0)
                DriveHttpResponse(statusCode = status, body = bytes) to 0L
            }
        } catch (e: IOException) {
            throw DriveProviderException.NetworkFailure("Falha de rede ao baixar backup do Google Drive.", e)
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * Zero-knowledge BYOS [BackupProvider] storing encrypted `.vault` files inside the user's hidden
 * Google Drive `appDataFolder` (`drive.appdata` scope only).
 *
 * This module stays 100% independent of Google Play Services so [LocalSafBackupProvider] continues
 * to work on de-Googled / offline devices. OAuth token acquisition is injected via
 * [DriveAccessTokenProvider] by the `:app` layer.
 */
class GoogleDriveAppDataProvider(
    private val tokenProvider: DriveAccessTokenProvider,
    private val transport: DriveHttpTransport = HttpUrlConnectionDriveTransport(),
) : BackupProvider {
    override val destination: BackupDestination = BackupDestination.GDRIVE_APPDATA

    override suspend fun write(
        suggestedName: String,
        sourceStream: InputStream,
    ): BackupWriteResult = withContext(Dispatchers.IO) {
        val safeFileName = sanitizeFileName(suggestedName)
        val token = fetchRequiredToken()
        val metadataJson =
            "{\"name\":\"${escapeJson(safeFileName)}\",\"parents\":[\"appDataFolder\"],\"mimeType\":\"$MIME_OCTET_STREAM\"}"
        val prefix = (
            "--$MULTIPART_BOUNDARY\r\n" +
                "Content-Type: application/json; charset=UTF-8\r\n\r\n" +
                metadataJson + "\r\n" +
                "--$MULTIPART_BOUNDARY\r\n" +
                "Content-Type: $MIME_OCTET_STREAM\r\n\r\n"
            ).toByteArray(StandardCharsets.UTF_8)
        val suffix = "\r\n--$MULTIPART_BOUNDARY--\r\n".toByteArray(StandardCharsets.UTF_8)

        val (response, payloadBytesCount) = transport.executeStreamUpload(
            method = "POST",
            url = UPLOAD_MULTIPART_URL,
            headers = mapOf(
                "Authorization" to "Bearer $token",
                "Content-Type" to "multipart/related; boundary=$MULTIPART_BOUNDARY",
            ),
        ) { out ->
            out.write(prefix)
            val copied = sourceStream.copyTo(out, bufferSize = 65_536)
            require(copied > 0L) { "Arquivo .vault vazio não pode ser enviado ao Google Drive." }
            out.write(suffix)
            copied
        }
        ensureSuccess(response, token)

        val responseJson = response.body.toString(StandardCharsets.UTF_8)
        val remoteId = extractJsonString(responseJson, "id")
            ?: throw DriveProviderException.HttpFailure(
                response.statusCode,
                "Resposta inválida do Google Drive: identificador do arquivo ausente.",
            )
        val remoteName = extractJsonString(responseJson, "name") ?: safeFileName

        BackupWriteResult(
            uriString = "gdrive://appDataFolder/$remoteId",
            fileName = remoteName,
            byteSize = payloadBytesCount,
        )
    }

    override suspend fun listAvailable(): List<BackupRemoteRef> = withContext(Dispatchers.IO) {
        val token = fetchRequiredToken()
        val response = transport.execute(
            DriveHttpRequest(
                method = "GET",
                url = LIST_FILES_URL,
                headers = mapOf(
                    "Authorization" to "Bearer $token",
                    "Accept" to "application/json",
                ),
            ),
        )
        ensureSuccess(response, token)

        val json = response.body.toString(StandardCharsets.UTF_8)
        parseFileListJson(json)
            .filter { it.fileName.endsWith(".vault", ignoreCase = true) }
            .sortedByDescending { it.modifiedAtEpochMs ?: 0L }
    }

    suspend fun rotateAutomatic() {
        val token = fetchRequiredToken()
        val headers = mapOf("Authorization" to "Bearer $token")
        val files = mutableListOf<BackupRemoteRef>()
        var page: String? = null
        do {
            val suffix = page?.let { "&pageToken=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
            val url = LIST_FILES_URL.replace("fields=files", "fields=nextPageToken,files") +
                "%20and%20(name%20contains%20%27cido-auto-%27%20or%20name%20contains%20%27jota-auto-%27)" + suffix
            val response = transport.execute(DriveHttpRequest("GET", url, headers))
            ensureSuccess(response, token)
            val json = response.body.toString(StandardCharsets.UTF_8)
            files += parseFileListJson(json)
            page = extractJsonString(json, "nextPageToken")?.takeIf { it.isNotBlank() }
        } while (page != null)
        expiredAutomatic(files).forEach { ref ->
            require(ref.id.matches(Regex("[a-zA-Z0-9_-]+")))
            val response = transport.execute(DriveHttpRequest("DELETE", "$DRIVE_FILES_BASE_URL/${ref.id}", headers))
            ensureSuccess(response, token)
        }
    }

    override suspend fun read(
        ref: BackupRemoteRef,
        targetStream: OutputStream,
    ): BackupReadResult = withContext(Dispatchers.IO) {
        val token = fetchRequiredToken()
        val encodedId = URLEncoder.encode(ref.id, StandardCharsets.UTF_8.name())
        val (response, byteSize) = transport.executeStreamDownload(
            url = "$DRIVE_FILES_BASE_URL/$encodedId?alt=media",
            headers = mapOf(
                "Authorization" to "Bearer $token",
            ),
            targetStream = targetStream,
        )
        ensureSuccess(response, token)

        BackupReadResult(
            ref = ref,
            byteSize = byteSize,
        )
    }

    private suspend fun fetchRequiredToken(): String {
        val token = tokenProvider.getAccessToken().trim()
        if (token.isEmpty()) {
            throw DriveProviderException.AuthExpired("Token do Google Drive ausente. Conecte novamente.")
        }
        return token
    }

    private fun ensureSuccess(response: DriveHttpResponse, secretToken: String) {
        if (response.statusCode in 200..299) return
        when (response.statusCode) {
            401, 403 -> throw DriveProviderException.AuthExpired(
                "Acesso ao Google Drive expirado ou negado (HTTP ${response.statusCode}). Conecte novamente.",
            )
            404 -> throw DriveProviderException.NotFound(
                "Backup não encontrado na pasta privada do Google Drive (HTTP 404).",
            )
            else -> {
                val rawSnippet = response.body.toString(StandardCharsets.UTF_8)
                    .replace(secretToken, "[redacted]")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .take(180)
                val suffix = if (rawSnippet.isNotEmpty()) ": $rawSnippet" else ""
                throw DriveProviderException.HttpFailure(
                    statusCode = response.statusCode,
                    message = "Erro do Google Drive (HTTP ${response.statusCode})$suffix",
                )
            }
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val base = File(raw.trim()).name.trim()
        return when {
            base.isEmpty() || base == "." || base == ".." -> "backup.vault"
            else -> base
        }
    }

    companion object {
        const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
        const val MIME_OCTET_STREAM = "application/octet-stream"
        const val MULTIPART_BOUNDARY = "cido_vault_boundary_v1"
        const val DRIVE_FILES_BASE_URL = "https://www.googleapis.com/drive/v3/files"
        const val UPLOAD_MULTIPART_URL =
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,size,modifiedTime"
        const val LIST_FILES_URL =
            "https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&fields=files(id,name,size,modifiedTime)&orderBy=modifiedTime%20desc&pageSize=20&q=trashed%3Dfalse"

        internal fun escapeJson(value: String): String = buildString(value.length) {
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
                }
            }
        }

        internal fun parseFileListJson(json: String): List<BackupRemoteRef> {
            val arrayContent = extractJsonArrayContent(json, "files") ?: return emptyList()
            val objects = splitTopLevelJsonObjects(arrayContent)
            return objects.mapNotNull { obj ->
                val id = extractJsonString(obj, "id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val name = extractJsonString(obj, "name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val size = extractJsonLong(obj, "size")
                val modifiedMs = extractJsonString(obj, "modifiedTime")
                    ?.let { raw -> runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull() }
                BackupRemoteRef(
                    id = id,
                    fileName = name,
                    byteSize = size,
                    modifiedAtEpochMs = modifiedMs,
                )
            }
        }

        internal fun extractJsonString(json: String, field: String): String? {
            val regex = Regex("\"${Regex.escape(field)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
            val raw = regex.find(json)?.groupValues?.get(1) ?: return null
            return unescapeJson(raw)
        }

        internal fun extractJsonLong(json: String, field: String): Long? {
            val regex = Regex("\"${Regex.escape(field)}\"\\s*:\\s*(?:\"(\\d+)\"|(\\d+))")
            val match = regex.find(json) ?: return null
            val digits = match.groupValues[1].ifEmpty { match.groupValues[2] }
            return digits.toLongOrNull()
        }

        private fun extractJsonArrayContent(json: String, field: String): String? {
            val keyMatch = Regex("\"${Regex.escape(field)}\"\\s*:\\s*\\[").find(json) ?: return null
            val start = keyMatch.range.last + 1
            var depth = 1
            var inString = false
            var escaped = false
            for (i in start until json.length) {
                val c = json[i]
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        inString = false
                    }
                    continue
                }
                when (c) {
                    '"' -> inString = true
                    '[' -> depth++
                    ']' -> {
                        depth--
                        if (depth == 0) return json.substring(start, i)
                    }
                }
            }
            return null
        }

        private fun splitTopLevelJsonObjects(arrayContent: String): List<String> {
            val objects = mutableListOf<String>()
            var depth = 0
            var start = -1
            var inString = false
            var escaped = false
            for (i in arrayContent.indices) {
                val c = arrayContent[i]
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        inString = false
                    }
                    continue
                }
                when (c) {
                    '"' -> inString = true
                    '{' -> {
                        if (depth == 0) start = i
                        depth++
                    }
                    '}' -> {
                        depth--
                        if (depth == 0 && start >= 0) {
                            objects.add(arrayContent.substring(start, i + 1))
                            start = -1
                        }
                    }
                }
            }
            return objects
        }

        private fun unescapeJson(raw: String): String = buildString(raw.length) {
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c == '\\' && i + 1 < raw.length) {
                    when (val next = raw[i + 1]) {
                        '"', '\\', '/' -> append(next)
                        'n' -> append('\n')
                        'r' -> append('\r')
                        't' -> append('\t')
                        'b' -> append('\b')
                        'f' -> append('\u000C')
                        'u' -> if (i + 5 < raw.length) {
                            val code = raw.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code != null) {
                                append(code.toChar())
                                i += 4
                            } else {
                                append("\\u")
                            }
                        } else {
                            append("\\u")
                        }
                        else -> append(next)
                    }
                    i += 2
                } else {
                    append(c)
                    i++
                }
            }
        }
    }
}
