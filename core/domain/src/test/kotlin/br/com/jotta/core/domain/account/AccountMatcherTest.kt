package br.com.jotta.core.domain.account

import br.com.jotta.core.domain.model.AccountType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountMatcherTest {
    private val nubankCredit = AccountLinkProfile(
        id = "acc_nu_card",
        name = "Nubank Crédito",
        accountType = AccountType.CREDIT,
        bankId = "nubank",
        bankCode = "0260",
        lastFour = "1234",
        parentAccountId = "acc_nu_checking",
    )
    private val itauCredit = AccountLinkProfile(
        id = "acc_itau_card",
        name = "Itaú Crédito",
        accountType = AccountType.CREDIT,
        bankId = "itau",
        bankCode = "0341",
        lastFour = "1234",
    )
    private val itauSecondCredit = AccountLinkProfile(
        id = "acc_itau_card_2",
        name = "Itaú Black",
        accountType = AccountType.CREDIT,
        bankId = "itau",
        bankCode = "0341",
        lastFour = "9876",
    )
    private val itauChecking = AccountLinkProfile(
        id = "acc_itau_checking",
        name = "Itaú Conta",
        accountType = AccountType.CHECKING,
        bankId = "itau",
        bankCode = "341",
        externalAccountRef = "12345-6",
    )
    private val archivedCard = AccountLinkProfile(
        id = "acc_archived",
        name = "Cartão Antigo",
        accountType = AccountType.CREDIT,
        bankId = "bradesco",
        lastFour = "4444",
        isArchived = true,
    )

    @Test
    fun `two banks with same last four are disambiguated by bankId and ambiguous without it`() {
        val accounts = listOf(nubankCredit, itauCredit)

        val matched = AccountMatcher.matchFromNotification(
            accounts = accounts,
            bankId = "itau",
            modality = PaymentModality.CREDIT,
            lastFour = "1234",
        )
        assertTrue(matched is AccountMatchResult.Matched)
        assertEquals("acc_itau_card", (matched as AccountMatchResult.Matched).accountId)

        val ambiguous = AccountMatcher.matchFromNotification(
            accounts = accounts,
            bankId = null,
            modality = PaymentModality.CREDIT,
            lastFour = "1234",
        )
        assertTrue(ambiguous is AccountMatchResult.Ambiguous)
        assertEquals(2, (ambiguous as AccountMatchResult.Ambiguous).candidateIds.size)
    }

    @Test
    fun `two cards from same bank without last four are ambiguous`() {
        val accounts = listOf(itauCredit, itauSecondCredit, itauChecking)
        val result = AccountMatcher.matchFromNotification(
            accounts = accounts,
            bankId = "itau",
            modality = PaymentModality.CREDIT,
            lastFour = null,
        )
        assertTrue(result is AccountMatchResult.Ambiguous)
        assertEquals(listOf("acc_itau_card", "acc_itau_card_2"), (result as AccountMatchResult.Ambiguous).candidateIds)
    }

    @Test
    fun `notification without last four matches single compatible account`() {
        val accounts = listOf(itauCredit, itauChecking)
        val debitMatch = AccountMatcher.matchFromNotification(
            accounts = accounts,
            bankId = "itau",
            modality = PaymentModality.DEBIT,
            lastFour = null,
        )
        assertEquals(AccountMatchResult.Matched("acc_itau_checking", "Vinculado por banco e modalidade (Débito)."), debitMatch)
    }

    @Test
    fun `archived account is never auto matched`() {
        val result = AccountMatcher.matchFromNotification(
            accounts = listOf(archivedCard),
            bankId = "bradesco",
            modality = PaymentModality.CREDIT,
            lastFour = "4444",
        )
        assertTrue(result is AccountMatchResult.Unmatched)
    }

    @Test
    fun `ofx matches bank code ignoring leading zeros and external ref`() {
        val matched = AccountMatcher.matchFromOfx(
            accounts = listOf(itauChecking, nubankCredit),
            bankCode = "0341",
            accountRef = "123456",
        )
        assertTrue(matched is AccountMatchResult.Matched)
        assertEquals("acc_itau_checking", (matched as AccountMatchResult.Matched).accountId)

        val unmatched = AccountMatcher.matchFromOfx(
            accounts = listOf(itauChecking),
            bankCode = "0341",
            accountRef = "99999-0",
        )
        assertTrue(unmatched is AccountMatchResult.Unmatched)
    }

    @Test
    fun `csv matcher handles exact name ref lastFour and empty`() {
        val accounts = listOf(itauChecking, nubankCredit)
        val byName = AccountMatcher.matchFromCsvIdentifier(accounts, "Itaú Conta")
        assertEquals("acc_itau_checking", (byName as AccountMatchResult.Matched).accountId)

        val byLastFour = AccountMatcher.matchFromCsvIdentifier(accounts, "1234")
        assertEquals("acc_nu_card", (byLastFour as AccountMatchResult.Matched).accountId)

        val missing = AccountMatcher.matchFromCsvIdentifier(accounts, null)
        assertTrue(missing is AccountMatchResult.Unmatched)
    }

    @Test
    fun `masker rejects full card numbers and masks identifiers`() {
        assertNull(AccountIdentifierMasker.sanitizeLastFour("4111222233334444"))
        assertNull(AccountIdentifierMasker.sanitizeLastFour("123"))
        assertEquals("1234", AccountIdentifierMasker.sanitizeLastFour("1234"))
        assertEquals("•••• 1234", AccountIdentifierMasker.maskLastFour("1234"))
        assertEquals("••••5678", AccountIdentifierMasker.maskExternalRef("0012345678"))
        assertEquals("••••", AccountIdentifierMasker.maskExternalRef("1234"))
    }

    @Test
    fun `notification payment extractor detects credit debit pix and last four`() {
        val credit = NotificationPaymentExtractor.extract(
            title = "Compra aprovada",
            text = "R$ 49,90 no crédito em Padaria final 1234",
        )
        assertEquals(PaymentModality.CREDIT, credit.modality)
        assertEquals("1234", credit.lastFour)

        val pix = NotificationPaymentExtractor.extract(
            title = "Pix enviado",
            text = "Você enviou R$ 80,00",
        )
        assertEquals(PaymentModality.ACCOUNT, pix.modality)
        assertNull(pix.lastFour)
    }
}
