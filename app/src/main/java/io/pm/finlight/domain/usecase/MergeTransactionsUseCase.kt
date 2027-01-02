package io.pm.finlight.domain.usecase

import androidx.room.withTransaction
import io.pm.finlight.data.model.MergedTransactionItem
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionStatus
import io.pm.finlight.TransactionTagCrossRef
import io.pm.finlight.TransactionType
import io.pm.finlight.data.db.AppDatabase
import io.pm.finlight.data.db.dao.DeletedSmsHashDao
import io.pm.finlight.data.db.dao.MergeRecordDao
import io.pm.finlight.data.db.dao.TransactionQueryDao
import io.pm.finlight.data.db.dao.TransactionReimbursementDao
import io.pm.finlight.data.db.dao.TransactionWriteDao
import io.pm.finlight.data.db.entity.DeletedSmsHash
import io.pm.finlight.data.db.entity.MergeRecord
import io.pm.finlight.data.db.entity.MergeType
import kotlinx.coroutines.flow.Flow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Thrown by [MergeTransactionsUseCase.manualMerge] when the anchor has linked reimbursements and the
 * merged result would be zero or net income. A reimbursed expense must stay an EXPENSE, so such a merge
 * could only be stored by contradicting the merge preview, and it is rejected without writing anything.
 */
class ReimbursedNetIncomeMergeException :
    IllegalStateException("Anchor has linked reimbursements and the merged result would be net income")

/**
 * Thrown by [MergeTransactionsUseCase.manualMerge] and [MergeTransactionsUseCase.autoMerge] when a
 * transaction that would be deleted by the merge (a child) has linked reimbursements. Deleting it would
 * leave those reimbursements pointing at a missing expense, so the merge is rejected before any write.
 */
class ReimbursedChildMergeException :
    IllegalStateException("A merged-away transaction has linked reimbursements")

/**
 * Thrown by [MergeTransactionsUseCase.manualMerge] and [MergeTransactionsUseCase.autoMerge] when a
 * transaction that would be deleted by the merge (a child) is itself linked as a reimbursement
 * (non-null parentReimbursementId). Its amount was already deducted from the expense, so the merge
 * would count it twice; it is rejected before any write.
 */
class LinkedReimbursementChildMergeException :
    IllegalStateException("A merged-away transaction is linked as a reimbursement")

/**
 * Thrown by [MergeTransactionsUseCase.manualMerge] and [MergeTransactionsUseCase.autoMerge] when the
 * surviving anchor/parent is itself linked as a reimbursement (non-null parentReimbursementId).
 * Rejected before any write.
 */
class LinkedReimbursementAnchorMergeException :
    IllegalStateException("The surviving transaction is linked as a reimbursement")

/**
 * Thrown by [MergeTransactionsUseCase.manualMerge] and [MergeTransactionsUseCase.autoMerge] when the
 * anchor/parent or any child is split, PENDING or SKIPPED. Rejected before any write.
 */
class SplitOrPendingMergeException :
    IllegalStateException("A merged transaction is split, pending or skipped")

/**
 * Thrown by [MergeTransactionsUseCase.unmerge] when the merged parent is itself linked as a reimbursement
 * (non-null parentReimbursementId) and its expense still exists, or the link split off a surplus. Its current
 * amount is what was deducted from the linked expense, so unmerging would leave that expense (or the income
 * and its surplus) wrong; it is rejected before any write.
 */
class LinkedReimbursementUnmergeException :
    IllegalStateException("The merged transaction is linked as a reimbursement")

