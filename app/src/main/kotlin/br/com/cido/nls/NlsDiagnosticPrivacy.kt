package br.com.cido.nls

object NlsDiagnosticPrivacy {
    const val DETAIL_DURATION_MS = 15L * 60L * 1_000L
    private val authenticationText = Regex("""(?i)\b(otp|token|c[oó]digo|senha|autentica\w*|verifica\w*)\b""")
    private val email = Regex("""\b[^\s@]+@[^\s@]+\b""")
    private val uuid = Regex("""(?i)\b[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\b""")
    private val numbers = Regex("""\b\d(?:[.\s/\-]*\d){3,}\b""")

    fun sanitize(event: NlsDiagnosticEvent, detailsEnabled: Boolean): NlsDiagnosticEvent {
        val source = event.previewText.take(2_000)
        val allowDetails = detailsEnabled && event.outcome in setOf(
            NlsEventOutcome.CONFIRMED, NlsEventOutcome.PENDING_REVIEW, NlsEventOutcome.DUPLICATE,
        ) &&
            !authenticationText.containsMatchIn(source)
        val preview = if (!allowDetails) "" else source
            .replace(email, "[identificador]")
            .replace(uuid, "[identificador]")
            .replace(numbers, "[identificador]")
            .replace(Regex("\\s+"), " ").trim().take(320)
        return event.copy(previewText = preview, amountCents = event.amountCents.takeIf { allowDetails })
    }
}
