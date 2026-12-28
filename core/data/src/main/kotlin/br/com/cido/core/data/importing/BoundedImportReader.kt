package br.com.cido.core.data.importing

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

data class ImportedText(val content: String, val encoding: String, val byteCount: Int)

object ImportLimits {
    const val MAX_BYTES = 5 * 1024 * 1024
    const val MAX_LINES = 100_000
    const val MAX_RECORDS = 10_000
    const val MAX_CSV_RECORD_CHARS = 65_536
    const val DESCRIPTION = "Use um arquivo de até 5 MiB, 100 mil linhas e 10 mil lançamentos. Exporte um período menor no banco."
}

/** Bounded chunks are checked even when a provider reports no length or an incorrect length. */
object BoundedImportReader {
    fun read(input: InputStream, ofx: Boolean, checkCancellation: () -> Unit = {}): ImportedText {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(65_536)
        while (true) {
            checkCancellation()
            val size = input.read(buffer)
            if (size < 0) break
            require(size <= ImportLimits.MAX_BYTES - output.size()) { ImportLimits.DESCRIPTION }
            output.write(buffer, 0, size)
        }
        val bytes = output.toByteArray()
        require(bytes.isNotEmpty()) { "O arquivo está vazio. Escolha um extrato OFX ou CSV." }
        try {
            val bom = when {
                bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> 3 to StandardCharsets.UTF_8
                bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> 2 to StandardCharsets.UTF_16LE
                bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> 2 to StandardCharsets.UTF_16BE
                else -> null
            }
            val header = String(bytes, 0, minOf(bytes.size, 512), StandardCharsets.ISO_8859_1)
            val declared = if (ofx) {
                Regex("""(?im)^CHARSET:\s*(1252|WINDOWS-1252|8859-1|ISO-8859-1)\s*$""").find(header)?.groupValues?.get(1)
            } else null
            val charset = bom?.second ?: when (declared?.uppercase()) {
                "1252", "WINDOWS-1252" -> Charset.forName("windows-1252")
                "8859-1", "ISO-8859-1" -> StandardCharsets.ISO_8859_1
                else -> StandardCharsets.UTF_8
            }
            fun decode(using: Charset): String = using.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, bom?.first ?: 0,
                    bytes.size - (bom?.first ?: 0))).toString()
            var effective = charset
            val text = try { decode(charset) } catch (invalid: java.nio.charset.CharacterCodingException) {
                require(bom == null && declared == null) { "Codificação inválida. Exporte em UTF-8, UTF-16 com BOM ou Windows-1252." }
                effective = Charset.forName("windows-1252")
                try { decode(effective) } catch (_: java.nio.charset.CharacterCodingException) {
                    throw IllegalArgumentException("Codificação inválida. Exporte em UTF-8 ou Windows-1252.", invalid)
                }
            }
            var lines = 1
            text.forEachIndexed { index, char ->
                if (index % 1024 == 0) checkCancellation()
                require(!char.isISOControl() || char in "\n\r\t") { "O arquivo contém dados binários. Escolha um extrato OFX ou CSV de texto." }
                if (char == '\n') require(++lines <= ImportLimits.MAX_LINES) { ImportLimits.DESCRIPTION }
            }
            if (ofx) require(Regex("""<OFX(?:\s|>)""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                "Cabeçalho OFX não encontrado. Exporte novamente o extrato no formato OFX."
            }
            return ImportedText(text, effective.name(), bytes.size)
        } finally { bytes.fill(0); buffer.fill(0) }
    }
}
