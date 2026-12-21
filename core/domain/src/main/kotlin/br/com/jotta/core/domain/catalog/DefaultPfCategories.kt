package br.com.jotta.core.domain.catalog

import br.com.jotta.core.domain.model.CategoryKind
import br.com.jotta.core.domain.model.CategorySeed

/**
 * Canonical 2-level PF category taxonomy (12 parent categories) shared by the declarative
 * RuleEngine and future Room initial seeding.
 */
object DefaultPfCategories {
    // 1. Alimentação (EXPENSE)
    val ALIMENTACAO = CategorySeed("cat_alimentacao", null, "Alimentação", CategoryKind.EXPENSE, "utensils", 1)
    val ALIMENTACAO_MERCADO = CategorySeed("sub_alimentacao_mercado", ALIMENTACAO.id, "Mercado", CategoryKind.EXPENSE, "shopping_cart", 1)
    val ALIMENTACAO_RESTAURANTE = CategorySeed("sub_alimentacao_restaurante", ALIMENTACAO.id, "Restaurante/Delivery", CategoryKind.EXPENSE, "delivery", 2)
    val ALIMENTACAO_PADARIA = CategorySeed("sub_alimentacao_padaria", ALIMENTACAO.id, "Padaria/Café", CategoryKind.EXPENSE, "coffee", 3)

    // 2. Moradia (EXPENSE)
    val MORADIA = CategorySeed("cat_moradia", null, "Moradia", CategoryKind.EXPENSE, "home", 2)
    val MORADIA_ALUGUEL = CategorySeed("sub_moradia_aluguel", MORADIA.id, "Aluguel/Financiamento", CategoryKind.EXPENSE, "key", 1)
    val MORADIA_CONDOMINIO = CategorySeed("sub_moradia_condominio", MORADIA.id, "Condomínio", CategoryKind.EXPENSE, "building", 2)
    val MORADIA_CONTAS = CategorySeed("sub_moradia_contas", MORADIA.id, "Energia/Água/Gás", CategoryKind.EXPENSE, "bolt", 3)
    val MORADIA_INTERNET = CategorySeed("sub_moradia_internet", MORADIA.id, "Internet", CategoryKind.EXPENSE, "wifi", 4)
    val MORADIA_MANUTENCAO = CategorySeed("sub_moradia_manutencao", MORADIA.id, "Manutenção", CategoryKind.EXPENSE, "wrench", 5)

    // 3. Transporte (EXPENSE)
    val TRANSPORTE = CategorySeed("cat_transporte", null, "Transporte", CategoryKind.EXPENSE, "car", 3)
    val TRANSPORTE_COMBUSTIVEL = CategorySeed("sub_transporte_combustivel", TRANSPORTE.id, "Combustível", CategoryKind.EXPENSE, "fuel", 1)
    val TRANSPORTE_APP = CategorySeed("sub_transporte_app", TRANSPORTE.id, "Transporte por App", CategoryKind.EXPENSE, "taxi", 2)
    val TRANSPORTE_PUBLICO = CategorySeed("sub_transporte_publico", TRANSPORTE.id, "Público", CategoryKind.EXPENSE, "bus", 3)
    val TRANSPORTE_ESTACIONAMENTO = CategorySeed("sub_transporte_estacionamento", TRANSPORTE.id, "Estacionamento/Pedágio", CategoryKind.EXPENSE, "parking", 4)
    val TRANSPORTE_MANUTENCAO = CategorySeed("sub_transporte_manutencao", TRANSPORTE.id, "Manutenção", CategoryKind.EXPENSE, "wrench", 5)

    // 4. Saúde (EXPENSE)
    val SAUDE = CategorySeed("cat_saude", null, "Saúde", CategoryKind.EXPENSE, "heart", 4)
    val SAUDE_FARMACIA = CategorySeed("sub_saude_farmacia", SAUDE.id, "Farmácia", CategoryKind.EXPENSE, "pill", 1)
    val SAUDE_CONSULTA = CategorySeed("sub_saude_consulta", SAUDE.id, "Consulta/Exame", CategoryKind.EXPENSE, "stethoscope", 2)
    val SAUDE_PLANO = CategorySeed("sub_saude_plano", SAUDE.id, "Plano de Saúde", CategoryKind.EXPENSE, "shield_heart", 3)

