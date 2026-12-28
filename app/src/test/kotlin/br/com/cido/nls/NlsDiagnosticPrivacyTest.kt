package br.com.cido.nls

import org.junit.Assert.*
import org.junit.Test

class NlsDiagnosticPrivacyTest {
    private fun event(text: String, outcome: NlsEventOutcome = NlsEventOutcome.CONFIRMED) =
        NlsDiagnosticEvent(1L, "synthetic.bank", "Banco sintético", outcome, "Diagnóstico", 123L, text)

    @Test
    fun `default diagnostics contain neither notification text nor financial amount`() {
        val sanitized = NlsDiagnosticPrivacy.sanitize(event("Pagamento sintético"), false)
        assertEquals("", sanitized.previewText)
        assertNull(sanitized.amountCents)
    }

    @Test
    fun `details mask identifiers and never retain authentication messages`() {
        val sanitized = NlsDiagnosticPrivacy.sanitize(event("CPF 000.000.000-00 cartão 0000 0000 0000 0000 user@example.invalid"), true)
        assertFalse(sanitized.previewText.contains("0000"))
        assertFalse(sanitized.previewText.contains("@"))
        for (message in listOf("Código 987654", "Token ABC-123", "Senha temporária 987654")) {
            assertEquals("", NlsDiagnosticPrivacy.sanitize(event(message), true).previewText)
        }
        val ignored = NlsDiagnosticPrivacy.sanitize(event("Mensagem qualquer 987654", NlsEventOutcome.IGNORED_MARKETING), true)
        assertEquals("", ignored.previewText)
        assertNull(ignored.amountCents)
    }
}
