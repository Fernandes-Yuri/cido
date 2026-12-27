package br.com.cido.core.domain.price

import br.com.cido.core.domain.model.ExactMoneyMath
import br.com.cido.core.domain.model.PriceKind
import org.junit.Assert.*
import org.junit.Test

class MarketSpeechTest {
    private fun read(s: String) = requireNotNull(MarketSpeech.parse(s)) { s }

    @Test fun shelfPrice() {
        for (s in listOf("Cido, anota ai duas azeitonas de 300g, 8,99$ cada uma.",
            "duas azeitonas de 300 gramas, oito e noventa e nove cada", "2 azeitonas de 300 g R$ 8,99 cada")) {
            val item = read(s)
            val product = ProductIdentityParser.parse(item.title)
            assertNull(product.brandRaw)
            assertEquals(300000L, product.measureSignature.massMg)
            assertEquals(PriceBasis.EACH, item.basis)
            assertEquals(2000L, item.quantity)
            assertEquals(899L, item.cents)
            assertEquals(1798L, ExactMoneyMath.lineTotalCents(item.cents, item.quantity))
        }
    }

    @Test fun packagesAndWeight() {
        val milk = read("Três leites Piracanjuba de um litro a cinco e cinquenta")
        assertEquals(550L, milk.cents)
        assertEquals(3000L, milk.quantity)
        assertEquals("piracanjuba", ProductIdentityParser.parse(milk.title).brandNorm)
        assertEquals(1000000L, ProductIdentityParser.parse(milk.title).measureSignature.volumeMicroL)
        val cheese = read("Meio quilo de queijo a quarenta reais o quilo")
        assertEquals(500L, cheese.quantity)
        assertTrue(cheese.perKg)
        assertEquals(2000L, ExactMoneyMath.lineTotalCents(cheese.cents, cheese.quantity))
        val rice = read("Um arroz de cinco quilos por vinte e nove e noventa")
        assertFalse(rice.perKg)
        assertEquals(2990L, rice.cents)
        assertEquals(5000000L, ProductIdentityParser.parse(rice.title).measureSignature.massMg)
        assertEquals(12, ProductIdentityParser.parse(read("Uma dúzia de ovos por doze reais").title).measureSignature.packCount)
        assertEquals(PriceKind.CLUB, read("Café de quinhentos gramas, preço do clube, vinte reais").kind)
    }

    @Test fun lotsAndIncompleteCommands() {
        val pair = read("Dois detergentes por cinco reais os dois").resolved()
        assertEquals(250L, pair.cents)
        val unclear = read("Duas azeitonas por 8,99")
        assertEquals(PriceBasis.ASK, unclear.basis)
        assertEquals(1000L, unclear.resolved(PriceBasis.LOT).quantity)
        assertEquals(899L, unclear.resolved(PriceBasis.LOT).cents)
        for (s in listOf("sal", "azeitonas de 300g", "zero bananas a dois", "feijão 2,999",
            "um pão a -2", "dois por 4", "quanto custa 1", "duas bananas por cinco reais os três"))
            assertNull(s, MarketSpeech.parse(s))
        assertEquals("750 g", formatQuantity(750, true))
        assertEquals("1,5 kg", formatQuantity(1500, true))
        assertEquals("1 un", formatQuantity(1000, false))
    }
}

class MarketCommandTest {
    @Test fun corrections() {
        assertEquals(MarketCommand.RemoveLast, MarketCommand.parse("Cido, tira o último item"))
        assertEquals(MarketCommand.Subtotal, MarketCommand.parse("quanto está dando a compra?"))
        assertEquals(MarketCommand.Correct("azeitonas", quantity = 3000),
            MarketCommand.parse("na verdade eram três azeitonas"))
        assertEquals(MarketCommand.Correct("cafe", price = 1990),
            MarketCommand.parse("corrige o café para dezenove e noventa"))
        assertEquals(MarketCommand.Remaining(20000), MarketCommand.parse("quanto falta para chegar em duzentos reais?"))
        assertEquals(MarketCommand.History("arroz"), MarketCommand.parse("qual era o preço desse arroz da última vez?"))
        assertNull(MarketCommand.parse("finaliza a compra"))
    }

    @Test fun exactThresholds() {
        assertEquals(BudgetLevel.OK, BudgetLevel.forTotal(80, 101))
        assertEquals(BudgetLevel.EIGHTY, BudgetLevel.forTotal(81, 101))
        assertEquals(BudgetLevel.NINETY, BudgetLevel.forTotal(91, 101))
        assertEquals(BudgetLevel.FULL, BudgetLevel.forTotal(101, 101))
        assertEquals(BudgetLevel.OVER, BudgetLevel.forTotal(102, 101))
    }
}

class PlanMatcherTest {
    @Test fun requiresEnoughItemsAndUnambiguousPackages() {
        val small = "Azeitonas de 300 g" to 1000L
        val large = "Azeitonas 500g" to 1000L
        assertFalse(PlanMatcher.bought("duas azeitonas", listOf(small)))
        assertTrue(PlanMatcher.bought("duas azeitonas", listOf(small, small)))
        assertFalse(PlanMatcher.bought("azeitonas", listOf(small, large)))
        assertTrue(PlanMatcher.bought("azeitonas 500 gramas", listOf(small, large)))
        assertFalse(PlanMatcher.bought("azeitonas", listOf("Azeitonas pretas" to 1000L)))
        assertTrue(PlanMatcher.bought("leite das crianças", listOf("Leite integral 1L" to 1000L)) {
            if (it == "leite das crianças") "Leite integral 1L" else it
        })
    }
}
