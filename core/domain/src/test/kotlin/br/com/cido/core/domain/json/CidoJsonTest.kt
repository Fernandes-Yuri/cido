package br.com.cido.core.domain.json

import br.com.cido.core.domain.model.BlockSetting
import br.com.cido.core.domain.model.DashboardBlock
import br.com.cido.core.domain.model.DashboardLayoutConfig
import br.com.cido.core.domain.model.RuleExplanation
import br.com.cido.core.domain.model.RuleSource
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CidoJsonTest {
    @Test
    fun `rule explanation round-trips with unicode and escaped quotes`() {
        val original = RuleExplanation(
            ruleId = "rule-1",
            source = RuleSource.USER,
            matchedToken = "café \"especial\"",
            reasonText = "Regra para alimentação: pão de queijo e café.",
        )
        val encoded = RuleExplanationJson.encode(original)
        val decoded = RuleExplanationJson.decode(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun `rule explanation decodes legacy json with unicode escape and unknown fields`() {
        val legacy = """{"source":"LEARNED","reasonText":"Classifica\u00e7\u00e3o aprendida","extra":true}"""
        val decoded = RuleExplanationJson.decode(legacy)
        assertNotNull(decoded)
        assertEquals(RuleSource.LEARNED, decoded!!.source)
        assertEquals("Classificação aprendida", decoded.reasonText)
        assertNull(decoded.ruleId)
        assertNull(decoded.matchedToken)
    }

    @Test
    fun `dashboard layout config round-trips preserving exact format`() {
        val config = DashboardLayoutConfig(
            listOf(
                BlockSetting(DashboardBlock.GOALS, visible = true),
                BlockSetting(DashboardBlock.BUDGETS, visible = false),
                BlockSetting(DashboardBlock.KPIS, visible = true),
            ),
        )
        val json = config.toJson()
        assertEquals("""["GOALS","-BUDGETS","KPIS"]""", json)
        val parsed = DashboardLayoutConfig.parse(json)
        assertEquals(DashboardBlock.GOALS, parsed.items[0].block)
        assertEquals(true, parsed.items[0].visible)
        assertEquals(DashboardBlock.BUDGETS, parsed.items[1].block)
        assertEquals(false, parsed.items[1].visible)
        assertEquals(DashboardBlock.KPIS, parsed.items[2].block)
        assertEquals(true, parsed.items[2].visible)
        assertEquals(DashboardBlock.entries.size, parsed.items.size)
    }

    @Test
    fun `seen tutorials codec deduplicates and tolerates corrupted json`() {
        val added = SeenTutorialsJson.add("""["tour"]""", "START_17")
        val deduped = SeenTutorialsJson.add(added, "tour")
        assertEquals(listOf("tour", "START_17"), SeenTutorialsJson.decode(deduped))
        assertEquals(emptyList<String>(), SeenTutorialsJson.decode("{broken"))
    }

    @Test
    fun `stored ocr candidate dto round-trips cleanly`() {
        val items = listOf(
            StoredOcrCandidateJson(
                priceCents = 899L,
                priceKind = "CLUB",
                minQtyMilli = 1_000L,
                rawText = "R$ 8,99 \"Clube\"",
                programName = "Cliente Mais",
            ),
        )
        val json = CidoJson.encodeToString(items)
        assertEquals(items, CidoJson.decodeFromString<List<StoredOcrCandidateJson>>(json))
    }
}
