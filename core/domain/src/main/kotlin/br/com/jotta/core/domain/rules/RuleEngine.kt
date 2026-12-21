package br.com.jotta.core.domain.rules

import br.com.jotta.core.domain.catalog.DefaultPfCategories
import br.com.jotta.core.domain.model.ClassificationInput
import br.com.jotta.core.domain.model.ClassificationResult
import br.com.jotta.core.domain.model.FinancialSnapshot
import br.com.jotta.core.domain.model.InsightCard
import br.com.jotta.core.domain.model.LocalQueryIntent
import br.com.jotta.core.domain.model.MerchantRule
import br.com.jotta.core.domain.model.QueryAnswer
import br.com.jotta.core.domain.model.RuleMatchType
import br.com.jotta.core.domain.model.RuleSource
import br.com.jotta.core.domain.model.TransactionDirection

/**
 * Context passed to [RuleEngine.classify]. Combines persisted user/learned rules with defaults.
 */
data class RuleContext(
    val rules: List<MerchantRule> = emptyList(),
    val defaultFallbackCategoryId: String = DefaultPfCategories.OUTROS.id,
    val defaultFallbackSubcategoryId: String? = DefaultPfCategories.OUTROS_GERAL.id,
)

/**
 * Pure domain contract for transaction classification, deterministic insights and guided local
 * queries. Implemented by [DeclarativeKotlinRuleEngine] in v1.0; ready for an optional future
 * `PrologRuleEngine` without touching `:app` or `:core:data`.
 */
interface RuleEngine {
    fun classify(input: ClassificationInput, context: RuleContext = RuleContext()): ClassificationResult
    fun evaluateInsights(snapshot: FinancialSnapshot): List<InsightCard>
    fun answerQuery(intent: LocalQueryIntent, snapshot: FinancialSnapshot): QueryAnswer
}

/**
 * Built-in declarative PT-BR SYSTEM rules mapping common Brazilian merchants and descriptions to
 * the canonical 2-level PF category taxonomy.
 */
