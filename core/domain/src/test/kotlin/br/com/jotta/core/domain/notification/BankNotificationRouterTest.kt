package br.com.jotta.core.domain.notification

import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionStatus
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BankNotificationRouterTest {

    @Test
    fun `catalog exposes exactly 22 Brazilian bank entries`() {
        assertEquals(22, BrazilianBankCatalog.ALL.size)
        val packages = BrazilianBankCatalog.ALL.flatMap { it.packageNames }
        assertEquals(packages.size, packages.distinct().size)
        packages.forEach { assertNotNull(BrazilianBankCatalog.findByPackage(it)) }
        assertNotNull(BrazilianBankCatalog.findByPackage("com.nu.production"))
        assertNotNull(BrazilianBankCatalog.findByPackage("com.itau.iti"))
        assertNotNull(BrazilianBankCatalog.findByPackage("br.gov.caixa.tem"))
        assertNull(BrazilianBankCatalog.findByPackage("com.unknown.app"))
    }

    @Test
    fun `nubank compra aprovada parses expense amount and merchant`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.nu.production",
            title = "Compra aprovada",
            text = "Compra aprovada no valor de R$ 42,90 em PADARIA PAO QUENTE no cartao final 1234",
        )
        assertNotNull(result)
        assertEquals(4_290L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
        assertEquals(TransactionStatus.CONFIRMED, result.status)
        assertTrue(result.counterpartyNorm.contains("padaria"))
        assertTrue(result.matchedKeywords.contains("bank:nubank"))
    }

    @Test
    fun `nubank pix recebido parses income`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.nu.production",
            title = "Transferência recebida",
            text = "Você recebeu uma transferência de R$ 150,00 de MARIA SILVA",
        )
        assertNotNull(result)
        assertEquals(15_000L, result!!.amountCents)
        assertEquals(TransactionDirection.INCOME, result.direction)
        assertTrue(result.counterpartyNorm.contains("maria silva"))
    }

    @Test
    fun `nubank pix enviado parses expense`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.nu.production",
            title = "Pix enviado",
            text = "Pix enviado de R$ 80,00 para CARLOS ALBERTO",
        )
        assertNotNull(result)
        assertEquals(8_000L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
        assertTrue(result.counterpartyNorm.contains("carlos"))
    }

    @Test
    fun `nubank pix recebido short format parses income`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.nu.production",
            title = "Pix recebido",
            text = "Pix recebido R$ 220,00 de ANA SOUZA",
        )
        assertNotNull(result)
        assertEquals(22_000L, result!!.amountCents)
        assertEquals(TransactionDirection.INCOME, result.direction)
    }

    @Test
    fun `inter compra aprovada parses expense`() {
        val result = BankNotificationRouter.parse(
            packageName = "br.com.intermedium",
            title = "Inter",
            text = "Compra aprovada: R$ 55,40 em POSTO SHELL",
        )
        assertNotNull(result)
        assertEquals(5_540L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
        assertTrue(result.matchedKeywords.contains("bank:inter"))
    }

    @Test
    fun `inter pix recebido parses income`() {
        val result = BankNotificationRouter.parse(
            packageName = "br.com.intermedium",
            title = "Pix recebido",
            text = "Pix recebido: R$ 89,50 de JOAO SOUZA",
        )
        assertNotNull(result)
        assertEquals(8_950L, result!!.amountCents)
        assertEquals(TransactionDirection.INCOME, result.direction)
    }

    @Test
    fun `itau compra credito parses expense`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.itau",
            title = "Itaú Cartões",
            text = "Compra no credito aprovada no valor de R$ 199,90 em FARMACIA DROGASIL final 5678",
        )
        assertNotNull(result)
        assertEquals(19_990L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
        assertTrue(result.counterpartyNorm.contains("drogasil"))
    }

    @Test
    fun `itau estorno parses income`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.itau.pers",
            title = "Estorno",
            text = "Estorno recebido de R$ 35,00 em UBER TRIP",
        )
        assertNotNull(result)
        assertEquals(3_500L, result!!.amountCents)
        assertEquals(TransactionDirection.INCOME, result.direction)
    }

    @Test
    fun `itau iti falls back cleanly for generic pix`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.itau.iti",
            title = "iti",
            text = "Pix enviado para MERCADO BAIRRO de R$ 32,10",
        )
        assertNotNull(result)
        assertEquals(3_210L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
    }

    @Test
    fun `banco do brasil compra parses expense`() {
        val result = BankNotificationRouter.parse(
            packageName = "br.com.bb.android",
            title = "BB",
            text = "Compra aprovada de R$ 120,00 em SUPERMERCADO EXTRA",
        )
        assertNotNull(result)
        assertEquals(12_000L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
    }

    @Test
    fun `banco do brasil pix recebido parses income`() {
        val result = BankNotificationRouter.parse(
            packageName = "br.com.bb.android",
            title = "Banco do Brasil",
            text = "Pix recebido de EMPRESA BETA no valor de R$ 2.500,00",
        )
        assertNotNull(result)
        assertEquals(250_000L, result!!.amountCents)
        assertEquals(TransactionDirection.INCOME, result.direction)
        assertTrue(result.counterpartyNorm.contains("empresa beta"))
    }

    @Test
    fun `bradesco compra aprovada parses expense`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.bradesco",
            title = "Bradesco",
            text = "Compra aprovada R$ 88,00 em LOJA RENNER",
        )
        assertNotNull(result)
        assertEquals(8_800L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
    }

    @Test
    fun `bradesco boleto pago parses expense`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.bradesco",
            title = "Bradesco",
            text = "Boleto pago R$ 310,45 para CONCESSIONARIA ENERGIA",
        )
        assertNotNull(result)
        assertEquals(31_045L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
    }

    @Test
    fun `santander compra aprovada parses expense`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.santander.app",
            title = "Santander",
            text = "Compra aprovada no cartao final 9988 de R$ 74,00 em RESTAURANTE SABOR",
        )
        assertNotNull(result)
        assertEquals(7_400L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
    }

    @Test
    fun `caixa tem debito realizado parses expense`() {
        val result = BankNotificationRouter.parse(
            packageName = "br.gov.caixa.tem",
            title = "CAIXA Tem",
            text = "Debito realizado de R$ 68,20 em SUPERMERCADO CENTRAL",
        )
        assertNotNull(result)
        assertEquals(6_820L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
    }

    @Test
    fun `caixa principal compra aprovada parses expense`() {
        val result = BankNotificationRouter.parse(
            packageName = "br.com.gabba.Caixa",
            title = "CAIXA",
            text = "Compra aprovada de R$ 49,90 em PADARIA CENTRAL",
        )
        assertNotNull(result)
        assertEquals(4_990L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
    }

    @Test
    fun `c6 compra debito parses expense`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.c6bank.app",
            title = "C6 Bank",
            text = "Compra aprovada no debito R$ 23,50 em UBER TRIP",
        )
        assertNotNull(result)
        assertEquals(2_350L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
    }

    @Test
    fun `mercado pago pagamento parses expense`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.mercadopago.wallet",
            title = "Mercado Pago",
            text = "Você pagou R$ 119,00 para LOJA EXEMPLO",
        )
        assertNotNull(result)
        assertEquals(11_900L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
    }

    @Test
    fun `mercado pago dinheiro recebido parses income`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.mercadopago.wallet",
            title = "Mercado Pago",
            text = "Dinheiro recebido R$ 75,00 de PEDRO LIMA",
        )
        assertNotNull(result)
        assertEquals(7_500L, result!!.amountCents)
        assertEquals(TransactionDirection.INCOME, result.direction)
    }

    @Test
    fun `picpay voce pagou parses expense`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.picpay",
            title = "PicPay",
            text = "Você pagou R$ 29,90 para LANCHONETE TOP",
        )
        assertNotNull(result)
        assertEquals(2_990L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
    }

    @Test
    fun `picpay voce recebeu parses income`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.picpay",
            title = "PicPay",
            text = "Você recebeu R$ 45,00 de ANA PAULA",
        )
        assertNotNull(result)
        assertEquals(4_500L, result!!.amountCents)
        assertEquals(TransactionDirection.INCOME, result.direction)
    }

    @Test
    fun `rejects cashback marketing notification`() {
        assertNull(
            BankNotificationRouter.parse(
                packageName = "com.nu.production",
                title = "Cashback disponível!",
                text = "Ganhe R$ 50,00 de cashback disponível na oferta especial.",
            ),
        )
    }

    @Test
    fun `rejects otp verification token notification`() {
        assertNull(
            BankNotificationRouter.parse(
                packageName = "com.itau",
                title = "Código de verificação",
                text = "Seu token é 123456. Não compartilhe.",
            ),
        )
    }

    @Test
    fun `rejects invoice closed notification`() {
        assertNull(
            BankNotificationRouter.parse(
                packageName = "com.c6bank.app",
                title = "Fatura fechada",
                text = "Sua fatura fechou em R$ 1.240,00",
            ),
        )
    }

    @Test
    fun `rejects pre-approved loan promo`() {
        assertNull(
            BankNotificationRouter.parse(
                packageName = "br.com.intermedium",
                title = "Empréstimo pré-aprovado",
                text = "Você tem R$ 10.000,00 disponíveis. Aproveite agora!",
            ),
        )
    }

    @Test
    fun `rejects referral indicate and earn promo`() {
        assertNull(
            BankNotificationRouter.parse(
                packageName = "com.picpay",
                title = "Indique e ganhe",
                text = "Indique e ganhe R$ 20,00 por amigo!",
            ),
        )
    }

    @Test
    fun `allows real compra aprovada even if promo word appears`() {
        val result = BankNotificationRouter.parse(
            packageName = "com.nu.production",
            title = "Compra aprovada",
            text = "Compra aprovada no valor de R$ 100,00 em LOJA OFERTA BRASIL",
        )
        assertNotNull(result)
        assertEquals(10_000L, result!!.amountCents)
    }

    @Test
    fun `falls back to GenericNotificationParser for unknown package`() {
        val result = BankNotificationRouter.parse(
            packageName = "br.com.cooperativa.app",
            title = "Cooperativa",
            text = "Compra aprovada de R$ 37,80 em MERCADO DA VILA",
        )
        assertNotNull(result)
        assertEquals(3_780L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
        assertFalse(result.matchedKeywords.any { it.startsWith("bank:") })
    }

    @Test
    fun `returns null for blank notification content`() {
        assertNull(BankNotificationRouter.parse("com.nu.production", " ", ""))
    }

    @Test
    fun `catalog maps secondary packages for bradesco and itau`() {
        assertEquals("bradesco", BrazilianBankCatalog.findByPackage("br.com.bradesco.cartoes")?.id)
        assertEquals("bradesco", BrazilianBankCatalog.findByPackage("com.bradesco.prime")?.id)
        assertEquals("bradesco", BrazilianBankCatalog.findByPackage("br.com.bradesco.next")?.id)
        assertEquals("itau", BrazilianBankCatalog.findByPackage("br.com.itau.itaucard")?.id)
        assertEquals("itau", BrazilianBankCatalog.findByPackage("com.itau.cartoes")?.id)
    }

    @Test
    fun `diagnose exposes explicit rejection reasons`() {
        val empty = BankNotificationRouter.diagnose("com.bradesco", " ", "")
        assertEquals(
            NotificationRouteDiagnosis.Rejected(NotificationRejectionReason.EMPTY),
            empty,
        )
        val marketing = BankNotificationRouter.diagnose(
            "com.itau",
            "Oferta exclusiva",
            "Aproveite R$ 300,00 de cashback disponível hoje!",
        )
        assertEquals(
            NotificationRouteDiagnosis.Rejected(NotificationRejectionReason.MARKETING_OR_NON_TX),
            marketing,
        )
        val noAmount = BankNotificationRouter.diagnose(
            "com.mercadopago.wallet",
            "Mercado Pago",
            "Seu extrato mensal está pronto para consulta.",
        )
        assertEquals(
            NotificationRouteDiagnosis.Rejected(NotificationRejectionReason.NO_AMOUNT_OR_PATTERN),
            noAmount,
        )
        val accepted = BankNotificationRouter.diagnose(
            "br.com.bradesco.cartoes",
            "Bradesco Cartões",
            "Compra aprovada no credito R$ 145,80 em SUPERMERCADO VERDE",
        )
        assertTrue(accepted is NotificationRouteDiagnosis.Accepted)
        val tx = (accepted as NotificationRouteDiagnosis.Accepted).result
        assertEquals(14_580L, tx.amountCents)
        assertEquals(TransactionDirection.EXPENSE, tx.direction)
    }

    @Test
    fun `synthetic json fixture validates every bank and negative case`() {
        val fixtureCandidates = listOf(
            File("../fixtures/notifications/br_banks_synthetic.json"),
            File("../../fixtures/notifications/br_banks_synthetic.json"),
            File("fixtures/notifications/br_banks_synthetic.json"),
        )
        val file = fixtureCandidates.firstOrNull { it.exists() }
        assertNotNull("Fixture br_banks_synthetic.json must exist", file)
        val content = file!!.readText(Charsets.UTF_8)

        val pkgRegex = Regex("\"package\"\\s*:\\s*\"([^\"]+)\"")
        val titleRegex = Regex("\"title\"\\s*:\\s*\"([^\"]+)\"")
        val textRegex = Regex("\"text\"\\s*:\\s*\"([^\"]+)\"")
        val acceptRegex = Regex("\"expectAccepted\"\\s*:\\s*(true|false)")
        val dirRegex = Regex("\"direction\"\\s*:\\s*(?:\"([A-Z]+)\"|null)")
        val amountRegex = Regex("\"amountCents\"\\s*:\\s*(\\d+|null)")
        val objectRegex = Regex("\\{[^{}]+\\}")

        val objects = objectRegex.findAll(content).toList()
        assertTrue("Fixture should contain >= 12 scenarios", objects.size >= 12)

        for (obj in objects) {
            val raw = obj.value
            val pkg = pkgRegex.find(raw)!!.groupValues[1]
            val title = titleRegex.find(raw)!!.groupValues[1]
            val text = textRegex.find(raw)!!.groupValues[1]
            val expectAccepted = acceptRegex.find(raw)!!.groupValues[1].toBoolean()
            val parsed = BankNotificationRouter.parse(pkg, title, text)
            if (!expectAccepted) {
                assertNull("Expected rejection for $raw", parsed)
            } else {
                assertNotNull("Expected match for $raw", parsed)
                val expectedDir = dirRegex.find(raw)!!.groupValues[1]
                val expectedAmount = amountRegex.find(raw)!!.groupValues[1].toLong()
                assertEquals(expectedDir, parsed!!.direction.name)
                assertEquals(expectedAmount, parsed.amountCents)
            }
        }
    }
}
