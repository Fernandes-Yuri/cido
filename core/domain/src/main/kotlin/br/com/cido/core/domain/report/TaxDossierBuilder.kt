package br.com.cido.core.domain.report

import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.tax.BrazilianTaxIdValidator
import br.com.cido.core.domain.tax.DeductibleExpenseRecord
import br.com.cido.core.domain.tax.IrpfSimulatorEngine
import br.com.cido.core.domain.tax.IrpfTaxTable
import br.com.cido.core.domain.tax.TaxDeductibleEligibility
import br.com.cido.core.domain.tax.TaxDeductibleKind

data class TaxDossierExpenseItem(
    val id: String,
    val occurredAtEpochMs: Long,
    val zoneOffsetMinutes: Int,
    val datePtBr: String,
    val providerName: String,
    val providerTaxIdRaw: String?,
    val providerTaxIdFormatted: String?,
    val isMissingDocument: Boolean,
    val beneficiaryName: String,
    val kind: TaxDeductibleKind,
    val amountCents: Long,
    val categoryName: String,
    val accountName: String,
    val notes: String?,
)

data class TaxDossierKindSummary(
    val kind: TaxDeductibleKind,
    val expenseCount: Int,
    val registeredTotalCents: Long,
    val estimatedDeductibleCents: Long,
    val legalLimitLabelPtBr: String,
    val missingDocumentCount: Int,
)

data class TaxDossierBeneficiarySummary(
    val beneficiaryName: String,
    val expenseCount: Int,
    val totalRegisteredCents: Long,
    val educationRegisteredCents: Long,
    val educationDeductibleCents: Long,
    val missingDocumentCount: Int,
)

data class TaxDossierData(
    val calendarYear: Int,
    val exerciseYear: Int,
    val legalReferencePtBr: String,
    val generatedAtEpochMs: Long,
    val taxableIncomeReferenceCents: Long,
    val totalRegisteredCents: Long,
    val totalEstimatedDeductibleCents: Long,
    val nonDeductibleExcessCents: Long,
    val missingDocumentCount: Int,
    val missingDocumentTotalCents: Long,
    val kindSummaries: List<TaxDossierKindSummary>,
    val beneficiarySummaries: List<TaxDossierBeneficiarySummary>,
    val items: List<TaxDossierExpenseItem>,
    val privacyNoticePtBr: String,
    val disclaimerPtBr: String,
) {
    val missingDocumentItems: List<TaxDossierExpenseItem>
        get() = items.filter { it.isMissingDocument }
}

/**
 * Pure Kotlin builder for the Accountant Fiscal Dossier (`Dossiê do Contador`), keeping PDF and CSV
 * outputs semantically consistent with exact integer-cent (`Long`) arithmetic and official IRPF limits.
 */
object TaxDossierBuilder {
    const val PRIVACY_NOTICE_PT_BR =
        "Documento confidencial com dados pessoais e fiscais (CPF/CNPJ, beneficiários e valores). Compartilhe apenas com seu contador de confiança."

    const val MISSING_DOC_LABEL = "DOCUMENTO PENDENTE"

