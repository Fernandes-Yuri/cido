package br.com.jotta.core.domain.dedupe

import br.com.jotta.core.domain.model.DuplicateReasonCode
import br.com.jotta.core.domain.model.SourceType
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeduplicatorTest {
    private val baseEpoch = 1_766_335_000_000L
    private val hourMs = 60L * 60L * 1_000L

    @Test
    fun `exact match on OFX FITID discards silently even when existing transaction was merged`() {
        val existing = listOf(
            ExistingTransactionRecord(
                transactionId = "tx-1",
                accountId = "acc-1",
                amountCents = 12_500L,
                direction = TransactionDirection.EXPENSE,
                occurredAtEpochMs = baseEpoch,
                counterpartyNorm = "atacadao",
                status = TransactionStatus.MERGED,
                sources = listOf(ExistingSourceRef(SourceType.OFX, "FITID-999", "hash-a")),
            ),
        )
        val incoming = IncomingTransactionRecord(
            sourceType = SourceType.OFX,
            externalId = "FITID-999",
            payloadHash = "hash-b",
            accountId = "acc-1",
            amountCents = 12_500L,
            direction = TransactionDirection.EXPENSE,
            occurredAtEpochMs = baseEpoch + hourMs,
            counterpartyNorm = "atacadao",
        )

        val decision = Deduplicator.evaluate(incoming, existing)
        assertTrue(decision is DeduplicationDecision.ExactDuplicate)
        assertEquals(DuplicateReasonCode.EXACT_EXTERNAL_ID, (decision as DeduplicationDecision.ExactDuplicate).reasonCode)
    }

    @Test
    fun `exact match on payloadHash triggers only for same account`() {
        val existing = listOf(
            ExistingTransactionRecord(
                transactionId = "tx-1",
                accountId = "acc-1",
                amountCents = 4_990L,
                direction = TransactionDirection.EXPENSE,
                occurredAtEpochMs = baseEpoch,
                counterpartyNorm = "padaria central",
                status = TransactionStatus.CONFIRMED,
                sources = listOf(ExistingSourceRef(SourceType.CSV, null, "same-hash")),
            ),
        )

        val sameAccount = IncomingTransactionRecord(
            sourceType = SourceType.CSV,
            externalId = null,
            payloadHash = "same-hash",
            accountId = "acc-1",
            amountCents = 4_990L,
            direction = TransactionDirection.EXPENSE,
            occurredAtEpochMs = baseEpoch,
            counterpartyNorm = "padaria central",
        )
        val otherAccount = sameAccount.copy(accountId = "acc-2", occurredAtEpochMs = baseEpoch + (72L * hourMs))

        assertTrue(Deduplicator.evaluate(sameAccount, existing) is DeduplicationDecision.ExactDuplicate)
        assertEquals(DeduplicationDecision.Unique, Deduplicator.evaluate(otherAccount, existing))
    }

    @Test
    fun `probable match triggers within 48h for similar counterparty and ignores beyond 48h`() {
        val existing = listOf(
            ExistingTransactionRecord(
                transactionId = "tx-1",
                accountId = "acc-1",
                amountCents = 8_750L,
                direction = TransactionDirection.EXPENSE,
                occurredAtEpochMs = baseEpoch,
                counterpartyNorm = "padaria central",
                status = TransactionStatus.CONFIRMED,
                sources = listOf(ExistingSourceRef(SourceType.NOTIFICATION, null, "hash-1")),
            ),
        )

        val withinWindow = IncomingTransactionRecord(
            sourceType = SourceType.OFX,
            externalId = "FITID-1",
            payloadHash = "hash-2",
            accountId = "acc-1",
            amountCents = 8_750L,
            direction = TransactionDirection.EXPENSE,
            occurredAtEpochMs = baseEpoch + (36L * hourMs),
            counterpartyNorm = "padaria central sp",
        )
        val outsideWindow = withinWindow.copy(occurredAtEpochMs = baseEpoch + (49L * hourMs))

        val decision = Deduplicator.evaluate(withinWindow, existing)
        assertTrue(decision is DeduplicationDecision.ProbableDuplicate)
        assertEquals(
            DuplicateReasonCode.PROBABLE_COUNTERPARTY_WINDOW,
            (decision as DeduplicationDecision.ProbableDuplicate).candidates.first().reasonCode,
        )
        assertEquals(DeduplicationDecision.Unique, Deduplicator.evaluate(outsideWindow, existing))
    }

    @Test
    fun `OCR_SESSION paired with banking source flags probable match even with different names`() {
        val existing = listOf(
            ExistingTransactionRecord(
                transactionId = "tx-ocr",
                accountId = "acc-1",
                amountCents = 14_320L,
                direction = TransactionDirection.EXPENSE,
                occurredAtEpochMs = baseEpoch,
                counterpartyNorm = "compra mercado",
                status = TransactionStatus.CONFIRMED,
                sources = listOf(ExistingSourceRef(SourceType.OCR_SESSION, null, "hash-ocr")),
            ),
        )
        val incomingBank = IncomingTransactionRecord(
            sourceType = SourceType.NOTIFICATION,
            externalId = null,
            payloadHash = "hash-nls",
            accountId = "acc-1",
            amountCents = 14_320L,
            direction = TransactionDirection.EXPENSE,
            occurredAtEpochMs = baseEpoch + (2L * hourMs),
            counterpartyNorm = "cblc varejo matriz",
        )

        val decision = Deduplicator.evaluate(incomingBank, existing)
        assertTrue(decision is DeduplicationDecision.ProbableDuplicate)
        val match = (decision as DeduplicationDecision.ProbableDuplicate).candidates.first()
        assertEquals(DuplicateReasonCode.PROBABLE_OCR_BANK_PAIR, match.reasonCode)
        assertTrue(match.scoreMilli >= 700)
    }

    @Test
    fun `RECEIPT_OCR paired with OFX flags probable match even with different names`() {
        val existing = listOf(
            ExistingTransactionRecord(
                transactionId = "tx-ofx",
                accountId = "acc-1",
                amountCents = 14_990L,
                direction = TransactionDirection.EXPENSE,
                occurredAtEpochMs = baseEpoch,
                counterpartyNorm = "pag padaria matriz",
                status = TransactionStatus.CONFIRMED,
                sources = listOf(ExistingSourceRef(SourceType.OFX, "FITID-77", "hash-ofx")),
            ),
        )
        val incomingReceipt = IncomingTransactionRecord(
            sourceType = SourceType.RECEIPT_OCR,
            externalId = null,
            payloadHash = "hash-pdf",
            accountId = "acc-1",
            amountCents = 14_990L,
            direction = TransactionDirection.EXPENSE,
            occurredAtEpochMs = baseEpoch + (4L * hourMs),
            counterpartyNorm = "comprovante pix",
        )

        val decision = Deduplicator.evaluate(incomingReceipt, existing)
        assertTrue(decision is DeduplicationDecision.ProbableDuplicate)
        val match = (decision as DeduplicationDecision.ProbableDuplicate).candidates.first()
        assertEquals(DuplicateReasonCode.PROBABLE_OCR_BANK_PAIR, match.reasonCode)
    }
}
