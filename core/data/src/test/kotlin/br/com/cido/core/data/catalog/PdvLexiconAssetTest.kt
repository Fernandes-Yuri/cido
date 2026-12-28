package br.com.cido.core.data.catalog

import br.com.cido.core.domain.price.PdvLexicon
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdvLexiconAssetTest {
    private fun locateLexiconAsset(): File =
        listOf(
            File("src/main/assets/pdv_lexicon_ptbr.json"),
            File("core/data/src/main/assets/pdv_lexicon_ptbr.json"),
        ).firstOrNull { it.isFile }
            ?: error("Could not locate pdv_lexicon_ptbr.json from ${File(".").absolutePath}")

    @Test
    fun `pdv lexicon asset loads cleanly with rich cleaning hygiene pharmacy and grocery coverage`() {
        val lexicon = PdvLexicon.fromJson(locateLexiconAsset().readText(Charsets.UTF_8))
        assertTrue("Expected >= 380 entries, got ${lexicon.size}", lexicon.size >= 380)

        // Cleaning & Hygiene
        assertEquals("sabao", lexicon.expandToken("sab"))
        assertEquals("detergente", lexicon.expandToken("det"))
        assertEquals("amaciante", lexicon.expandToken("amac"))
        assertEquals("desinfetante", lexicon.expandToken("desinf"))
        assertEquals("shampoo", lexicon.expandToken("sh"))
        assertEquals("condicionador", lexicon.expandToken("cond"))
        assertEquals("creme dental", lexicon.expandToken("cr dent"))
        assertEquals("fralda", lexicon.expandToken("frald"))
        assertEquals("papel higienico", lexicon.expandToken("pap hig"))

        // Pharmacy
        assertEquals("dipirona", lexicon.expandToken("dip"))
        assertEquals("paracetamol", lexicon.expandToken("parac"))
        assertEquals("omeprazol", lexicon.expandToken("omep"))
        assertEquals("losartana", lexicon.expandToken("losart"))
        assertEquals("comprimido", lexicon.expandToken("cpr"))

        // Dairy / Grocery / Meat
        assertEquals("leite", lexicon.expandToken("lt"))
        assertEquals("queijo", lexicon.expandToken("qjo"))
        assertEquals("requeijao", lexicon.expandToken("req"))
        assertEquals("biscoito", lexicon.expandToken("bisc"))
        assertEquals("recheado", lexicon.expandToken("rech"))
        assertEquals("frango", lexicon.expandToken("frg"))

        val expanded = lexicon.expandPhraseTokens(listOf("LT", "INT", "CR", "DENT", "PAP", "HIG"))
        assertEquals(listOf("leite", "integral", "creme", "dental", "papel", "higienico"), expanded)
    }
}