class MergeTransactionsUseCase(
    private val transactionQueryDao: TransactionQueryDao,
    private val transactionWriteDao: TransactionWriteDao,
    private val transactionReimbursementDao: TransactionReimbursementDao,
    private val mergeRecordDao: MergeRecordDao,
    private val deletedSmsHashDao: DeletedSmsHashDao,
    private val db: AppDatabase,
) {
    /**
     * Automated / nudge merge of [childTxnId] into [parentTxnId].
     *
     * Throws [ReimbursedChildMergeException] before any write if the child has linked reimbursements,
     * [LinkedReimbursementChildMergeException] if the child is itself linked as a reimbursement, or
     * [LinkedReimbursementAnchorMergeException] if the resolved parent (passed in or found by auto-heal)
     * is itself linked as a reimbursement, or [SplitOrPendingMergeException] if the child or the resolved
     * parent is split, PENDING or SKIPPED.
     */
    suspend fun autoMerge(
        parentTxnId: Int,
        childTxnId: Int,
        childSmsBody: String? = null,
        childSmsDate: Long? = null,
    ) {
        db.withTransaction {
            var activeParentId = parentTxnId
            var parentTxn = transactionQueryDao.getTransactionByIdSync(activeParentId)
            val childTxn = transactionQueryDao.getTransactionByIdSync(childTxnId) ?: return@withTransaction
            requireNoLinkedReimbursements(listOf(childTxn))

            if (parentTxn == null) {
                val timeWindowStart = childTxn.date - (3 * 60 * 60 * 1000L)
                val newParent =
                    transactionQueryDao.findRecentTransactionForMerge(
                        merchant = childTxn.description,
                        accountId = childTxn.accountId,
                        transactionType = childTxn.transactionType,
                        timeWindowStart = timeWindowStart,
                        newTxnId = childTxnId,
                    )
                if (newParent != null) {
                    activeParentId = newParent.id
                    parentTxn = newParent
                } else {
                    return@withTransaction
                }
            }

            val finalParentTxn = parentTxn ?: return@withTransaction
            requireAnchorNotLinkedReimbursement(finalParentTxn)
            requireMergeableStatus(listOf(finalParentTxn, childTxn))

            // Snapshot BEFORE any mutation so the merge is fully reversible
            mergeRecordDao.insert(
                createMergeRecord(
                    parentTxnId = activeParentId,
                    originalParentAmount = finalParentTxn.amount,
                    originalParentDate = finalParentTxn.date,
                    originalParentNotes = finalParentTxn.notes,
                    childTxn = childTxn,
                    mergeGroupId = "",
                    mergeType = MergeType.AUTO,
                ),
            )

            transactionWriteDao.updateMergeDismissed(childTxnId, true)

            val newAmount = finalParentTxn.amount + childTxn.amount
            val newDate = maxOf(finalParentTxn.date, childTxn.date)

            val existingNotes = finalParentTxn.notes ?: ""
            val dateString =
                if (childSmsDate != null) {
                    SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(childSmsDate))
                } else {
                    Date(childTxn.date).toString()
                }

            var childNote =
                if (childSmsBody != null) {
                    "Merged on $dateString:\n$childSmsBody"
                } else {
                    "Merged Transaction: ${childTxn.amount} on $dateString"
                }

            if (!childTxn.notes.isNullOrBlank()) {
                childNote += "\n\n${childTxn.notes}"
            }

            val newNotes =
                if (existingNotes.isBlank()) {
                    childNote
                } else {
                    "$existingNotes\n\n$childNote"
                }

            transactionWriteDao.updateAmount(activeParentId, newAmount)
            transactionWriteDao.updateDate(activeParentId, newDate)
            transactionWriteDao.updateNotes(activeParentId, newNotes)

            childTxn.sourceSmsHash?.let { hash ->
                deletedSmsHashDao.insert(DeletedSmsHash(smsHash = hash))
            }

            transactionWriteDao.delete(childTxn)
        }
    }

    /** Refuses to unmerge [parent] while unmerging would change an amount that was deducted from a linked expense. */
    private suspend fun requireParentNotLinkedReimbursement(parent: Transaction) {
        val expenseId = parent.parentReimbursementId ?: return
        if (parent.linkedSurplusTxnId != null || transactionQueryDao.getTransactionByIdSync(expenseId) != null) {
            throw LinkedReimbursementUnmergeException()
        }
    }

    private fun requireAnchorNotLinkedReimbursement(anchor: Transaction) {
        if (anchor.parentReimbursementId != null) {
            throw LinkedReimbursementAnchorMergeException()
        }
    }

    private fun requireMergeableStatus(transactions: Collection<Transaction>) {
        if (
            transactions.any {
                it.isSplit ||
                    it.status == TransactionStatus.PENDING ||
                    it.status == TransactionStatus.SKIPPED
            }
        ) {
            throw SplitOrPendingMergeException()
        }
    }

    /**
     * Rejects a merge that would delete a transaction other rows still point at as their reimbursed expense
     * ([ReimbursedChildMergeException]), or a transaction that is itself linked as a reimbursement
     * ([LinkedReimbursementChildMergeException]). Runs before any write, so a refused merge leaves the
     * database untouched.
     */
    private fun requireNoLinkedReimbursements(children: Collection<Transaction>) {
        if (children.any { transactionReimbursementDao.getReimbursementsCountSync(it.id) > 0 }) {
            throw ReimbursedChildMergeException()
        }
        if (children.any { it.parentReimbursementId != null }) {
            throw LinkedReimbursementChildMergeException()
        }
    }

    /**
     * Operator overload delegating to [autoMerge].
     */
    suspend operator fun invoke(
        parentTxnId: Int,
        childTxnId: Int,
        childSmsBody: String? = null,
        childSmsDate: Long? = null,
    ) = autoMerge(parentTxnId, childTxnId, childSmsBody, childSmsDate)

    /**
     * Merges [anchorTxnId] with all [childTxnIds] into a single transaction.
     *
     * Algorithm:
     *  1. Anchor = transaction provided by the user (largest amount by default).
     *  2. Net amount = anchor_signed + sum(child_signed), where income = positive, expense = negative.
     *  3. Final type = "income" if net >= 0, else "expense". Amount stored as absolute value.
     *  3a. If the anchor has linked reimbursements it must stay an EXPENSE: a net result >= 0 (previewed
     *      as income) is rejected with [ReimbursedNetIncomeMergeException] before any write, otherwise the
     *      amount is stored as the signed negation of the net (the MIGRATION_53_54 reimbursement convention)
     *      so that [unmerge] restores the anchor's exact original amount.
     *  3b. Before any write, validation runs in this order:
     *      - If the anchor is itself linked as a reimbursement (non-null parentReimbursementId), reject with
     *        [LinkedReimbursementAnchorMergeException].
     *      - If any child has linked reimbursements, reject with [ReimbursedChildMergeException], since deleting
     *        the child would leave them dangling.
     *      - If any child is itself linked as a reimbursement (non-null parentReimbursementId), reject with
     *        [LinkedReimbursementChildMergeException], since its amount was already deducted from the expense.
     *      - If the anchor or any child is split, PENDING or SKIPPED, reject with [SplitOrPendingMergeException].
     *      - Then run the reimbursed net-income check from 3a.
     *  4. Date = most recent date across all transactions.
     *  5. Tags = union of all tags from anchor + all children.
     *  6. Notes = anchor's notes + appended block per child.
     *  7. One MergeRecord per child, all sharing the same UUID [mergeGroupId], type = "MANUAL".
     *
     * The entire operation is wrapped in a Room [withTransaction] for full atomicity.
     */
    suspend fun manualMerge(
        anchorTxnId: Int,
        childTxnIds: List<Int>,
    ) {
        db.withTransaction {
            val anchorTxn = transactionQueryDao.getTransactionByIdSync(anchorTxnId) ?: return@withTransaction
            val childTxns = childTxnIds.mapNotNull { transactionQueryDao.getTransactionByIdSync(it) }
            if (childTxns.isEmpty()) return@withTransaction
            requireAnchorNotLinkedReimbursement(anchorTxn)
            requireNoLinkedReimbursements(childTxns)
            requireMergeableStatus(listOf(anchorTxn) + childTxns)

            val groupId = UUID.randomUUID().toString()
            val sdf = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())

            // Snapshot parent state
            val originalParentAmount = anchorTxn.amount
            val originalParentDate = anchorTxn.date
            val originalParentNotes = anchorTxn.notes

            fun signedAmount(txn: Transaction): Double =
                if (txn.transactionType == TransactionType.INCOME) txn.amount else -txn.amount

            val anchorSigned = signedAmount(anchorTxn)
            val netSigned = anchorSigned + childTxns.sumOf { signedAmount(it) }
            val hasReimbursements = transactionReimbursementDao.getReimbursementsCountSync(anchorTxnId) > 0
            if (hasReimbursements && netSigned >= 0.0) throw ReimbursedNetIncomeMergeException()

            val finalType =
                if (hasReimbursements) {
                    TransactionType.EXPENSE
                } else if (netSigned >= 0.0) {
                    TransactionType.INCOME
                } else {
                    TransactionType.EXPENSE
                }

            val finalAmount = if (hasReimbursements) -netSigned else kotlin.math.abs(netSigned)
            val finalDate = (childTxns.map { it.date } + anchorTxn.date).max()

            // Union all tags
            val anchorTags = transactionQueryDao.getTagsForTransactionSimple(anchorTxnId).map { it.id }.toMutableSet()
            for (childTxn in childTxns) {
                val childTagIds = transactionQueryDao.getTagsForTransactionSimple(childTxn.id).map { it.id }
                anchorTags.addAll(childTagIds)
            }
            transactionWriteDao.clearTagsForTransaction(anchorTxnId)
            if (anchorTags.isNotEmpty()) {
                transactionWriteDao.addTagsToTransaction(
                    anchorTags.map { tagId -> TransactionTagCrossRef(transactionId = anchorTxnId, tagId = tagId) },
                )
            }

            // Build appended notes
            var notes = anchorTxn.notes ?: ""
            for (childTxn in childTxns) {
                val dateStr = sdf.format(Date(childTxn.date))
                val sign = if (childTxn.transactionType == TransactionType.INCOME) "+" else "-"
                var childNote = "[Merged] ${childTxn.description} ($sign₹${"%.2f".format(childTxn.amount)}) · $dateStr"
                if (!childTxn.notes.isNullOrBlank()) {
                    childNote += "\n\n${childTxn.notes}"
                }
                notes = if (notes.isBlank()) childNote else "$notes\n\n$childNote"
            }

            // Persist one MergeRecord per child
            for (childTxn in childTxns) {
                mergeRecordDao.insert(
                    createMergeRecord(
                        parentTxnId = anchorTxnId,
                        originalParentAmount = originalParentAmount,
                        originalParentDate = originalParentDate,
                        originalParentNotes = originalParentNotes,
                        childTxn = childTxn,
                        mergeGroupId = groupId,
                        mergeType = MergeType.MANUAL,
                    ),
                )
                // Prevent SMS re-processing of merged children
                childTxn.sourceSmsHash?.let { hash ->
                    deletedSmsHashDao.insert(DeletedSmsHash(smsHash = hash))
                }
                transactionWriteDao.delete(childTxn)
            }

            // Update the anchor
            transactionWriteDao.updateAmount(anchorTxnId, finalAmount)
            transactionWriteDao.updateDate(anchorTxnId, finalDate)
            transactionWriteDao.updateNotes(anchorTxnId, notes)
            if (anchorTxn.transactionType != finalType) {
                transactionWriteDao.updateTransactionType(anchorTxnId, finalType)
            }
        }
    }

    /**
     * Builds the per-account contribution breakdown for a merged transaction.
     * Returns an empty list if the transaction has no merge records.
     */
    suspend fun getMergedTransactionBreakdown(parentTxnId: Int): List<MergedTransactionItem> {
        val records = mergeRecordDao.getAllForParentAnyType(parentTxnId)
        if (records.isEmpty()) return emptyList()

        val anchorTxn = transactionQueryDao.getTransactionByIdSync(parentTxnId) ?: return emptyList()
        val anchorAccount = db.accountDao().getAccountByIdSync(anchorTxn.accountId)

        val entries = mutableListOf<MergedTransactionItem>()

        fun signedAmount(
            type: TransactionType,
            amount: Double,
        ): Double =
            if (type == TransactionType.INCOME) amount else -amount

        val currentSigned = signedAmount(anchorTxn.transactionType, anchorTxn.amount)
        val childrenSigned = records.sumOf { signedAmount(it.childTransactionType, it.childAmount) }
        val anchorSigned = currentSigned - childrenSigned

        val anchorOriginalType =
            if (anchorSigned > 0.0) {
                TransactionType.INCOME
            } else if (anchorSigned < 0.0) {
                TransactionType.EXPENSE
            } else {
                anchorTxn.transactionType
            }

        val firstRecord = records.first()
        val anchorOriginalAmount = firstRecord.originalParentAmount
        entries.add(
            MergedTransactionItem(
                accountId = anchorTxn.accountId,
                accountName = anchorAccount?.name ?: "Unknown",
                amount = anchorOriginalAmount,
                transactionType = anchorOriginalType,
                isAnchor = true,
                description = anchorTxn.description,
                date = firstRecord.originalParentDate,
            ),
        )

        for (r in records) {
            val childAccount = db.accountDao().getAccountByIdSync(r.childAccountId)
            entries.add(
                MergedTransactionItem(
                    accountId = r.childAccountId,
                    accountName = childAccount?.name ?: "Unknown",
                    amount = r.childAmount,
                    transactionType = r.childTransactionType,
                    isAnchor = false,
                    description = r.childDescription,
                    date = r.childDate,
                ),
            )
        }

        return entries
    }

    /**
     * Fully reverses the most recent merge for [parentTxnId].
     *
     * For AUTO merges (legacy 1-to-1): restores parent + re-inserts the single child.
     * For MANUAL merges (N-to-1): restores parent to its pre-merge state + re-inserts ALL children
     * using the shared [MergeRecord.mergeGroupId]. When a reimbursed parent still carries the exact
     * unsigned net-income amount written before #519, restores [MergeRecord.originalParentAmount]
     * instead of applying the delta formula.
     *
     * Throws [LinkedReimbursementUnmergeException] before any write when the parent is itself linked as a
     * reimbursement and its expense still exists, or the link split off a surplus: its amount is what was
     * deducted from the expense, so the user must unlink the reimbursement first. An orphaned link without a
     * surplus (expense deleted) never changed the parent's amount, so it unmerges as usual.
     */
    suspend fun unmerge(parentTxnId: Int) {
        val record = mergeRecordDao.getForParentSync(parentTxnId) ?: return

        if (record.mergeType == MergeType.MANUAL && record.mergeGroupId.isNotBlank()) {
            // MANUAL path: restore all N children
            val groupId = record.mergeGroupId
            require(groupId.isNotBlank()) {
                "Manual merge groupId must not be blank for parentTxnId=$parentTxnId"
            }
            val allRecords = mergeRecordDao.getAllForGroup(groupId)
            if (allRecords.isEmpty()) return

            db.withTransaction {
                val currentParent = transactionQueryDao.getTransactionByIdSync(parentTxnId) ?: return@withTransaction
                requireParentNotLinkedReimbursement(currentParent)

                fun signedAmount(
                    type: TransactionType,
                    amount: Double,
                ): Double =
                    if (type == TransactionType.INCOME) amount else -amount

                val currentSigned = signedAmount(currentParent.transactionType, currentParent.amount)
                val childrenSigned = allRecords.sumOf { signedAmount(it.childTransactionType, it.childAmount) }
                val newSigned = currentSigned - childrenSigned
                val hasReimbursements = transactionReimbursementDao.getReimbursementsCountSync(parentTxnId) > 0

                val finalType =
                    if (hasReimbursements) {
                        TransactionType.EXPENSE
                    } else if (newSigned > 0.0) {
                        TransactionType.INCOME
                    } else if (newSigned < 0.0) {
                        TransactionType.EXPENSE
                    } else {
                        currentParent.transactionType
                    }

                val first = allRecords.first()
                // Reimbursed parents keep the signed MIGRATION_53_54 convention (amount = -net), never abs().
                val finalAmount =
                    if (hasReimbursements &&
                        hasPre519UnsignedMergeAmount(currentParent, first.originalParentAmount, childrenSigned)
                    ) {
                        // #540: stored value lost its sign before #519; restore the pre-merge snapshot
                        first.originalParentAmount
                    } else if (hasReimbursements) {
                        -newSigned
                    } else {
                        kotlin.math.abs(newSigned)
                    }

                transactionWriteDao.updateAmount(parentTxnId, finalAmount)
                if (currentParent.transactionType != finalType) {
                    transactionWriteDao.updateTransactionType(parentTxnId, finalType)
                }
                transactionWriteDao.updateDate(parentTxnId, first.originalParentDate)
                transactionWriteDao.updateNotes(parentTxnId, first.originalParentNotes)

                for (r in allRecords) {
                    val restoredChild = restoreTransactionFromMergeRecord(r)
                    transactionWriteDao.insert(restoredChild)

                    r.childSourceSmsHash?.let { hash ->
                        deletedSmsHashDao.deleteByHash(hash)
                    }
                }

                mergeRecordDao.deleteByGroupId(groupId)
            }
        } else {
            // AUTO path (chained 1-to-1): restore ALL children for this parent
            val allAutoRecords =
                mergeRecordDao.getAllForParentSync(parentTxnId)
                    .filter { it.mergeType == MergeType.AUTO }
            if (allAutoRecords.isEmpty()) return

            db.withTransaction {
                val currentParent = transactionQueryDao.getTransactionByIdSync(parentTxnId) ?: return@withTransaction
                requireParentNotLinkedReimbursement(currentParent)

                val totalMergedAmount = allAutoRecords.sumOf { it.childAmount }
                val newAmount = currentParent.amount - totalMergedAmount

                val first = allAutoRecords.first()
                transactionWriteDao.updateAmount(parentTxnId, newAmount)
                transactionWriteDao.updateDate(parentTxnId, first.originalParentDate)
                transactionWriteDao.updateNotes(parentTxnId, first.originalParentNotes)

                for (r in allAutoRecords) {
                    val restoredChild = restoreTransactionFromMergeRecord(r)
                    transactionWriteDao.insert(restoredChild)

                    r.childSourceSmsHash?.let { hash ->
                        deletedSmsHashDao.deleteByHash(hash)
                    }

                    mergeRecordDao.deleteById(r.id)
                }
            }
        }
    }

    /**
     * Observes whether a merge snapshot exists for the given parent transaction.
     */
    fun observeMergeRecord(parentTxnId: Int): Flow<MergeRecord?> =
        mergeRecordDao.observeForParent(parentTxnId)

    private fun createMergeRecord(
        parentTxnId: Int,
        originalParentAmount: Double,
        originalParentDate: Long,
        originalParentNotes: String?,
        childTxn: Transaction,
        mergeGroupId: String,
        mergeType: MergeType,
    ): MergeRecord {
        return MergeRecord(
            parentTxnId = parentTxnId,
            originalParentAmount = originalParentAmount,
            originalParentDate = originalParentDate,
            originalParentNotes = originalParentNotes,
            childDescription = childTxn.description,
            childAmount = childTxn.amount,
            childDate = childTxn.date,
            childAccountId = childTxn.accountId,
            childCategoryId = childTxn.categoryId,
            childTransactionType = childTxn.transactionType,
            childSource = childTxn.source,
            childNotes = childTxn.notes,
            childSourceSmsId = childTxn.sourceSmsId,
            childSourceSmsHash = childTxn.sourceSmsHash,
            childSmsSignature = childTxn.smsSignature,
            childOriginalDescription = childTxn.originalDescription,
            childOriginalAmount = childTxn.originalAmount,
            childCurrencyCode = childTxn.currencyCode,
            childConversionRate = childTxn.conversionRate,
            mergeGroupId = mergeGroupId,
            mergeType = mergeType,
        )
    }

    /**
     * True when [parent] carries the exact value the pre-#519 manualMerge stored for a reimbursed anchor whose
     * merged net was income: EXPENSE with amount +net instead of -net (net = childrenSigned - originalParentAmount).
     */
    private fun hasPre519UnsignedMergeAmount(
        parent: Transaction,
        originalParentAmount: Double,
        childrenSigned: Double,
    ): Boolean {
        val mergedNet = childrenSigned - originalParentAmount
        return parent.transactionType == TransactionType.EXPENSE &&
            mergedNet > 0.0 &&
            kotlin.math.abs(parent.amount - mergedNet) < UNSIGNED_MERGE_AMOUNT_TOLERANCE
    }

    private fun restoreTransactionFromMergeRecord(r: MergeRecord): Transaction {
        return Transaction(
            description = r.childDescription,
            amount = r.childAmount,
            date = r.childDate,
            accountId = r.childAccountId,
            categoryId = r.childCategoryId,
            transactionType = r.childTransactionType,
            source = r.childSource,
            notes = r.childNotes,
            sourceSmsId = r.childSourceSmsId,
            sourceSmsHash = r.childSourceSmsHash,
            smsSignature = r.childSmsSignature,
            originalDescription = r.childOriginalDescription,
            originalAmount = r.childOriginalAmount,
            currencyCode = r.childCurrencyCode,
            conversionRate = r.childConversionRate,
            mergeDismissed = false,
        )
    }

    private companion object {
        const val UNSIGNED_MERGE_AMOUNT_TOLERANCE: Double = 0.001
    }
}
