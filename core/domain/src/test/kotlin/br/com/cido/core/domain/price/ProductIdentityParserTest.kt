package br.com.cido.core.domain.price

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductIdentityParserTest {
    @Test
    fun `matches same rice across different brands with identical 5kg weight`() {
        val tioJoao = ProductIdentityParser.parse("ARROZ BRANCO TIPO 1 TIO JOAO 5KG")
        val camil = ProductIdentityParser.parse("Arroz Branco T1 Camil 5kg")

        assertEquals("tio joao", tioJoao.brandNorm)
        assertEquals("camil", camil.brandNorm)
        assertEquals(5_000_000L, tioJoao.measureSignature.massMg)
        assertEquals(5_000_000L, camil.measureSignature.massMg)
        assertEquals(tioJoao.canonicalProductKey, camil.canonicalProductKey)
    }

    @Test
    fun `normalizes 1kg equal to 1000g`() {
        val a = ProductIdentityParser.parse("Café Pilão Tradicional 1kg")
        val b = ProductIdentityParser.parse("Café Melitta Tradicional 1000g")

        assertEquals(1_000_000L, a.measureSignature.massMg)
        assertEquals(1_000_000L, b.measureSignature.massMg)
        assertTrue(a.measureSignature.isStrictlyComparableWith(b.measureSignature))
        assertEquals(a.canonicalProductKey, b.canonicalProductKey)
    }

    @Test
    fun `normalizes 1L equal to 1000ml and 1 litro`() {
        val a = ProductIdentityParser.parse("Leite Integral Piracanjuba 1L")
        val b = ProductIdentityParser.parse("Leite Integral Italac 1000ml")
        val c = ProductIdentityParser.parse("Leite Integral Parmalat 1 litro")

        assertEquals(1_000_000L, a.measureSignature.volumeMicroL)
        assertEquals(a.measureSignature, b.measureSignature)
        assertEquals(a.measureSignature, c.measureSignature)
        assertEquals(a.canonicalProductKey, b.canonicalProductKey)
        assertEquals(a.canonicalProductKey, c.canonicalProductKey)
    }

    @Test
    fun `normalizes decimal kilogram 1,6kg equal to 1600g`() {
        val a = ProductIdentityParser.parse("Sabão em pó Omo 1,6kg")
        val b = ProductIdentityParser.parse("Sabão em pó Brilhante 1600g")

        assertEquals(1_600_000L, a.measureSignature.massMg)
        assertEquals(1_600_000L, b.measureSignature.massMg)
        assertEquals(a.canonicalProductKey, b.canonicalProductKey)
    }

    @Test
    fun `rejects shrinkflation weight difference 120g vs 140g`() {
        val a = ProductIdentityParser.parse("Biscoito Bauducco 140g")
        val b = ProductIdentityParser.parse("Biscoito Bauducco 120g")

        assertFalse(a.measureSignature.isStrictlyComparableWith(b.measureSignature))
        assertNotEquals(a.canonicalProductKey, b.canonicalProductKey)
    }

    @Test
    fun `normalizes pharmaceutical 1g equal to 1000mg and rejects 500mg vs 1g`() {
        val d500 = ProductIdentityParser.parse("Dipirona 500mg 20 comp Medley")
        val dHalfG = ProductIdentityParser.parse("Dipirona 0,5g c/ 20 cp EMS")
        val d1g = ProductIdentityParser.parse("Dipirona 1g 20 cp Neo Química")
        val d1000mg = ProductIdentityParser.parse("Dipirona 1000mg 20 comprimidos Eurofarma")

        assertEquals(500_000L, d500.measureSignature.dosageMcg)
        assertEquals(DosageUnit.MCG, d500.measureSignature.dosageUnit)
        assertEquals(500_000L, dHalfG.measureSignature.dosageMcg)
        assertEquals(1_000_000L, d1g.measureSignature.dosageMcg)
        assertEquals(1_000_000L, d1000mg.measureSignature.dosageMcg)

        assertEquals(d500.canonicalProductKey, dHalfG.canonicalProductKey)
        assertEquals(d1g.canonicalProductKey, d1000mg.canonicalProductKey)
        assertFalse(d500.measureSignature.isStrictlyComparableWith(d1g.measureSignature))
        assertNotEquals(d500.canonicalProductKey, d1g.canonicalProductKey)
    }

    @Test
    fun `rejects different tablet count with identical dosage`() {
        val box10 = ProductIdentityParser.parse("Dipirona 500mg 10 cp Medley")
        val box20 = ProductIdentityParser.parse("Dipirona 500mg 20 cp Medley")

        assertEquals(10, box10.measureSignature.packCount)
        assertEquals(20, box20.measureSignature.packCount)
        assertFalse(box10.measureSignature.isStrictlyComparableWith(box20.measureSignature))
    }

    @Test
    fun `parses mcg and UI dosages cleanly and separates them`() {
        val vitD1000 = ProductIdentityParser.parse("Vitamina D 1000UI 30 caps")
        val vitD2000 = ProductIdentityParser.parse("Vitamina D 2000UI 30 caps")
        val levotiroxina50 = ProductIdentityParser.parse("Levotiroxina 50mcg 30 cp")
        val levotiroxina100 = ProductIdentityParser.parse("Levotiroxina 100mcg 30 cp")

        assertEquals(DosageUnit.UI, vitD1000.measureSignature.dosageUnit)
        assertEquals(1_000L, vitD1000.measureSignature.dosageMcg)
        assertFalse(vitD1000.measureSignature.isStrictlyComparableWith(vitD2000.measureSignature))
        assertEquals(DosageUnit.MCG, levotiroxina50.measureSignature.dosageUnit)
        assertFalse(levotiroxina50.measureSignature.isStrictlyComparableWith(levotiroxina100.measureSignature))
        assertFalse(vitD1000.measureSignature.isStrictlyComparableWith(levotiroxina100.measureSignature))
    }

    @Test
    fun `parses multipack dimensions 6x350ml and 12x350ml`() {
        val pack6 = ProductIdentityParser.parse("Cerveja Heineken 6x350ml")
        val pack12 = ProductIdentityParser.parse("Cerveja Heineken 12x350ml")
        val pack6Brahma = ProductIdentityParser.parse("Cerveja Brahma 6 x 350 ml")

        assertEquals(6, pack6.measureSignature.packCount)
        assertEquals(350_000L, pack6.measureSignature.volumeMicroL)
        assertEquals(12, pack12.measureSignature.packCount)
        assertFalse(pack6.measureSignature.isStrictlyComparableWith(pack12.measureSignature))
        assertTrue(pack6.measureSignature.isStrictlyComparableWith(pack6Brahma.measureSignature))
        assertEquals(pack6.canonicalProductKey, pack6Brahma.canonicalProductKey)
    }

    @Test
    fun `parses toilet paper roll count`() {
        val neve12 = ProductIdentityParser.parse("Papel Higiênico Folha Dupla Neve 12 rolos")
        val personal12 = ProductIdentityParser.parse("Papel Higiênico Folha Dupla Personal 12 rolos")
        val personal16 = ProductIdentityParser.parse("Papel Higiênico Folha Dupla Personal 16 rolos")

        assertEquals(12, neve12.measureSignature.packCount)
        assertEquals("neve", neve12.brandNorm)
        assertEquals(neve12.canonicalProductKey, personal12.canonicalProductKey)
        assertFalse(personal12.measureSignature.isStrictlyComparableWith(personal16.measureSignature))
    }

    @Test
    fun `distinguishes critical dairy qualifiers integral desnatado semidesnatado zero lactose`() {
        val integral = ProductIdentityParser.parse("Leite Integral Piracanjuba 1L")
        val desnatado = ProductIdentityParser.parse("Leite Desnatado Piracanjuba 1L")
        val semi = ProductIdentityParser.parse("Leite Semidesnatado Piracanjuba 1L")
        val zeroLac = ProductIdentityParser.parse("Leite Zero Lactose Piracanjuba 1L")
        val semLac = ProductIdentityParser.parse("Leite Sem Lactose Italac 1L")

        assertNotEquals(integral.criticalQualifiers, desnatado.criticalQualifiers)
        assertNotEquals(integral.criticalQualifiers, semi.criticalQualifiers)
        assertNotEquals(integral.criticalQualifiers, zeroLac.criticalQualifiers)
        assertEquals(zeroLac.criticalQualifiers, semLac.criticalQualifiers)
        assertFalse("zero" in zeroLac.criticalQualifiers)
        assertTrue("zero_lactose" in zeroLac.criticalQualifiers)
    }

    @Test
    fun `distinguishes parboilizado vs branco and po vs liquido`() {
        val branco = ProductIdentityParser.parse("Arroz Branco Tipo 1 Camil 5kg")
        val parbo = ProductIdentityParser.parse("Arroz Parboilizado Tipo 1 Camil 5kg")
        val sabaoPo = ProductIdentityParser.parse("Sabão em pó Omo 1kg")
        val sabaoLiq = ProductIdentityParser.parse("Sabão líquido Omo 1L")

        assertNotEquals(branco.criticalQualifiers, parbo.criticalQualifiers)
        assertNotEquals(sabaoPo.criticalQualifiers, sabaoLiq.criticalQualifiers)
        assertFalse(sabaoPo.measureSignature.isStrictlyComparableWith(sabaoLiq.measureSignature))
    }

    @Test
    fun `distinguishes oil extra virgem and coffee extra forte vs tradicional`() {
        val ev = ProductIdentityParser.parse("Azeite Extra Virgem Gallo 500ml")
        val evAndorinha = ProductIdentityParser.parse("Azeite Extra Virgem Andorinha 500ml")
        val cafeForte = ProductIdentityParser.parse("Café Extra Forte Três Corações 500g")
        val cafeTrad = ProductIdentityParser.parse("Café Tradicional Três Corações 500g")

        assertEquals(ev.canonicalProductKey, evAndorinha.canonicalProductKey)
        assertTrue("extra_virgem" in ev.criticalQualifiers)
        assertNotEquals(cafeForte.criticalQualifiers, cafeTrad.criticalQualifiers)
    }

    @Test
    fun `distinguishes medicine form gotas vs comprimido`() {
        val gotas = ProductIdentityParser.parse("Dipirona 500mg gotas 20ml Medley")
        val comp = ProductIdentityParser.parse("Dipirona 500mg 20 comprimidos Medley")

        assertTrue("gotas" in gotas.criticalQualifiers)
        assertTrue("comprimido" in comp.criticalQualifiers)
        assertFalse(gotas.measureSignature.isStrictlyComparableWith(comp.measureSignature))
    }

    @Test
    fun `handles bulk per-kg items strictly`() {
        val bananaA = ProductIdentityParser.parse("Banana Prata /kg")
        val bananaB = ProductIdentityParser.parse("Banana Prata por quilo")
        val bananaPack = ProductIdentityParser.parse("Banana Prata 1kg")

        assertTrue(bananaA.measureSignature.isPerKg)
        assertTrue(bananaB.measureSignature.isPerKg)
        assertTrue(bananaA.measureSignature.isStrictlyComparableWith(bananaB.measureSignature))
        assertFalse(bananaA.measureSignature.isStrictlyComparableWith(bananaPack.measureSignature))
        assertEquals(bananaA.canonicalProductKey, bananaB.canonicalProductKey)
    }

    @Test
    fun `isPerKgHint marks unlabeled fruit as bulk per-kg`() {
        val parsed = ProductIdentityParser.parse("Tomate Italiano", isPerKgHint = true)
        assertTrue(parsed.measureSignature.isPerKg)
        assertEquals("/kg", parsed.measureSignature.formatCompactPtBr())
    }

    @Test
    fun `never compares explicit measure with missing measure or two missing measures`() {
        val withSize = ProductIdentityParser.parse("Arroz Camil 5kg")
        val noSizeA = ProductIdentityParser.parse("Arroz Camil")
        val noSizeB = ProductIdentityParser.parse("Arroz Tio João")

        assertTrue(withSize.measureSignature.hasExplicitMeasure)
        assertFalse(noSizeA.measureSignature.hasExplicitMeasure)
        assertFalse(withSize.measureSignature.isStrictlyComparableWith(noSizeA.measureSignature))
        assertFalse(noSizeA.measureSignature.isStrictlyComparableWith(noSizeB.measureSignature))
    }

    @Test
    fun `supports multi-word brands longest-match-first`() {
        val t3 = ProductIdentityParser.parse("Café Tradicional Três Corações 500g")
        val nq = ProductIdentityParser.parse("Dipirona 500mg 20 cp Neo Química")
        val db = ProductIdentityParser.parse("Farinha de Trigo Dona Benta 1kg")

        assertEquals("tres coracoes", t3.brandNorm)
        assertEquals("neo quimica", nq.brandNorm)
        assertEquals("dona benta", db.brandNorm)
    }

    @Test
    fun `supports user-learned regional brands`() {
        val regional = ProductIdentityParser.parse(
            rawLabel = "Arroz Branco Tipo 1 Fazenda Sulina 5kg",
            knownUserBrands = setOf("Fazenda Sulina"),
        )
        val tioJoao = ProductIdentityParser.parse("Arroz Branco Tipo 1 Tio João 5kg")

        assertEquals("fazenda sulina", regional.brandNorm)
        assertEquals(tioJoao.canonicalProductKey, regional.canonicalProductKey)
    }

    @Test
    fun `explicit brand takes precedence over lexicon detection`() {
        val parsed = ProductIdentityParser.parse(
            rawLabel = "Leite Integral Marca Própria 1L",
            explicitBrand = "Marca Própria",
        )
        assertEquals("Marca Própria", parsed.brandRaw)
        assertEquals("marca propria", parsed.brandNorm)
        assertFalse(parsed.coreTokens.contains("marca"))
        assertFalse(parsed.coreTokens.contains("propria"))
    }

    @Test
    fun `handles accents and punctuation cleanly`() {
        val a = ProductIdentityParser.parse("Água Mineral com Gás Crystal 500ml")
        val b = ProductIdentityParser.parse("AGUA MINERAL COM GAS BONAFONT 500 ML")

        assertEquals("crystal", a.brandNorm)
        assertEquals("bonafont", b.brandNorm)
        assertEquals(a.canonicalProductKey, b.canonicalProductKey)
    }

    @Test
    fun `distinguishes sparkling vs still water`() {
        val withGas = ProductIdentityParser.parse("Água Mineral com Gás Crystal 500ml")
        val noGas = ProductIdentityParser.parse("Água Mineral sem Gás Crystal 500ml")

        assertTrue("com_gas" in withGas.criticalQualifiers)
        assertTrue("sem_gas" in noGas.criticalQualifiers)
        assertNotEquals(withGas.canonicalProductKey, noGas.canonicalProductKey)
    }

    @Test
    fun `distinguishes soda regular vs zero sugar`() {
        val reg = ProductIdentityParser.parse("Refrigerante Coca-Cola 2L")
        val zero = ProductIdentityParser.parse("Refrigerante Coca-Cola Zero 2L")

        assertTrue("zero" in zero.criticalQualifiers)
        assertFalse("zero" in reg.criticalQualifiers)
        assertNotEquals(reg.criticalQualifiers, zero.criticalQualifiers)
    }

    @Test
    fun `removes packaging stopwords consistently`() {
        val a = ProductIdentityParser.parse("Pacote de Arroz Branco Tipo 1 Camil 5kg")
        val b = ProductIdentityParser.parse("Arroz Branco T1 Camil Emb 5kg")

        assertEquals(a.canonicalProductKey, b.canonicalProductKey)
    }

    @Test
    fun `formats compact measure summaries in PT-BR`() {
        assertEquals("5kg", ProductMeasureSignature(massMg = 5_000_000L).formatCompactPtBr())
        assertEquals("1,6kg", ProductMeasureSignature(massMg = 1_600_000L).formatCompactPtBr())
        assertEquals("500g", ProductMeasureSignature(massMg = 500_000L).formatCompactPtBr())
        assertEquals("1L", ProductMeasureSignature(volumeMicroL = 1_000_000L).formatCompactPtBr())
        assertEquals("350ml", ProductMeasureSignature(volumeMicroL = 350_000L).formatCompactPtBr())
        assertEquals(
            "500mg · 20 un",
            ProductMeasureSignature(dosageMcg = 500_000L, dosageUnit = DosageUnit.MCG, packCount = 20).formatCompactPtBr(),
        )
        assertEquals("/kg", ProductMeasureSignature(isPerKg = true).formatCompactPtBr())
    }

    @Test
    fun `unknown brand returns null without crashing`() {
        val parsed = ProductIdentityParser.parse("Queijo Prato Artesanal 300g")
        assertNull(parsed.brandRaw)
        assertNull(parsed.brandNorm)
        assertNotNull(parsed.leadingRootToken)
        assertEquals(300_000L, parsed.measureSignature.massMg)
    }

    @Test
    fun `ambiguous short brands avoid false positives in everyday Portuguese phrases`() {
        listOf(
            "Pao do dia",
            "Prato do dia",
            "Azeite extra virgem 500ml",
            "Cafe extra forte 500g",
            "Limpeza extra",
            "Iogurte natural receita original 170g",
            "Bolo da dona clara",
            "Lider de vendas",
        ).forEach { phrase ->
            val parsed = ProductIdentityParser.parse(phrase)
            assertNull("Expected null brand for '$phrase', got '${parsed.brandNorm}'", parsed.brandNorm)
        }
    }

    @Test
    fun `ambiguous short brands match when brand or product context is explicit`() {
        assertEquals("dia", ProductIdentityParser.parse("Leite UHT integral Dia 1L").brandNorm)
        assertEquals("dia", ProductIdentityParser.parse("Oferta do dia leite Dia 1L").brandNorm)
        assertEquals("extra", ProductIdentityParser.parse("Arroz tipo 1 marca Extra 5kg").brandNorm)
        assertEquals("original", ProductIdentityParser.parse("Cerveja Original 600ml").brandNorm)
        assertEquals("dona benta", ProductIdentityParser.parse("Farinha de trigo Dona Benta 1kg").brandNorm)
        assertEquals("lider", ProductIdentityParser.parse("Leite UHT integral Lider 1L").brandNorm)
        assertEquals(
            "extra",
            ProductIdentityParser.parse("Arroz tipo 1 5kg", explicitBrand = "Extra").brandNorm,
        )
    }
}
