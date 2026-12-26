package br.com.cido.core.domain.model

/**
 * Time-of-day PT-BR greeting formatter.
 *
 * Avoids displaying the app name as a fallback person name when the user leaves the optional
 * display name blank.
 */
object GreetingFormatter {
    fun salutationForHour(hourOfDay: Int): String = when (hourOfDay) {
        in 5..11 -> "Bom dia"
        in 12..17 -> "Boa tarde"
        else -> "Boa noite"
    }

    fun format(displayName: String?, hourOfDay: Int): String {
        val salutation = salutationForHour(hourOfDay)
        val cleanName = displayName?.trim()?.takeIf { it.isNotEmpty() }
        return if (cleanName == null) salutation else "$salutation, $cleanName"
    }
}