    fun build(
        calendarYear: Int,
        allTransactions: List<ReportTransactionInput>,
        taxableIncomeReferenceCents: Long = 0L,
        generatedAtEpochMs: Long = System.currentTimeMillis(),
    ): TaxDossierData {
        val table = IrpfTaxTable.forYear(calendarYear)
        val safeIncome = taxableIncomeReferenceCents.coerceAtLeast(0L)

        val eligibleItems = allTransactions
            .filter { tx ->
                TaxDeductibleEligibility.isEligible(tx.direction, tx.status, tx.taxDeductibleKind) &&
                    FinancialReportBuilder.competenceYearMonth(tx.occurredAtEpochMs, tx.zoneOffsetMinutes).year == calendarYear &&
                    tx.amountCents > 0L
            }
            .sortedWith(compareBy<ReportTransactionInput> { it.occurredAtEpochMs }.thenBy { it.id })
            .mapNotNull { tx ->
                val kind = TaxDeductibleKind.fromStored(tx.taxDeductibleKind) ?: return@mapNotNull null
                val cleanDoc = BrazilianTaxIdValidator.sanitizeIfValid(tx.providerTaxId)
                val formattedDoc = cleanDoc?.let(BrazilianTaxIdValidator::format)
                val beneficiary = tx.taxBeneficiaryName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: DeductibleExpenseRecord.DEFAULT_BENEFICIARY
                TaxDossierExpenseItem(
                    id = tx.id,
                    occurredAtEpochMs = tx.occurredAtEpochMs,
                    zoneOffsetMinutes = tx.zoneOffsetMinutes,
                    datePtBr = OfflineCsvReportFormatter.formatDatePtBr(tx.occurredAtEpochMs, tx.zoneOffsetMinutes),
                    providerName = tx.counterpartyRaw.trim().ifEmpty { "Prestador não informado" },
                    providerTaxIdRaw = cleanDoc,
                    providerTaxIdFormatted = formattedDoc,
                    isMissingDocument = cleanDoc == null,
                    beneficiaryName = beneficiary,
                    kind = kind,
                    amountCents = tx.amountCents,
                    categoryName = tx.categoryName,
                    accountName = tx.accountName,
                    notes = tx.notes?.trim()?.takeIf { it.isNotEmpty() },
                )
            }

        val totalRegistered = eligibleItems.sumOf { it.amountCents }

        val educationByBeneficiary = eligibleItems
            .filter { it.kind == TaxDeductibleKind.EDUCATION }
            .groupBy { it.beneficiaryName.lowercase() }
        val educationDeductibleTotal = educationByBeneficiary.values.sumOf { rows ->
            rows.sumOf { it.amountCents }.coerceAtMost(table.educationCapPerBeneficiaryCents)
        }

        val pgblRaw = eligibleItems.filter { it.kind == TaxDeductibleKind.PGBL }.sumOf { it.amountCents }
        val pgblCap = IrpfSimulatorEngine.applyBps(safeIncome, table.pgblGrossIncomeCapBps)
        val pgblDeductibleTotal = pgblRaw.coerceAtMost(pgblCap)

        val kindSummaries = TaxDeductibleKind.entries.map { kind ->
            val rows = eligibleItems.filter { it.kind == kind }
            val registered = rows.sumOf { it.amountCents }
            val deductible = when (kind) {
                TaxDeductibleKind.HEALTH -> registered
                TaxDeductibleKind.ALIMONY_JUDICIAL -> registered
                TaxDeductibleKind.EDUCATION -> educationDeductibleTotal
                TaxDeductibleKind.PGBL -> pgblDeductibleTotal
            }
            val limitLabel = when (kind) {
                TaxDeductibleKind.HEALTH -> "Sem limite legal (comprovado)"
                TaxDeductibleKind.ALIMONY_JUDICIAL -> "Decisão judicial / escritura"
                TaxDeductibleKind.EDUCATION -> "Até R$ 3.561,50 por beneficiário"
                TaxDeductibleKind.PGBL -> if (safeIncome > 0L) {
                    "Até 12% da renda tributável"
                } else {
                    "12% (informe a renda tributável)"
                }
            }
            TaxDossierKindSummary(
                kind = kind,
                expenseCount = rows.size,
                registeredTotalCents = registered,
                estimatedDeductibleCents = deductible,
                legalLimitLabelPtBr = limitLabel,
                missingDocumentCount = rows.count { it.isMissingDocument },
            )
        }

        val totalDeductible = kindSummaries.sumOf { it.estimatedDeductibleCents }
        val nonDeductibleExcess = (totalRegistered - totalDeductible).coerceAtLeast(0L)

        val beneficiarySummaries = eligibleItems
            .groupBy { it.beneficiaryName.lowercase() }
            .values
            .map { rows ->
                val displayName = rows.first().beneficiaryName
                val eduRaw = rows.filter { it.kind == TaxDeductibleKind.EDUCATION }.sumOf { it.amountCents }
                TaxDossierBeneficiarySummary(
                    beneficiaryName = displayName,
                    expenseCount = rows.size,
                    totalRegisteredCents = rows.sumOf { it.amountCents },
                    educationRegisteredCents = eduRaw,
                    educationDeductibleCents = eduRaw.coerceAtMost(table.educationCapPerBeneficiaryCents),
                    missingDocumentCount = rows.count { it.isMissingDocument },
                )
            }
            .sortedBy { it.beneficiaryName.lowercase() }

        val missingItems = eligibleItems.filter { it.isMissingDocument }

        return TaxDossierData(
            calendarYear = calendarYear,
            exerciseYear = table.exerciseYear,
            legalReferencePtBr = table.vigenciaLabelPtBr,
            generatedAtEpochMs = generatedAtEpochMs,
            taxableIncomeReferenceCents = safeIncome,
            totalRegisteredCents = totalRegistered,
            totalEstimatedDeductibleCents = totalDeductible,
            nonDeductibleExcessCents = nonDeductibleExcess,
            missingDocumentCount = missingItems.size,
            missingDocumentTotalCents = missingItems.sumOf { it.amountCents },
            kindSummaries = kindSummaries,
            beneficiarySummaries = beneficiarySummaries,
            items = eligibleItems,
            privacyNoticePtBr = PRIVACY_NOTICE_PT_BR,
            disclaimerPtBr = IrpfSimulatorEngine.DISCLAIMER_PT_BR,
        )
    }
}
