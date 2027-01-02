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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class TransactionQueryDaoTest {
    @get:Rule
    val dbRule = DatabaseTestRule()

    private lateinit var queryDao: TransactionQueryDao
    private lateinit var writeDao: TransactionWriteDao
    private lateinit var accountDao: AccountDao
    private lateinit var categoryDao: CategoryDao
    private lateinit var tagDao: TagDao

    private val account1 = Account(id = 1, name = "HDFC Bank", type = "Bank")
    private val category1 = Category(id = 1, name = "Food", iconKey = "food", colorKey = "red")
    private val tag1 = Tag(id = 1, name = "Office")

    @Before
    fun setup() =
        runTest {
            queryDao = dbRule.db.transactionQueryDao()
            writeDao = dbRule.db.transactionWriteDao()
            accountDao = dbRule.db.accountDao()
            categoryDao = dbRule.db.categoryDao()
            tagDao = dbRule.db.tagDao()

            accountDao.insertAll(listOf(account1))
            categoryDao.insertAll(listOf(category1))
            tagDao.insertAll(listOf(tag1))
        }

    @Test
    fun testGetRecentAndAllTransactions() =
        runTest {
            val t1 = Transaction(description = "Lunch", amount = 150.0, date = 1000L, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = null, source = "Manual")
            val t2 = Transaction(description = "Dinner", amount = 250.0, date = 2000L, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = null, source = "Manual")

            val id1 = writeDao.insert(t1).toInt()
            val id2 = writeDao.insert(t2).toInt()

            val all = queryDao.getAllTransactions().first()
            assertEquals(2, all.size)
            // Descending date order
            assertEquals(id2, all[0].transaction.id)
            assertEquals(id1, all[1].transaction.id)

            val byId = queryDao.getTransactionById(id1).first()
            assertNotNull(byId)
            assertEquals(id1, byId.id)
        }

    @Test
    fun testSearchTransactions() =
        runTest {
            val t1 = Transaction(description = "Amazon Store", amount = 500.0, date = 1000L, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = "Laptop stand", source = "Manual")
            val t2 = Transaction(description = "Flipkart", amount = 300.0, date = 2000L, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = null, source = "Manual")

            writeDao.insert(t1)
            writeDao.insert(t2)

            val searchResult =
                queryDao.searchTransactions(
                    keyword = "Amazon",
                    accountId = null,
                    categoryId = null,
                    tagId = null,
                    transactionType = null,
                    startDate = null,
                    endDate = null
                ).first()

            assertEquals(1, searchResult.size)
            assertEquals("Amazon Store", searchResult.first().transaction.description)
        }

    @Test
    fun testSmsHashAndSignatureQueries() =
        runTest {
            val t =
                Transaction(
                    description = "Swiggy",
                    amount = 350.0,
                    date = 5000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "SMS",
                    sourceSmsHash = "hash123",
                    smsSignature = "sig_swiggy"
                )
            val id = writeDao.insert(t).toInt()

            val hashes = queryDao.getAllSmsHashes().first()
            assertEquals(listOf("hash123"), hashes)

            val hashesByIds = queryDao.getSmsHashesByIds(listOf(id))
            assertEquals(listOf("hash123"), hashesByIds)

            val since = queryDao.getTransactionsWithSignatureSince(1000L)
            assertEquals(1, since.size)
            assertEquals(id, since.first().id)

            val bySig = queryDao.getTransactionsBySignature("sig_swiggy")
            assertEquals(1, bySig.size)
            assertEquals(id, bySig.first().id)
        }

    @Test
    fun testMerchantVisitCount() =
        runTest {
            val t1 = Transaction(description = "Starbucks", amount = 300.0, date = 1000L, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = null, source = "Manual")
            val t2 = Transaction(description = "Starbucks", amount = 320.0, date = 2000L, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = null, source = "Manual")
            writeDao.insert(t1)
            writeDao.insert(t2)

            val countFlow = queryDao.getTransactionCountForMerchant("Starbucks").first()
            assertEquals(2, countFlow)
        }

    @Test
    fun testMerchantTotalSpent() =
        runTest {
            val t1 = Transaction(description = "Starbucks", amount = 300.0, date = 1000L, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = null, source = "Manual")
            val t2 = Transaction(description = "Starbucks", amount = 320.0, date = 2000L, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = null, source = "Manual")
            val tIncome = Transaction(description = "Starbucks", amount = 1000.0, date = 3000L, transactionType = TransactionType.INCOME, accountId = 1, categoryId = 1, notes = null, source = "Manual")
            writeDao.insert(t1)
            writeDao.insert(t2)
            writeDao.insert(tIncome)

            val totalSpentFlow = queryDao.getTotalSpentForMerchant("Starbucks").first()
            assertEquals(620.0, totalSpentFlow, 0.0)
        }

    @Test
    fun testFindRecentTransactionForMerge() =
        runTest {
            val t1 = Transaction(description = "Zomato", amount = 400.0, date = 5000L, transactionType = TransactionType.EXPENSE, accountId = 1, categoryId = 1, notes = null, source = "Manual")
            val id1 = writeDao.insert(t1).toInt()

            val recent =
                queryDao.findRecentTransactionForMerge(
                    merchant = "Zomato",
                    accountId = 1,
                    transactionType = TransactionType.EXPENSE,
                    timeWindowStart = 1000L,
                    newTxnId = 999
                )
            assertNotNull(recent)
            assertEquals(id1, recent.id)
        }

    private suspend fun insertLinkedRefund(
        expenseDescription: String = "Dinner",
        refundDescription: String = "Refund",
        refundDate: Long = 4000L,
    ): Int {
        val expenseId =
            writeDao.insert(
                Transaction(
                    description = expenseDescription,
                    amount = 1000.0,
                    date = 1000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "Manual",
                ),
            ).toInt()
        return writeDao.insert(
            Transaction(
                description = refundDescription,
                amount = 300.0,
                date = refundDate,
                transactionType = TransactionType.INCOME,
                accountId = 1,
                categoryId = 1,
                notes = null,
                source = "Manual",
                isExcluded = true,
                parentReimbursementId = expenseId,
            ),
        ).toInt()
    }

    @Test
    fun findRecentTransactionForMerge_skipsLinkedReimbursementAndReturnsOlderEligibleMatch() =
        runTest {
            val olderEligibleId =
                writeDao.insert(
                    Transaction(
                        description = "Refund",
                        amount = 200.0,
                        date = 2000L,
                        transactionType = TransactionType.INCOME,
                        accountId = 1,
                        categoryId = 1,
                        notes = null,
                        source = "Manual",
                    ),
                ).toInt()
            insertLinkedRefund()

            val recent = findMergeCandidate("Refund", TransactionType.INCOME)
            assertNotNull(recent)
            assertEquals(olderEligibleId, recent.id)
        }

    @Test
    fun findRecentTransactionForMerge_returnsNullWhenOnlyMatchIsLinkedReimbursement() =
        runTest {
            insertLinkedRefund()

            val recent = findMergeCandidate("Refund", TransactionType.INCOME)
            assertNull(recent)
        }

    /** Looks up the merge candidate for [merchant] on account 1 from `1500L`, as the SMS merge prompt does. */
    private suspend fun findMergeCandidate(
        merchant: String,
        type: TransactionType,
    ): Transaction? =
        queryDao.findRecentTransactionForMerge(
            merchant = merchant,
            accountId = 1,
            transactionType = type,
            timeWindowStart = 1500L,
            newTxnId = 999,
        )

    private suspend fun insertMergeCandidate(
        date: Long,
        isSplit: Boolean = false,
        status: TransactionStatus = TransactionStatus.CONFIRMED,
    ): Int =
        writeDao.insert(
            Transaction(
                description = "Zomato",
                amount = 400.0,
                date = date,
                transactionType = TransactionType.EXPENSE,
                accountId = 1,
                categoryId = 1,
                notes = null,
                source = "Manual",
                isSplit = isSplit,
                status = status,
            ),
        ).toInt()

    /** Inserts newer split, PENDING and SKIPPED "Zomato" rows that the merge lookup must never return. */
    private suspend fun insertBlockedMergeCandidates() {
        insertMergeCandidate(date = 3000L, isSplit = true)
        insertMergeCandidate(date = 4000L, status = TransactionStatus.PENDING)
        insertMergeCandidate(date = 5000L, status = TransactionStatus.SKIPPED)
    }

    @Test
    fun findRecentTransactionForMerge_skipsSplitPendingAndSkippedAndReturnsOlderEligibleMatch() =
        runTest {
            val olderEligibleId = insertMergeCandidate(date = 2000L)
            insertBlockedMergeCandidates()

            val recent = findMergeCandidate("Zomato", TransactionType.EXPENSE)
            assertNotNull(recent)
            assertEquals(olderEligibleId, recent.id)
        }

    @Test
    fun findRecentTransactionForMerge_returnsNullWhenOnlyMatchesAreSplitPendingOrSkipped() =
        runTest {
            insertBlockedMergeCandidates()

            assertNull(findMergeCandidate("Zomato", TransactionType.EXPENSE))
        }

    @Test
    fun testHasExecutedTransactionForRuleSince() =
        runTest {
            val ruleId = 42
            val cycleStart = 2000L

            // 1. Initially no transactions for ruleId 42
            assertFalse(queryDao.hasExecutedTransactionForRuleSince(ruleId, cycleStart))

            // 2. Insert transaction before cycle start
            val pastTxn =
                Transaction(
                    description = "Past Bill",
                    amount = 100.0,
                    date = 1000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    status = TransactionStatus.CONFIRMED,
                    recurringRuleId = ruleId,
                )
            writeDao.insert(pastTxn)
            assertFalse(queryDao.hasExecutedTransactionForRuleSince(ruleId, cycleStart))

            // 3. Insert PENDING transaction within cycle -> should still be false
            val pendingTxn =
                Transaction(
                    description = "Draft Bill",
                    amount = 100.0,
                    date = 3000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    status = TransactionStatus.PENDING,
                    recurringRuleId = ruleId,
                )
            writeDao.insert(pendingTxn)
            assertFalse(queryDao.hasExecutedTransactionForRuleSince(ruleId, cycleStart))

            // 4. Insert CONFIRMED transaction within cycle -> should return true
            val confirmedTxn =
                Transaction(
                    description = "Confirmed Bill",
                    amount = 100.0,
                    date = 2500L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    status = TransactionStatus.CONFIRMED,
                    recurringRuleId = ruleId,
                )
            writeDao.insert(confirmedTxn)
            assertTrue(queryDao.hasExecutedTransactionForRuleSince(ruleId, cycleStart))

            // 5. Test another rule with SKIPPED transaction within cycle -> should also return true
            val skippedRuleId = 43
            assertFalse(queryDao.hasExecutedTransactionForRuleSince(skippedRuleId, cycleStart))
            val skippedTxn =
                Transaction(
                    description = "Skipped Bill",
                    amount = 50.0,
                    date = 2200L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    status = TransactionStatus.SKIPPED,
                    recurringRuleId = skippedRuleId,
                )
            writeDao.insert(skippedTxn)
            assertTrue(queryDao.hasExecutedTransactionForRuleSince(skippedRuleId, cycleStart))
        }

    @Test
    fun testGetTransactionsForAccountExcludesPendingAndSkippedDrafts() =
        runTest {
            val confirmed =
                Transaction(
                    description = "Confirmed Swipe",
                    amount = 1200.0,
                    date = 3000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    status = TransactionStatus.CONFIRMED,
                )
            val pending =
                Transaction(
                    description = "Pending Recurring",
                    amount = 500.0,
                    date = 4000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    status = TransactionStatus.PENDING,
                )
            val skipped =
                Transaction(
                    description = "Skipped Recurring",
                    amount = 700.0,
                    date = 5000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    status = TransactionStatus.SKIPPED,
                )

            writeDao.insert(confirmed)
            writeDao.insert(pending)
            writeDao.insert(skipped)

            val result = queryDao.getTransactionsForAccount(1).first()
            assertEquals(1, result.size)
            assertEquals("Confirmed Swipe", result.first().description)
            assertEquals(TransactionStatus.CONFIRMED, result.first().status)
        }
}