    // 5. Lazer (EXPENSE)
    val LAZER = CategorySeed("cat_lazer", null, "Lazer", CategoryKind.EXPENSE, "smile", 5)
    val LAZER_ASSINATURAS = CategorySeed("sub_lazer_assinaturas", LAZER.id, "Assinaturas", CategoryKind.EXPENSE, "repeat", 1)
    val LAZER_PASSEIOS = CategorySeed("sub_lazer_passeios", LAZER.id, "Passeios/Viagens", CategoryKind.EXPENSE, "plane", 2)
    val LAZER_HOBBIES = CategorySeed("sub_lazer_hobbies", LAZER.id, "Hobbies/Games", CategoryKind.EXPENSE, "gamepad", 3)

    // 6. Compras (EXPENSE)
    val COMPRAS = CategorySeed("cat_compras", null, "Compras", CategoryKind.EXPENSE, "bag", 6)
    val COMPRAS_VESTUARIO = CategorySeed("sub_compras_vestuario", COMPRAS.id, "Vestuário", CategoryKind.EXPENSE, "shirt", 1)
    val COMPRAS_ELETRONICOS = CategorySeed("sub_compras_eletronicos", COMPRAS.id, "Eletrônicos", CategoryKind.EXPENSE, "cpu", 2)
    val COMPRAS_CASA = CategorySeed("sub_compras_casa", COMPRAS.id, "Casa/Utilidades", CategoryKind.EXPENSE, "lamp", 3)

    // 7. Educação (EXPENSE)
    val EDUCACAO = CategorySeed("cat_educacao", null, "Educação", CategoryKind.EXPENSE, "book", 7)
    val EDUCACAO_CURSOS = CategorySeed("sub_educacao_cursos", EDUCACAO.id, "Cursos/Livros", CategoryKind.EXPENSE, "book_open", 1)
    val EDUCACAO_MENSALIDADE = CategorySeed("sub_educacao_mensalidade", EDUCACAO.id, "Mensalidade", CategoryKind.EXPENSE, "graduation", 2)

    // 8. Serviços e Taxas (EXPENSE)
    val SERVICOS = CategorySeed("cat_servicos", null, "Serviços e Taxas", CategoryKind.EXPENSE, "receipt", 8)
    val SERVICOS_TARIFAS = CategorySeed("sub_servicos_tarifas", SERVICOS.id, "Tarifas Bancárias", CategoryKind.EXPENSE, "bank", 1)
    val SERVICOS_CELULAR = CategorySeed("sub_servicos_celular", SERVICOS.id, "Celular", CategoryKind.EXPENSE, "smartphone", 2)
    val SERVICOS_SEGUROS = CategorySeed("sub_servicos_seguros", SERVICOS.id, "Seguros", CategoryKind.EXPENSE, "shield", 3)
    val SERVICOS_IMPOSTOS = CategorySeed("sub_servicos_impostos", SERVICOS.id, "Impostos PF", CategoryKind.EXPENSE, "landmark", 4)

    // 9. Outros (EXPENSE)
    val OUTROS = CategorySeed("cat_outros", null, "Outros", CategoryKind.EXPENSE, "dots", 9)
    val OUTROS_GERAL = CategorySeed("sub_outros_geral", OUTROS.id, "Geral", CategoryKind.EXPENSE, "tag", 1)

    // 10. Renda Principal (INCOME)
    val RENDA_PRINCIPAL = CategorySeed("cat_renda_principal", null, "Renda Principal", CategoryKind.INCOME, "wallet", 10)
    val RENDA_SALARIO = CategorySeed("sub_renda_salario", RENDA_PRINCIPAL.id, "Salário", CategoryKind.INCOME, "briefcase", 1)
    val RENDA_PROLABORE = CategorySeed("sub_renda_prolabore", RENDA_PRINCIPAL.id, "Pró-labore/Freela", CategoryKind.INCOME, "laptop", 2)

