package br.com.jotta.core.domain.normalize

import br.com.jotta.core.domain.model.EntityId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PtBrNormalizerTest {
    @Test
    fun `normalizeCounterparty strips accents acquirer prefixes legal suffixes and POS ids`() {
        assertEquals(
            "padaria pao quente",
            PtBrNormalizer.normalizeCounterparty("PAG*PADARIA PÃO QUENTE LTDA - ME"),
        )
        assertEquals(
            "uber trip",
            PtBrNormalizer.normalizeCounterparty("MP*UBER *TRIP"),
        )
        assertEquals(
            "supermercado extra",
            PtBrNormalizer.normalizeCounterparty("SUPERMERCADO EXTRA S/A 004215"),
        )
        assertEquals(
            "drogaria raia",
            PtBrNormalizer.normalizeCounterparty("SUMUP*Drogaria Raia 12.345.678/0001-99"),
        )
        assertEquals(
            "tok stok",
            PtBrNormalizer.normalizeCounterparty("TOK&STOK S.A."),
        )
    }

    @Test
    fun `parseMoneyCents handles PT-BR US integer negative and malformed formats`() {
        assertEquals(123_456L, PtBrNormalizer.parseMoneyCents("R$ 1.234,56"))
        assertEquals(123_456L, PtBrNormalizer.parseMoneyCents("1234,56"))
        assertEquals(1_250L, PtBrNormalizer.parseMoneyCents("12,5"))
        assertEquals(1_500L, PtBrNormalizer.parseMoneyCents("R$ 15"))
        assertEquals(120_000L, PtBrNormalizer.parseMoneyCents("1.200"))
        assertEquals(129_990L, PtBrNormalizer.parseMoneyCents("1,299.90"))
        assertEquals(999L, PtBrNormalizer.parseMoneyCents("9.99"))
        assertEquals(-4_590L, PtBrNormalizer.parseMoneyCents("- R$ 45,90"))
        assertEquals(-4_590L, PtBrNormalizer.parseMoneyCents("−R$ 45,90"))
        assertNull(PtBrNormalizer.parseMoneyCents(""))
        assertNull(PtBrNormalizer.parseMoneyCents("abc"))
        assertNull(PtBrNormalizer.parseMoneyCents("R$ - - 10,00"))
    }

    @Test
    fun `parsePositiveMoneyCents rejects zero and negatives`() {
        assertEquals(1L, PtBrNormalizer.parsePositiveMoneyCents("R$ 0,01"))
        assertNull(PtBrNormalizer.parsePositiveMoneyCents("R$ 0,00"))
        assertNull(PtBrNormalizer.parsePositiveMoneyCents("-R$ 5,00"))
    }

    @Test
    fun `parseDatePtBr supports BR ISO written PT-BR and short dates`() {
        val br = PtBrNormalizer.parseDatePtBr("21/12/2026 às 14:35")
        assertNotNull(br)
        assertEquals("2026-12", br!!.yearMonthIso)
        assertEquals(-180, br.zoneOffsetMinutes)

        val written = PtBrNormalizer.parseDatePtBr("05 de mar de 2026")
        assertNotNull(written)
        assertEquals("2026-03", written!!.yearMonthIso)

        val short = PtBrNormalizer.parseDatePtBr("14/02", defaultYear = 2026)
        assertNotNull(short)
        assertEquals("2026-02", short!!.yearMonthIso)

        val iso = PtBrNormalizer.parseDatePtBr("2026-12-21T10:15:00Z")
        assertNotNull(iso)
        assertEquals(0, iso!!.zoneOffsetMinutes)
        assertEquals("2026-12", iso.yearMonthIso)

        assertNull(PtBrNormalizer.parseDatePtBr("31/02/2026"))
        assertNull(PtBrNormalizer.parseDatePtBr("invalida"))
    }

    @Test
    fun `formatMoneyCents formats PT-BR currency and supports masking`() {
        assertEquals("R$ 0,00", PtBrNormalizer.formatMoneyCents(0L))
        assertEquals("R$ 1.234,56", PtBrNormalizer.formatMoneyCents(123_456L))
        assertEquals("−R$ 45,90", PtBrNormalizer.formatMoneyCents(-4_590L))
        assertEquals("1.234,56", PtBrNormalizer.formatMoneyCents(123_456L, includeSymbol = false))
        assertEquals("R$ •••,••", PtBrNormalizer.formatMoneyCents(123_456L, masked = true))
    }

    @Test
    fun `counterpartySimilarityMilli ranks identical and contained names high`() {
        assertEquals(1_000, PtBrNormalizer.counterpartySimilarityMilli("padaria central", "padaria central"))
        assertTrue(PtBrNormalizer.counterpartySimilarityMilli("padaria central", "padaria central sp") >= 800)
        assertTrue(PtBrNormalizer.counterpartySimilarityMilli("uber trip", "farmacia raia") < 500)
        assertEquals(0, PtBrNormalizer.counterpartySimilarityMilli("", "uber"))
    }

    @Test
    fun `EntityId generates valid UUIDv4 values`() {
        val id = EntityId.newUuidV4()
        assertTrue(EntityId.isValidUuidV4(id))
        assertFalse(EntityId.isValidUuidV4("not-a-uuid"))
    }

    @Test
    fun `formatYearMonthPtBr formats all 12 months and falls back safely on invalid input`() {
        val expected = listOf(
            "2026-01" to "Janeiro 2026",
            "2026-02" to "Fevereiro 2026",
            "2026-03" to "Março 2026",
            "2026-04" to "Abril 2026",
            "2026-05" to "Maio 2026",
            "2026-06" to "Junho 2026",
            "2026-07" to "Julho 2026",
            "2026-08" to "Agosto 2026",
            "2026-09" to "Setembro 2026",
            "2026-10" to "Outubro 2026",
            "2026-11" to "Novembro 2026",
            "2026-12" to "Dezembro 2026",
        )
        expected.forEach { (iso, ptBr) ->
            assertEquals(ptBr, PtBrNormalizer.formatYearMonthPtBr(iso))
        }
        assertEquals("2026-13", PtBrNormalizer.formatYearMonthPtBr("2026-13"))
        assertEquals("invalido", PtBrNormalizer.formatYearMonthPtBr("invalido"))
        assertEquals("", PtBrNormalizer.formatYearMonthPtBr(""))
    }

    @Test
    fun `maskMonetaryAmountsInText masks PT-BR amounts across mixed sentences`() {
        assertEquals(
            "Receitas: R$ •••,•• · Despesas: R$ •••,••.",
            PtBrNormalizer.maskMonetaryAmountsInText("Receitas: R$ 0,00 · Despesas: R$ 0,00."),
        )
        assertEquals(
            "Saldo atualizado: R$ •••,•• no período.",
            PtBrNormalizer.maskMonetaryAmountsInText("Saldo atualizado: R$ 1.234,56 no período."),
        )
        assertEquals(
            "Variação negativa: R$ •••,••",
            PtBrNormalizer.maskMonetaryAmountsInText("Variação negativa: -R$ 45,90"),
        )
        assertEquals(
            "Diferença de R$ •••,•• contra R$ •••,••.",
            PtBrNormalizer.maskMonetaryAmountsInText("Diferença de −R$ 12,30 contra + R$ 99,99."),
        )
        assertEquals(
            "Valor alto: R$ •••,••",
            PtBrNormalizer.maskMonetaryAmountsInText("Valor alto: R$ 12.345.678,90"),
        )
        assertEquals(
            "Sem espaço: R$ •••,••!",
            PtBrNormalizer.maskMonetaryAmountsInText("Sem espaço: R$9,90!"),
        )
        assertEquals(
            "Nenhuma cifra nesta frase.",
            PtBrNormalizer.maskMonetaryAmountsInText("Nenhuma cifra nesta frase."),
        )
        assertEquals("", PtBrNormalizer.maskMonetaryAmountsInText(""))
    }
}
