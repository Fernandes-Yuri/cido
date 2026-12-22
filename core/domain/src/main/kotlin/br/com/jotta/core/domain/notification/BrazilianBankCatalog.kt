package br.com.jotta.core.domain.notification

/**
 * Pure JVM catalog of major Brazilian banking / wallet apps for opt-in NLS allowlisting and
 * dedicated notification parsing (#26).
 */
data class BrazilianBankDescriptor(
    val id: String,
    val displayName: String,
    val packageNames: List<String>,
) {
    val primaryPackage: String get() = packageNames.first()
}

object BrazilianBankCatalog {
    val NUBANK = BrazilianBankDescriptor(
        id = "nubank",
        displayName = "Nubank",
        packageNames = listOf("com.nu.production"),
    )
    val INTER = BrazilianBankDescriptor(
        id = "inter",
        displayName = "Inter",
        packageNames = listOf("br.com.intermedium"),
    )
    val ITAU = BrazilianBankDescriptor(
        id = "itau",
        displayName = "Itaú / iti",
        packageNames = listOf(
            "com.itau",
            "com.itau.pers",
            "com.itau.iti",
            "br.com.itau.itaucard",
            "com.itau.cartoes",
        ),
    )
    val BANCO_DO_BRASIL = BrazilianBankDescriptor(
        id = "bb",
        displayName = "Banco do Brasil",
        packageNames = listOf("br.com.bb.android"),
    )
    val BRADESCO = BrazilianBankDescriptor(
        id = "bradesco",
        displayName = "Bradesco",
        packageNames = listOf(
            "com.bradesco",
            "br.com.bradesco.cartoes",
            "com.bradesco.prime",
            "br.com.bradesco.next",
        ),
    )
    val SANTANDER = BrazilianBankDescriptor(
        id = "santander",
        displayName = "Santander",
        packageNames = listOf("com.santander.app"),
    )
    val CAIXA = BrazilianBankDescriptor(
        id = "caixa",
        displayName = "Caixa / Caixa Tem",
        packageNames = listOf("br.com.gabba.Caixa", "br.gov.caixa.tem"),
    )
    val C6 = BrazilianBankDescriptor(
        id = "c6",
        displayName = "C6 Bank",
        packageNames = listOf("com.c6bank.app"),
    )
    val MERCADO_PAGO = BrazilianBankDescriptor(
        id = "mercadopago",
        displayName = "Mercado Pago",
        packageNames = listOf("com.mercadopago.wallet"),
    )
    val PICPAY = BrazilianBankDescriptor(
        id = "picpay",
        displayName = "PicPay",
        packageNames = listOf("com.picpay"),
    )

    val ALL: List<BrazilianBankDescriptor> = listOf(
        NUBANK,
        INTER,
        ITAU,
        BANCO_DO_BRASIL,
        BRADESCO,
        SANTANDER,
        CAIXA,
        C6,
        MERCADO_PAGO,
        PICPAY,
        BrazilianBankDescriptor("pagbank", "PagBank", listOf("br.com.uol.ps.myaccount")),
        BrazilianBankDescriptor("neon", "Neon", listOf("br.com.neon")),
        BrazilianBankDescriptor("bancopan", "Banco PAN", listOf("br.com.bancopan.cartoes")),
        BrazilianBankDescriptor("sicoob", "Sicoob", listOf("br.com.sicoobnet")),
        BrazilianBankDescriptor("sicredix", "Sicredi X", listOf("br.com.sicredi.app")),
        BrazilianBankDescriptor("xp", "XP", listOf("br.com.xp.carteira")),
        BrazilianBankDescriptor("bmg", "Bmg", listOf("br.com.bancobmg.bancodigital")),
        BrazilianBankDescriptor("digio", "Digio", listOf("br.com.digio")),
        BrazilianBankDescriptor("recargapay", "RecargaPay", listOf("com.recarga.recarga")),
        BrazilianBankDescriptor("wise", "Wise", listOf("com.transferwise.android")),
        BrazilianBankDescriptor("paypal", "PayPal", listOf("com.paypal.android.p2pmobile")),
        BrazilianBankDescriptor("carteiradogoogle", "Carteira do Google", listOf("com.google.android.apps.walletnfcrel")),
    )

    private val BY_PACKAGE: Map<String, BrazilianBankDescriptor> = buildMap {
        for (bank in ALL) {
            for (pkg in bank.packageNames) {
                put(pkg.lowercase(), bank)
            }
        }
    }

    fun findByPackage(packageName: String?): BrazilianBankDescriptor? {
        if (packageName.isNullOrBlank()) return null
        return BY_PACKAGE[packageName.trim().lowercase()]
    }
}
