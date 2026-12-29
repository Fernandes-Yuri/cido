package br.com.cido.core.data.repository

import androidx.room.withTransaction
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.data.local.entity.TransactionSourceEntity
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionStatus
import kotlin.math.abs

/** Explicit payment reconciliation. Every check is repeated inside the write transaction. */
class PaymentLedger(private val db: CidoDatabase, private val repository: CidoRepository) {
    suspend fun candidates(
        accountId: String, amountCents: Long, direction: String, occurredAt: Long,
        excludeId: String? = null,
    ): List<TransactionEntity> = db.transactionDao().paymentCandidates(
        accountId, amountCents, direction, occurredAt - WINDOW_MS, occurredAt + WINDOW_MS, excludeId,
    )

    suspend fun record(
        request: IngestTransactionRequest, linkedTransactionId: String?, now: Long,
    ): IngestResult = db.withTransaction {
        require(db.accountDao().getById(request.accountId)?.isArchived == false) {
            "A conta foi arquivada ou removida. Escolha outra conta antes de confirmar."
        }
        if (linkedTransactionId == null) return@withTransaction repository.ingestTransaction(request, now)
        val target = requireNotNull(db.transactionDao().getById(linkedTransactionId)) { "O lançamento não está mais disponível." }
        checkCompatible(target, request.accountId, request.amountCents, request.direction.name, request.occurredAtEpochMs)
        require(db.shoppingSessionDao().completedFor(target.id) == null) { "Este lançamento já está vinculado a uma compra." }
        require(db.transactionSourceDao().listForTransaction(target.id).any { it.sourceType in BANK_SOURCES }) {
            "Escolha um lançamento bancário da lista atualizada."
        }
        val byExternal = request.externalId?.let { db.transactionSourceDao().findByExternalId(request.sourceType.name, it) }
        val byHash = db.transactionSourceDao().findTransactionIdByAccountAndPayloadHash(request.accountId, request.payloadHash)
        val existingId = byExternal?.transactionId ?: byHash
        if (existingId != null) {
            require(existingId == target.id) { "Este documento já foi registrado em outro lançamento. Confira o extrato." }
            return@withTransaction IngestResult.DiscardedExactDuplicate(target.id)
        }
        db.transactionSourceDao().insert(TransactionSourceEntity(
            id = EntityId.newUuidV4(), transactionId = target.id, sourceType = request.sourceType.name,
            externalId = request.externalId, payloadHash = request.payloadHash,
            confidenceMilli = request.confidenceMilli, rawMetadataJson = request.rawMetadataJson, ingestedAt = now,
        ))
        // Bank amount, account, date, category and tax data remain authoritative.
        IngestResult.Inserted(target.id, 0)
    }

    /** Bank capture arrived after the purchase. Keep its financial entry and move all provenance/items. */
    suspend fun reconcilePurchase(purchaseTransactionId: String, bankTransactionId: String, now: Long): String = db.withTransaction {
        require(purchaseTransactionId != bankTransactionId)
        val purchase = requireNotNull(db.transactionDao().getById(purchaseTransactionId)) { "Compra não encontrada." }
        if (purchase.status == TransactionStatus.MERGED.name) {
            require(purchase.mergedIntoId == bankTransactionId) { "A compra já foi conciliada com outro lançamento." }
            return@withTransaction bankTransactionId
        }
        requireNotNull(db.shoppingSessionDao().completedFor(purchase.id)) { "Compra não encontrada." }
        require(db.accountDao().getById(purchase.accountId)?.isArchived == false) { "A conta da compra foi arquivada." }
        require(db.transactionSourceDao().listForTransaction(purchase.id).none { it.sourceType in BANK_SOURCES }) {
            "Esta compra já contém uma origem bancária. Confira o extrato antes de conciliar novamente."
        }
        val bank = requireNotNull(db.transactionDao().getById(bankTransactionId)) { "Lançamento bancário não encontrado." }
        checkCompatible(bank, purchase.accountId, purchase.amountCents, purchase.direction, purchase.occurredAtEpochMs)
        require(db.shoppingSessionDao().completedFor(bank.id) == null) { "O lançamento já está vinculado a outra compra." }
        require(db.transactionSourceDao().listForTransaction(bank.id).any { it.sourceType in BANK_SOURCES }) { "Escolha um lançamento bancário." }
        db.transactionSourceDao().reassignTransaction(purchase.id, bank.id)
        db.shoppingSessionDao().reassignTransaction(purchase.id, bank.id)
        db.transactionDao().updateStatusAndMerge(purchase.id, TransactionStatus.MERGED.name, bank.id, now)
        db.duplicateCandidateDao().resolveForPair(purchase.id, bank.id, now)
        bank.id
    }

    private fun checkCompatible(target: TransactionEntity, account: String, amount: Long, direction: String, at: Long) {
        require(target.accountId == account && target.amountCents == amount && target.direction == direction &&
            target.status in setOf(TransactionStatus.CONFIRMED.name, TransactionStatus.PENDING_REVIEW.name) &&
            abs(target.occurredAtEpochMs - at) <= WINDOW_MS) {
            "O lançamento mudou. Confira novamente conta, valor, direção e data antes de vincular."
        }
    }

    companion object {
        const val WINDOW_MS = 3L * 24 * 60 * 60 * 1000
        val BANK_SOURCES = setOf(SourceType.NOTIFICATION.name, SourceType.OFX.name, SourceType.CSV.name)
    }
}