    // 11. Renda Extra (INCOME)
    val RENDA_EXTRA = CategorySeed("cat_renda_extra", null, "Renda Extra", CategoryKind.INCOME, "trending_up", 11)
    val RENDA_RENDIMENTOS = CategorySeed("sub_renda_rendimentos", RENDA_EXTRA.id, "Rendimentos", CategoryKind.INCOME, "percent", 1)
    val RENDA_REEMBOLSO = CategorySeed("sub_renda_reembolso", RENDA_EXTRA.id, "Reembolso", CategoryKind.INCOME, "rotate_ccw", 2)
    val RENDA_VENDA = CategorySeed("sub_renda_venda", RENDA_EXTRA.id, "Venda Eventual", CategoryKind.INCOME, "store", 3)
    val RENDA_PRESENTE = CategorySeed("sub_renda_presente", RENDA_EXTRA.id, "Presente", CategoryKind.INCOME, "gift", 4)

    // 12. Transferências (TRANSFER)
    val TRANSFERENCIAS = CategorySeed("cat_transferencias", null, "Transferências", CategoryKind.TRANSFER, "arrow_left_right", 12)
    val TRANSFERENCIAS_CONTAS = CategorySeed("sub_transferencias_contas", TRANSFERENCIAS.id, "Entre Minhas Contas", CategoryKind.TRANSFER, "repeat", 1)
    val TRANSFERENCIAS_META = CategorySeed("sub_transferencias_meta", TRANSFERENCIAS.id, "Aporte em Meta", CategoryKind.TRANSFER, "target", 2)
    val TRANSFERENCIAS_AJUSTE = CategorySeed("sub_transferencias_ajuste", TRANSFERENCIAS.id, "Ajuste de Saldo", CategoryKind.TRANSFER, "sliders", 3)

    val ALL: List<CategorySeed> = listOf(
        ALIMENTACAO, ALIMENTACAO_MERCADO, ALIMENTACAO_RESTAURANTE, ALIMENTACAO_PADARIA,
        MORADIA, MORADIA_ALUGUEL, MORADIA_CONDOMINIO, MORADIA_CONTAS, MORADIA_INTERNET, MORADIA_MANUTENCAO,
        TRANSPORTE, TRANSPORTE_COMBUSTIVEL, TRANSPORTE_APP, TRANSPORTE_PUBLICO, TRANSPORTE_ESTACIONAMENTO, TRANSPORTE_MANUTENCAO,
        SAUDE, SAUDE_FARMACIA, SAUDE_CONSULTA, SAUDE_PLANO,
        LAZER, LAZER_ASSINATURAS, LAZER_PASSEIOS, LAZER_HOBBIES,
        COMPRAS, COMPRAS_VESTUARIO, COMPRAS_ELETRONICOS, COMPRAS_CASA,
        EDUCACAO, EDUCACAO_CURSOS, EDUCACAO_MENSALIDADE,
        SERVICOS, SERVICOS_TARIFAS, SERVICOS_CELULAR, SERVICOS_SEGUROS, SERVICOS_IMPOSTOS,
        OUTROS, OUTROS_GERAL,
        RENDA_PRINCIPAL, RENDA_SALARIO, RENDA_PROLABORE,
        RENDA_EXTRA, RENDA_RENDIMENTOS, RENDA_REEMBOLSO, RENDA_VENDA, RENDA_PRESENTE,
        TRANSFERENCIAS, TRANSFERENCIAS_CONTAS, TRANSFERENCIAS_META, TRANSFERENCIAS_AJUSTE,
    )

    private val byId: Map<String, CategorySeed> = ALL.associateBy { it.id }

    fun findById(id: String): CategorySeed? = byId[id]

    fun topLevel(): List<CategorySeed> = ALL.filter { it.parentId == null }.sortedBy { it.sortOrder }

    fun childrenOf(parentId: String): List<CategorySeed> =
        ALL.filter { it.parentId == parentId }.sortedBy { it.sortOrder }
}
