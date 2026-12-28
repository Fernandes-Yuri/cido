package br.com.cido.ui.market

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarketPlanSerializationTest {
    @Test
    fun `planned items round-trip preserving tri-state checked flag`() {
        val items = listOf(
            Planned("Café \"Torrado\""),
            Planned("Leite integral", checked = true),
            Planned("Banana prata", checked = false),
        )
        val decoded = parsePlan(items.encode())
        assertEquals(items, decoded)
        assertNull(decoded[0].checked)
    }

    @Test
    fun `market preferences round-trip and resolve nicknames`() {
        val prefs = parseMarketPreferences("""{"vibrate":true,"sound":false,"aliases":{"azeitona":"Azeitona verde 300 g"}}""")
        assertEquals(true, prefs.vibrate)
        assertEquals(false, prefs.sound)
        assertEquals("Azeitona verde 300 g", prefs.resolveName("Azeitona"))

        val updated = prefs.withNickname("Pão", "Pão francês").withNickname("Azeitona", "")
        val decoded = parseMarketPreferences(updated.encode())
        assertEquals("Pão francês", decoded.resolveName("pao"))
        assertEquals("Azeitona", decoded.resolveName("Azeitona"))
    }
}
