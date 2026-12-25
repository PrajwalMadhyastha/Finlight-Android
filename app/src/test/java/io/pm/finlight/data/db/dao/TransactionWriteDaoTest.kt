package io.pm.finlight.data.db.dao

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.*
import io.pm.finlight.util.DatabaseTestRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class TransactionWriteDaoTest {
    @get:Rule
    val dbRule = DatabaseTestRule()

    private lateinit var writeDao: TransactionWriteDao
    private lateinit var queryDao: TransactionQueryDao
    private lateinit var accountDao: AccountDao
    private lateinit var categoryDao: CategoryDao
    private lateinit var tagDao: TagDao

    private val account1 = Account(id = 1, name = "Savings", type = "Bank")
    private val account2 = Account(id = 2, name = "Credit Card", type = "Card")
    private val category1 = Category(id = 1, name = "Food", iconKey = "food", colorKey = "red")
    private val tag1 = Tag(id = 1, name = "Personal")
    private val tag2 = Tag(id = 2, name = "Trip")

    @Before
    fun setup() =
        runTest {
            writeDao = dbRule.db.transactionWriteDao()
            queryDao = dbRule.db.transactionQueryDao()
            accountDao = dbRule.db.accountDao()
            categoryDao = dbRule.db.categoryDao()
            tagDao = dbRule.db.tagDao()

            accountDao.insertAll(listOf(account1, account2))
            categoryDao.insertAll(listOf(category1))
            tagDao.insertAll(listOf(tag1, tag2))
        }

    @Test
    fun testInsertAndUpdateAndGetById() =
        runTest {
            val txn =
                Transaction(
                    description = "Groceries",
                    amount = 50.0,
                    date = System.currentTimeMillis(),
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = "Test Note",
                    source = "Manual"
                )
            val id = writeDao.insert(txn).toInt()
            val loaded = queryDao.getTransactionById(id).first()
            assertNotNull(loaded)
            assertEquals("Groceries", loaded.description)
            assertEquals(50.0, loaded.amount)

            val updated = loaded.copy(description = "Supermarket", amount = 75.0)
            writeDao.update(updated)

            val loadedUpdated = queryDao.getTransactionById(id).first()
            assertNotNull(loadedUpdated)
            assertEquals("Supermarket", loadedUpdated.description)
            assertEquals(75.0, loadedUpdated.amount)
        }

    @Test
    fun testDeleteTransaction() =
        runTest {
            val txn =
                Transaction(
                    description = "Dinner",
                    amount = 30.0,
                    date = System.currentTimeMillis(),
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "Manual"
                )
            val id = writeDao.insert(txn).toInt()
            val loaded = queryDao.getTransactionById(id).first()
            assertNotNull(loaded)

            writeDao.delete(loaded)
            val afterDelete = queryDao.getTransactionById(id).first()
            assertNull(afterDelete)
        }

    @Test
    fun testPendingTransactionWorkflow() =
        runTest {
            val pendingTxn =
                Transaction(
                    description = "Electricity Bill",
                    amount = 120.0,
                    date = System.currentTimeMillis(),
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    status = TransactionStatus.PENDING,
                    recurringRuleId = 10,
                    source = "Recurring Rule"
                )
            val id = writeDao.insert(pendingTxn).toInt()

            val pendingList = queryDao.getPendingTransactions().first()
            assertEquals(1, pendingList.size)
            assertEquals(id, pendingList.first().id)

            writeDao.updateAmount(id, 150.0)
            val afterAmountUpdate = queryDao.getTransactionById(id).first()
            assertNotNull(afterAmountUpdate)
            assertEquals(150.0, afterAmountUpdate.amount)

            writeDao.confirmTransaction(id)
            val afterConfirm = queryDao.getTransactionById(id).first()
            assertNotNull(afterConfirm)
            assertEquals(TransactionStatus.CONFIRMED, afterConfirm.status)

            val pendingAfterConfirm = queryDao.getPendingTransactions().first()
            assertTrue(pendingAfterConfirm.isEmpty())

            // Test skip
            val anotherDraft =
                Transaction(
                    description = "Water Bill",
                    amount = 40.0,
                    date = System.currentTimeMillis(),
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    status = TransactionStatus.PENDING,
                    recurringRuleId = 11,
                    source = "Recurring Rule"
                )
            val draftId = writeDao.insert(anotherDraft).toInt()
            writeDao.skipTransaction(draftId)
            val skipped = queryDao.getTransactionById(draftId).first()
            assertNotNull(skipped)
            assertEquals(TransactionStatus.SKIPPED, skipped.status)
        }

    @Test
    fun testTagCrossRefOperations() =
        runTest {
            val txn =
                Transaction(
                    description = "Shopping",
                    amount = 100.0,
                    date = System.currentTimeMillis(),
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "Manual"
                )
            val txnId = writeDao.insert(txn).toInt()

            val crossRefs =
                listOf(
                    TransactionTagCrossRef(txnId, tag1.id),
                    TransactionTagCrossRef(txnId, tag2.id),
                )
            writeDao.addTagsToTransaction(crossRefs)

            val tags = queryDao.getTagsForTransaction(txnId).first()
            assertEquals(2, tags.size)

            writeDao.clearTagsForTransaction(txnId)
            val tagsAfterClear = queryDao.getTagsForTransaction(txnId).first()
            assertTrue(tagsAfterClear.isEmpty())
        }

    @Test
    fun testReassignTransactions() =
        runTest {
            val txn1 =
                Transaction(
                    description = "Expense 1",
                    amount = 10.0,
                    date = System.currentTimeMillis(),
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "Manual"
                )
            val id1 = writeDao.insert(txn1).toInt()

            writeDao.reassignTransactions(listOf(1), 2)
            val reassigned = queryDao.getTransactionById(id1).first()
            assertNotNull(reassigned)
            assertEquals(2, reassigned.accountId)
        }

    @Test
    fun testMarkAndUnmarkAsSplit() =
        runTest {
            val txn =
                Transaction(
                    description = "Team Lunch",
                    amount = 200.0,
                    date = System.currentTimeMillis(),
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "Manual"
                )
            val id = writeDao.insert(txn).toInt()

            writeDao.markAsSplit(id, true)
            val splitTxn = queryDao.getTransactionById(id).first()
            assertNotNull(splitTxn)
            assertTrue(splitTxn.isSplit)

            writeDao.unmarkAsSplit(id, "Team Lunch Reverted", 1)
            val reverted = queryDao.getTransactionById(id).first()
            assertNotNull(reverted)
            assertEquals(false, reverted.isSplit)
            assertEquals("Team Lunch Reverted", reverted.description)
        }

    @Test
    fun testDeleteAll() =
        runTest {
            writeDao.insertAll(
                listOf(
                    Transaction(description = "A", amount = 1.0, date = System.currentTimeMillis(), transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = null, source = "Manual"),
                    Transaction(description = "B", amount = 2.0, date = System.currentTimeMillis(), transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = null, source = "Manual")
                )
            )
            val count = queryDao.getAllTransactionsSimple().first().size
            assertEquals(2, count)

            writeDao.deleteAll()
            val afterDelete = queryDao.getAllTransactionsSimple().first().size
            assertEquals(0, afterDelete)
        }

    @Test
    fun testUpdateNotesAndExclusionAndType() =
        runTest {
            val txn =
                Transaction(
                    description = "Test Txn",
                    amount = 50.0,
                    date = System.currentTimeMillis(),
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "Manual"
                )
            val id = writeDao.insert(txn).toInt()

            writeDao.updateNotes(id, "Updated note")
            writeDao.updateExclusionStatus(id, true)
            writeDao.updateTransactionType(id, TransactionType.INCOME)
            writeDao.clearReviewFlag(id)

            val updated = queryDao.getTransactionById(id).first()
            assertNotNull(updated)
            assertEquals("Updated note", updated.notes)
            assertEquals(true, updated.isExcluded)
            assertEquals(TransactionType.INCOME, updated.transactionType)
            assertEquals(false, updated.needsReview)
        }

    @Test
    fun testDeleteByIds() =
        runTest {
            val id1 = writeDao.insert(Transaction(description = "1", amount = 1.0, date = 1000L, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = null, source = "Manual")).toInt()
            val id2 = writeDao.insert(Transaction(description = "2", amount = 2.0, date = 2000L, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = null, source = "Manual")).toInt()
            val id3 = writeDao.insert(Transaction(description = "3", amount = 3.0, date = 3000L, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = null, source = "Manual")).toInt()

            writeDao.deleteByIds(listOf(id1, id3))
            val remaining = queryDao.getAllTransactionsSimple().first()
            assertEquals(1, remaining.size)
            assertEquals(id2, remaining.first().id)
        }

    @Test
    fun testUpdateDescriptionByOriginalDescription_guardsManualOverrides() =
        runTest {
            val matchingTxn =
                Transaction(
                    description = "AMZN PAY",
                    originalDescription = "AMZN PAY",
                    amount = 100.0,
                    date = 1000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "SMS",
                )
            val manualOverrideTxn =
                Transaction(
                    description = "Birthday Gift",
                    originalDescription = "AMZN PAY",
                    amount = 50.0,
                    date = 2000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "SMS",
                )
            val matchId = writeDao.insert(matchingTxn).toInt()
            val overrideId = writeDao.insert(manualOverrideTxn).toInt()

            val updatedRows =
                writeDao.updateDescriptionByOriginalDescription(
                    originalDesc = "AMZN PAY",
                    newDescription = "Amazon Pay",
                )
            assertEquals(1, updatedRows)

            val updatedMatch = queryDao.getTransactionById(matchId).first()
            assertNotNull(updatedMatch)
            assertEquals("Amazon Pay", updatedMatch.description)

            val preservedOverride = queryDao.getTransactionById(overrideId).first()
            assertNotNull(preservedOverride)
            assertEquals("Birthday Gift", preservedOverride.description)
        }

    @Test
    fun testUpdateDescriptionByOriginalDescription_supportsOldDescription() =
        runTest {
            val oldAliasTxn =
                Transaction(
                    description = "Amazon",
                    originalDescription = "AMZN PAY",
                    amount = 100.0,
                    date = 1000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "SMS",
                )
            val manualOverrideTxn =
                Transaction(
                    description = "Office Supplies",
                    originalDescription = "AMZN PAY",
                    amount = 50.0,
                    date = 2000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "SMS",
                )
            val aliasId = writeDao.insert(oldAliasTxn).toInt()
            val overrideId = writeDao.insert(manualOverrideTxn).toInt()

            val updatedRows =
                writeDao.updateDescriptionByOriginalDescription(
                    originalDesc = "AMZN PAY",
                    newDescription = "Amazon Pay",
                    oldDescription = "Amazon",
                )
            assertEquals(1, updatedRows)

            val updatedAlias = queryDao.getTransactionById(aliasId).first()
            assertNotNull(updatedAlias)
            assertEquals("Amazon Pay", updatedAlias.description)

            val preservedOverride = queryDao.getTransactionById(overrideId).first()
            assertNotNull(preservedOverride)
            assertEquals("Office Supplies", preservedOverride.description)
        }

    @Test
    fun testSyncDescriptionsWithRenameRules() =
        runTest {
            dbRule.db.merchantRenameRuleDao().insert(
                MerchantRenameRule(originalName = "AMZN PAY", newName = "Amazon Pay"),
            )

            val unrenamedTxn =
                Transaction(
                    description = "AMZN PAY",
                    originalDescription = "AMZN PAY",
                    amount = 100.0,
                    date = 1000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "SMS",
                )
            val manualOverrideTxn =
                Transaction(
                    description = "Books",
                    originalDescription = "AMZN PAY",
                    amount = 40.0,
                    date = 2000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "SMS",
                )
            val otherTxn =
                Transaction(
                    description = "UBER",
                    originalDescription = "UBER",
                    amount = 20.0,
                    date = 3000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "SMS",
                )

            val unrenamedId = writeDao.insert(unrenamedTxn).toInt()
            val overrideId = writeDao.insert(manualOverrideTxn).toInt()
            val otherId = writeDao.insert(otherTxn).toInt()

            val syncedCount = writeDao.syncDescriptionsWithRenameRules()
            assertEquals(1, syncedCount)

            val syncedTxn = queryDao.getTransactionById(unrenamedId).first()
            assertNotNull(syncedTxn)
            assertEquals("Amazon Pay", syncedTxn.description)

            val preservedTxn = queryDao.getTransactionById(overrideId).first()
            assertNotNull(preservedTxn)
            assertEquals("Books", preservedTxn.description)

            val untouchedTxn = queryDao.getTransactionById(otherId).first()
            assertNotNull(untouchedTxn)
            assertEquals("UBER", untouchedTxn.description)
        }

    @Test
    fun `insertAllImages stores every image and getAllImages returns them`() =
        runTest {
            val txnId =
                writeDao.insert(
                    Transaction(description = "Receipt", amount = 9.0, date = 4000L, accountId = 1, categoryId = 1, notes = null),
                ).toInt()
            val images =
                listOf(
                    TransactionImage(id = 1, transactionId = txnId, imageUri = "attachments/a.jpg"),
                    TransactionImage(id = 2, transactionId = txnId, imageUri = "attachments/b.jpg"),
                )

            writeDao.insertAllImages(images)

            assertEquals(images, queryDao.getAllImages().sortedBy { it.id })
        }
}
