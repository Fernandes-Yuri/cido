package br.com.cido.core.vault.provider

import br.com.cido.core.domain.model.BackupDestination
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GoogleDriveAppDataProviderTest {
    private val secretToken = "ya29.super-secret-drive-token-123"

    private class FakeTransport(
        private val responder: (DriveHttpRequest) -> DriveHttpResponse,
    ) : DriveHttpTransport {
        val recordedRequests = mutableListOf<DriveHttpRequest>()

        override suspend fun execute(request: DriveHttpRequest): DriveHttpResponse {
            recordedRequests.add(request)
            return responder(request)
        }
    }

    @Test
    fun rotationPaginatesAndDeletesOnlyOldAutomaticFiles() = runBlocking {
        val transport = FakeTransport { request ->
            when {
                request.method == "DELETE" -> DriveHttpResponse(204, ByteArray(0))
                "pageToken=" in request.url -> DriveHttpResponse(
                    200, """{"files":[{"id":"old","name":"jota-auto-1600000000000.vault"},{"id":"keep","name":"cido-v3.vault"}]}""".toByteArray(),
                )
                else -> {
                    val files = (1..5).joinToString(",") { """{"id":"$it","name":"cido-auto-170000000000$it.vault"}""" }
                    DriveHttpResponse(200, """{"nextPageToken":"more","files":[$files]}""".toByteArray())
                }
            }
        }
        GoogleDriveAppDataProvider(tokenProvider = { secretToken }, transport = transport).rotateAutomatic()
        assertEquals(listOf("GET", "GET", "DELETE"), transport.recordedRequests.map { it.method })
        transport.recordedRequests.take(2).forEach {
            assertTrue("cido-auto-" in it.url && "jota-auto-" in it.url)
        }
        assertTrue(transport.recordedRequests.last().url.endsWith("/old"))
    }

    @Test
    fun `destination is GDRIVE_APPDATA and scope is strictly appdata`() {
        val provider = GoogleDriveAppDataProvider(
            tokenProvider = { secretToken },
            transport = FakeTransport { DriveHttpResponse(200, ByteArray(0)) },
        )
        assertEquals(BackupDestination.GDRIVE_APPDATA, provider.destination)
        assertEquals(
            "https://www.googleapis.com/auth/drive.appdata",
            GoogleDriveAppDataProvider.DRIVE_APPDATA_SCOPE,
        )
    }

    @Test
    fun `write uploads multipart related payload to appDataFolder preserving exact binary bytes`() = runBlocking {
        val binaryPayload = ByteArray(256) { it.toByte() }
        val transport = FakeTransport {
            DriveHttpResponse(
                statusCode = 200,
                body = """{"id":"drv_file_001","name":"cido-20261222-v3.vault","size":"256"}"""
                    .toByteArray(StandardCharsets.UTF_8),
            )
        }
        val provider = GoogleDriveAppDataProvider({ secretToken }, transport)

        val result = provider.write("/tmp/untrusted/cido-20261222-v3.vault", ByteArrayInputStream(binaryPayload))

        assertEquals("gdrive://appDataFolder/drv_file_001", result.uriString)
        assertEquals("cido-20261222-v3.vault", result.fileName)
        assertEquals(256L, result.byteSize)

        val req = transport.recordedRequests.single()
        assertEquals("POST", req.method)
        assertEquals(GoogleDriveAppDataProvider.UPLOAD_MULTIPART_URL, req.url)
        assertEquals("Bearer $secretToken", req.headers["Authorization"])
        assertEquals(
            "multipart/related; boundary=${GoogleDriveAppDataProvider.MULTIPART_BOUNDARY}",
            req.headers["Content-Type"],
        )

        val bodyBytes = req.body!!
        val bodyLatin = String(bodyBytes, StandardCharsets.ISO_8859_1)
        assertTrue(bodyLatin.contains("\"name\":\"cido-20261222-v3.vault\""))
        assertTrue(bodyLatin.contains("\"parents\":[\"appDataFolder\"]"))
        assertTrue(bodyLatin.contains("Content-Type: application/octet-stream"))

        val marker = "Content-Type: application/octet-stream\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1)
        val payloadStart = bodyLatin.indexOf(String(marker, StandardCharsets.ISO_8859_1)) + marker.size
        val extracted = bodyBytes.copyOfRange(payloadStart, payloadStart + binaryPayload.size)
        assertArrayEquals(binaryPayload, extracted)
    }

    @Test
    fun `listAvailable queries appDataFolder filters vault files parses sizes and sorts descending`() = runBlocking {
        val json = """
            {
              "files": [
                {
                  "id": "old_1",
                  "name": "cido-old-v2.vault",
                  "size": "238003",
                  "modifiedTime": "2026-12-20T10:00:00Z"
                },
                {
                  "id": "ignored_txt",
                  "name": "notes.txt",
                  "size": 120,
                  "modifiedTime": "2026-12-22T12:00:00Z"
                },
                {
                  "id": "new_1",
                  "name": "cido-new-v3.vault",
                  "size": 258481,
                  "modifiedTime": "2026-12-22T09:30:15Z"
                }
              ]
            }
        """.trimIndent()
        val transport = FakeTransport {
            DriveHttpResponse(200, json.toByteArray(StandardCharsets.UTF_8))
        }
        val provider = GoogleDriveAppDataProvider({ secretToken }, transport)

        val refs = provider.listAvailable()
        assertEquals(2, refs.size)
        assertEquals("new_1", refs[0].id)
        assertEquals("cido-new-v3.vault", refs[0].fileName)
        assertEquals(258_481L, refs[0].byteSize)
        assertEquals(Instant.parse("2026-12-22T09:30:15Z").toEpochMilli(), refs[0].modifiedAtEpochMs)

        assertEquals("old_1", refs[1].id)
        assertEquals(238_003L, refs[1].byteSize)

        val req = transport.recordedRequests.single()
        assertEquals("GET", req.method)
        assertTrue(req.url.contains("spaces=appDataFolder"))
        assertEquals("Bearer $secretToken", req.headers["Authorization"])
    }

    @Test
    fun `listAvailable returns empty list when files array is empty or absent`() = runBlocking {
        val providerEmpty = GoogleDriveAppDataProvider(
            { secretToken },
            FakeTransport { DriveHttpResponse(200, """{"files":[]}""".toByteArray(StandardCharsets.UTF_8)) },
        )
        assertTrue(providerEmpty.listAvailable().isEmpty())

        val providerAbsent = GoogleDriveAppDataProvider(
            { secretToken },
            FakeTransport { DriveHttpResponse(200, """{}""".toByteArray(StandardCharsets.UTF_8)) },
        )
        assertTrue(providerAbsent.listAvailable().isEmpty())
    }

    @Test
    fun `read downloads alt media using URL-encoded id and preserves exact bytes`() = runBlocking {
        val expected = byteArrayOf(0x4A, 0x4F, 0x54, 0x41, 0x56, 0x4C, 0x54, 0x01, 0x00, 0xFF.toByte())
        val transport = FakeTransport { DriveHttpResponse(200, expected) }
        val provider = GoogleDriveAppDataProvider({ secretToken }, transport)
        val ref = BackupRemoteRef(id = "file/with spaces+1", fileName = "cido-v3.vault", byteSize = expected.size.toLong())

        val out = ByteArrayOutputStream()
        val result = provider.read(ref, out)

        assertEquals(expected.size.toLong(), result.byteSize)
        assertArrayEquals(expected, out.toByteArray())
        val req = transport.recordedRequests.single()
        assertEquals("GET", req.method)
        assertTrue(req.url.endsWith("/file%2Fwith+spaces%2B1?alt=media"))
        assertEquals("Bearer $secretToken", req.headers["Authorization"])
    }

    @Test
    fun `HTTP 401 and 403 map to AuthExpired without leaking token`() = runBlocking {
        for (code in listOf(401, 403)) {
            val provider = GoogleDriveAppDataProvider(
                { secretToken },
                FakeTransport { DriveHttpResponse(code, "bad token $secretToken".toByteArray(StandardCharsets.UTF_8)) },
            )
            try {
                provider.listAvailable()
                fail("Expected AuthExpired for HTTP $code")
            } catch (e: DriveProviderException.AuthExpired) {
                assertFalse("Exception must never leak access token", e.message.orEmpty().contains(secretToken))
            }
        }
    }

    @Test
    fun `HTTP 404 maps to NotFound`() = runBlocking {
        val provider = GoogleDriveAppDataProvider(
            { secretToken },
            FakeTransport { DriveHttpResponse(404, """{"error":"not found"}""".toByteArray(StandardCharsets.UTF_8)) },
        )
        try {
            provider.read(BackupRemoteRef("missing", "missing.vault"), ByteArrayOutputStream())
            fail("Expected NotFound for HTTP 404")
        } catch (_: DriveProviderException.NotFound) {
            // expected
        }
    }

    @Test
    fun `HTTP 500 maps to HttpFailure and redacts access token from error snippet`() = runBlocking {
        val provider = GoogleDriveAppDataProvider(
            { secretToken },
            FakeTransport { DriveHttpResponse(500, "internal error echoing $secretToken".toByteArray(StandardCharsets.UTF_8)) },
        )
        try {
            provider.listAvailable()
            fail("Expected HttpFailure for HTTP 500")
        } catch (e: DriveProviderException.HttpFailure) {
            assertEquals(500, e.statusCode)
            assertFalse("Exception must never leak access token", e.message.orEmpty().contains(secretToken))
            assertTrue(e.message.orEmpty().contains("[redacted]"))
        }
    }

    @Test
    fun `blank token throws AuthExpired before calling transport`() = runBlocking {
        val transport = FakeTransport { DriveHttpResponse(200, ByteArray(0)) }
        val provider = GoogleDriveAppDataProvider({ "   " }, transport)
        try {
            provider.listAvailable()
            fail("Expected AuthExpired for blank token")
        } catch (_: DriveProviderException.AuthExpired) {
            assertTrue(transport.recordedRequests.isEmpty())
        }
    }

    @Test
    fun `HttpUrlConnectionDriveTransport rejects non-HTTPS URLs`() = runBlocking {
        val transport = HttpUrlConnectionDriveTransport()
        try {
            transport.execute(DriveHttpRequest("GET", "http://example.com/insecure"))
            fail("Expected IllegalArgumentException for http:// URL")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `escapeJson properly escapes quotes backslashes and control characters`() {
        assertEquals("a\\\"b\\\\c\\nd\\te", GoogleDriveAppDataProvider.escapeJson("a\"b\\c\nd\te"))
    }
}