object DefaultSystemRules {
    val ALL: List<MerchantRule> = listOf(
        // TRANSFER
        sys("sys_transf_contas", "entre minhas contas", RuleMatchType.CONTAINS, DefaultPfCategories.TRANSFERENCIAS.id, DefaultPfCategories.TRANSFERENCIAS_CONTAS.id, 100, TransactionDirection.TRANSFER, "Transferência entre contas próprias"),
        sys("sys_transf_meta", "aporte meta", RuleMatchType.CONTAINS, DefaultPfCategories.TRANSFERENCIAS.id, DefaultPfCategories.TRANSFERENCIAS_META.id, 100, TransactionDirection.TRANSFER, "Aporte em meta"),
        sys("sys_transf_ajuste", "ajuste de saldo", RuleMatchType.CONTAINS, DefaultPfCategories.TRANSFERENCIAS.id, DefaultPfCategories.TRANSFERENCIAS_AJUSTE.id, 95, TransactionDirection.TRANSFER, "Ajuste de saldo"),

        // INCOME
        sys("sys_inc_salario", "salario", RuleMatchType.CONTAINS, DefaultPfCategories.RENDA_PRINCIPAL.id, DefaultPfCategories.RENDA_SALARIO.id, 100, TransactionDirection.INCOME, "Palavra-chave de salário"),
        sys("sys_inc_folha", "folha pagamento", RuleMatchType.CONTAINS, DefaultPfCategories.RENDA_PRINCIPAL.id, DefaultPfCategories.RENDA_SALARIO.id, 95, TransactionDirection.INCOME, "Folha de pagamento"),
        sys("sys_inc_prolabore", "pro labore", RuleMatchType.CONTAINS, DefaultPfCategories.RENDA_PRINCIPAL.id, DefaultPfCategories.RENDA_PROLABORE.id, 95, TransactionDirection.INCOME, "Pró-labore"),
        sys("sys_inc_freela", "freela", RuleMatchType.CONTAINS, DefaultPfCategories.RENDA_PRINCIPAL.id, DefaultPfCategories.RENDA_PROLABORE.id, 85, TransactionDirection.INCOME, "Freelance"),
        sys("sys_inc_rendimento", "\\b(?:rendimento|dividendo|juros sobre capital|jcp|cdb|tesouro)\\b", RuleMatchType.REGEX, DefaultPfCategories.RENDA_EXTRA.id, DefaultPfCategories.RENDA_RENDIMENTOS.id, 90, TransactionDirection.INCOME, "Rendimento financeiro"),
        sys("sys_inc_reembolso", "\\b(?:reembolso|estorno|cashback|devolucao)\\b", RuleMatchType.REGEX, DefaultPfCategories.RENDA_EXTRA.id, DefaultPfCategories.RENDA_REEMBOLSO.id, 95, TransactionDirection.INCOME, "Reembolso ou estorno"),
        sys("sys_inc_presente", "presente", RuleMatchType.CONTAINS, DefaultPfCategories.RENDA_EXTRA.id, DefaultPfCategories.RENDA_PRESENTE.id, 70, TransactionDirection.INCOME, "Presente recebido"),

        // EXPENSE — Alimentação
        sys("sys_ali_mercado", "\\b(?:supermercado|hipermercado|mercado|atacadao|assai|carrefour|pao de acucar|extra|dia|hortifruti|acougue|sacolao|sams club|makro|st marche|oba)\\b", RuleMatchType.REGEX, DefaultPfCategories.ALIMENTACAO.id, DefaultPfCategories.ALIMENTACAO_MERCADO.id, 85, TransactionDirection.EXPENSE, "Estabelecimento de mercado"),
        sys("sys_ali_rest", "\\b(?:ifood|rappi|aiqfome|restaurante|lanchonete|hamburgueria|pizzaria|churrascaria|mcdonalds|burger king|bk|subway|outback|sushi|bistro)\\b", RuleMatchType.REGEX, DefaultPfCategories.ALIMENTACAO.id, DefaultPfCategories.ALIMENTACAO_RESTAURANTE.id, 85, TransactionDirection.EXPENSE, "Restaurante ou delivery"),
        sys("sys_ali_padaria", "\\b(?:padaria|panificadora|cafe|cafeteria|starbucks|confeitaria|doceria|sorveteria|acai)\\b", RuleMatchType.REGEX, DefaultPfCategories.ALIMENTACAO.id, DefaultPfCategories.ALIMENTACAO_PADARIA.id, 85, TransactionDirection.EXPENSE, "Padaria ou café"),

        // EXPENSE — Moradia
        sys("sys_mor_aluguel", "\\b(?:aluguel|imobiliaria|quintoandar|financiamento imob)\\b", RuleMatchType.REGEX, DefaultPfCategories.MORADIA.id, DefaultPfCategories.MORADIA_ALUGUEL.id, 95, TransactionDirection.EXPENSE, "Aluguel ou financiamento"),
        sys("sys_mor_condominio", "condominio", RuleMatchType.CONTAINS, DefaultPfCategories.MORADIA.id, DefaultPfCategories.MORADIA_CONDOMINIO.id, 95, TransactionDirection.EXPENSE, "Condomínio"),
        sys("sys_mor_contas", "\\b(?:enel|cpfl|cemig|light|copel|celesc|eletropaulo|sabesp|sanepar|cedae|compesa|comgas|naturgy|conta de luz|agua|energia|gas)\\b", RuleMatchType.REGEX, DefaultPfCategories.MORADIA.id, DefaultPfCategories.MORADIA_CONTAS.id, 90, TransactionDirection.EXPENSE, "Conta de consumo residencial"),
        sys("sys_mor_internet", "\\b(?:internet|fibra|banda larga|net virtua)\\b", RuleMatchType.REGEX, DefaultPfCategories.MORADIA.id, DefaultPfCategories.MORADIA_INTERNET.id, 85, TransactionDirection.EXPENSE, "Serviço de internet"),
        sys("sys_mor_manut", "\\b(?:leroy merlin|telhanorte|c c|eletricista|encanador|material construcao)\\b", RuleMatchType.REGEX, DefaultPfCategories.MORADIA.id, DefaultPfCategories.MORADIA_MANUTENCAO.id, 75, TransactionDirection.EXPENSE, "Manutenção residencial"),

        // EXPENSE — Transporte
        sys("sys_trp_combustivel", "\\b(?:posto|shell|ipiranga|petrobras|br mania|combustivel|gasolina|etanol|gnv|auto posto)\\b", RuleMatchType.REGEX, DefaultPfCategories.TRANSPORTE.id, DefaultPfCategories.TRANSPORTE_COMBUSTIVEL.id, 90, TransactionDirection.EXPENSE, "Combustível"),
        sys("sys_trp_app", "\\b(?:uber|99app|99pop|99 tecnologia|indrive|cabify)\\b", RuleMatchType.REGEX, DefaultPfCategories.TRANSPORTE.id, DefaultPfCategories.TRANSPORTE_APP.id, 90, TransactionDirection.EXPENSE, "Transporte por aplicativo"),
        sys("sys_trp_publico", "\\b(?:metro|cptm|bilhete unico|spTrans|rioCard|emtu|passagem onibus|buser)\\b", RuleMatchType.REGEX, DefaultPfCategories.TRANSPORTE.id, DefaultPfCategories.TRANSPORTE_PUBLICO.id, 85, TransactionDirection.EXPENSE, "Transporte público"),
        sys("sys_trp_estac", "\\b(?:estacionamento|estapar|sem parar|veloe|conectcar|pedagio|zona azul)\\b", RuleMatchType.REGEX, DefaultPfCategories.TRANSPORTE.id, DefaultPfCategories.TRANSPORTE_ESTACIONAMENTO.id, 85, TransactionDirection.EXPENSE, "Estacionamento ou pedágio"),
        sys("sys_trp_manut", "\\b(?:oficina|mecanica|borracharia|auto pecas|troca de oleo|lava rapido)\\b", RuleMatchType.REGEX, DefaultPfCategories.TRANSPORTE.id, DefaultPfCategories.TRANSPORTE_MANUTENCAO.id, 80, TransactionDirection.EXPENSE, "Manutenção de veículo"),

        // EXPENSE — Saúde
        sys("sys_sau_farmacia", "\\b(?:farmacia|drogaria|droga raia|drogasil|pacheco|pague menos|drogaraia|panvel|sao paulo pharma|farma)\\b", RuleMatchType.REGEX, DefaultPfCategories.SAUDE.id, DefaultPfCategories.SAUDE_FARMACIA.id, 90, TransactionDirection.EXPENSE, "Farmácia ou drogaria"),
        sys("sys_sau_consulta", "\\b(?:clinica|hospital|laboratorio|fleury|dasa|delboni|consulta|dentista|odonto|psicolog|exame|medico)\\b", RuleMatchType.REGEX, DefaultPfCategories.SAUDE.id, DefaultPfCategories.SAUDE_CONSULTA.id, 85, TransactionDirection.EXPENSE, "Consulta ou exame"),
        sys("sys_sau_plano", "\\b(?:plano de saude|unimed|amil|sulamerica saude|bradesco saude|hapvida|notredame)\\b", RuleMatchType.REGEX, DefaultPfCategories.SAUDE.id, DefaultPfCategories.SAUDE_PLANO.id, 95, TransactionDirection.EXPENSE, "Plano de saúde"),

        // EXPENSE — Lazer
        sys("sys_laz_assinaturas", "\\b(?:netflix|spotify|disney|hbo|max|prime video|globoplay|youtube premium|apple one|deezer|crunchyroll)\\b", RuleMatchType.REGEX, DefaultPfCategories.LAZER.id, DefaultPfCategories.LAZER_ASSINATURAS.id, 90, TransactionDirection.EXPENSE, "Assinatura de entretenimento"),
        sys("sys_laz_passeios", "\\b(?:cinema|cinemark|ingresso|eventim|sympla|airbnb|booking|hotel|pousada|latam|gol|azul linhas|decolar)\\b", RuleMatchType.REGEX, DefaultPfCategories.LAZER.id, DefaultPfCategories.LAZER_PASSEIOS.id, 85, TransactionDirection.EXPENSE, "Passeio ou viagem"),
        sys("sys_laz_hobbies", "\\b(?:steam|playstation|psn|xbox|nintendo|nuuvem|epic games|riot|livraria geek)\\b", RuleMatchType.REGEX, DefaultPfCategories.LAZER.id, DefaultPfCategories.LAZER_HOBBIES.id, 85, TransactionDirection.EXPENSE, "Hobbies ou games"),

        // EXPENSE — Compras
        sys("sys_cmp_vestuario", "\\b(?:renner|riachuelo|c a|cea|zara|hering|adidas|nike|centauro|netshoes|shein|calcados)\\b", RuleMatchType.REGEX, DefaultPfCategories.COMPRAS.id, DefaultPfCategories.COMPRAS_VESTUARIO.id, 80, TransactionDirection.EXPENSE, "Vestuário ou calçados"),
        sys("sys_cmp_eletronicos", "\\b(?:kabum|pichau|terabyte|fast shop|apple store|samsung store|eletronicos)\\b", RuleMatchType.REGEX, DefaultPfCategories.COMPRAS.id, DefaultPfCategories.COMPRAS_ELETRONICOS.id, 80, TransactionDirection.EXPENSE, "Eletrônicos"),
        sys("sys_cmp_casa", "\\b(?:tok stok|etna|magalu|magazine luiza|casas bahia|shopee|mercado livre|mercadolivre|amazon)\\b", RuleMatchType.REGEX, DefaultPfCategories.COMPRAS.id, DefaultPfCategories.COMPRAS_CASA.id, 70, TransactionDirection.EXPENSE, "Varejo e utilidades"),

        // EXPENSE — Educação
        sys("sys_edu_cursos", "\\b(?:udemy|coursera|alura|rocketseat|origamid|kindle|livraria|saraiva|cultura|curso)\\b", RuleMatchType.REGEX, DefaultPfCategories.EDUCACAO.id, DefaultPfCategories.EDUCACAO_CURSOS.id, 85, TransactionDirection.EXPENSE, "Curso ou livro"),
        sys("sys_edu_mensalidade", "\\b(?:faculdade|universidade|escola|colegio|mensalidade|pos graduacao|mba)\\b", RuleMatchType.REGEX, DefaultPfCategories.EDUCACAO.id, DefaultPfCategories.EDUCACAO_MENSALIDADE.id, 90, TransactionDirection.EXPENSE, "Mensalidade escolar"),

        // EXPENSE — Serviços e Taxas
        sys("sys_srv_tarifas", "\\b(?:tarifa|anuidade|iof|pacote servicos|manutencao conta|ted doc)\\b", RuleMatchType.REGEX, DefaultPfCategories.SERVICOS.id, DefaultPfCategories.SERVICOS_TARIFAS.id, 90, TransactionDirection.EXPENSE, "Tarifa bancária"),
        sys("sys_srv_celular", "\\b(?:vivo|claro|tim|oi movel|recarga celular|algar)\\b", RuleMatchType.REGEX, DefaultPfCategories.SERVICOS.id, DefaultPfCategories.SERVICOS_CELULAR.id, 75, TransactionDirection.EXPENSE, "Telefonia móvel"),
        sys("sys_srv_seguros", "\\b(?:seguro auto|porto seguro|tokio marine|azul seguros|liberty|allianz|seguro vida)\\b", RuleMatchType.REGEX, DefaultPfCategories.SERVICOS.id, DefaultPfCategories.SERVICOS_SEGUROS.id, 90, TransactionDirection.EXPENSE, "Seguro"),
        sys("sys_srv_impostos", "\\b(?:ipva|iptu|darf|receita federal|imposto de renda|taxa detran|licenciamento)\\b", RuleMatchType.REGEX, DefaultPfCategories.SERVICOS.id, DefaultPfCategories.SERVICOS_IMPOSTOS.id, 95, TransactionDirection.EXPENSE, "Imposto ou taxa pública"),
    )

    private fun sys(
        id: String,
        pattern: String,
        matchType: RuleMatchType,
        categoryId: String,
        subcategoryId: String?,
        priority: Int,
        direction: TransactionDirection?,
        reasonLabel: String,
    ): MerchantRule = MerchantRule(
        id = id,
        pattern = pattern,
        matchType = matchType,
        categoryId = categoryId,
        subcategoryId = subcategoryId,
        source = RuleSource.SYSTEM,
        priority = priority,
        hitCount = 0,
        isEnabled = true,
        applicableDirection = direction,
        reasonLabel = reasonLabel,
    )
}
