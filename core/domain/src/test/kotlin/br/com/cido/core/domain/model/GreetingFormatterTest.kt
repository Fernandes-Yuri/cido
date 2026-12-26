package br.com.cido.core.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class GreetingFormatterTest {
    @Test
    fun `salutation matches PT-BR periods of the day`() {
        assertEquals("Boa noite", GreetingFormatter.salutationForHour(0))
        assertEquals("Boa noite", GreetingFormatter.salutationForHour(4))
        assertEquals("Bom dia", GreetingFormatter.salutationForHour(5))
        assertEquals("Bom dia", GreetingFormatter.salutationForHour(11))
        assertEquals("Boa tarde", GreetingFormatter.salutationForHour(12))
        assertEquals("Boa tarde", GreetingFormatter.salutationForHour(17))
        assertEquals("Boa noite", GreetingFormatter.salutationForHour(18))
        assertEquals("Boa noite", GreetingFormatter.salutationForHour(23))
    }

    @Test
    fun `blank or null name omits name without falling back to app name`() {
        assertEquals("Bom dia", GreetingFormatter.format(null, 8))
        assertEquals("Boa tarde", GreetingFormatter.format("", 14))
        assertEquals("Boa noite", GreetingFormatter.format("   ", 20))
    }

    @Test
    fun `configured name is trimmed and appended after comma`() {
        assertEquals("Bom dia, Ana", GreetingFormatter.format("  Ana  ", 9))
        assertEquals("Boa tarde, Casa", GreetingFormatter.format("Casa", 15))
        assertEquals("Boa noite, Noite", GreetingFormatter.format("Noite", 22))
    }
}
