package io.pm.finlight.data.repository

import android.os.Build
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.*
import io.pm.finlight.*
import io.pm.finlight.data.db.AppDatabase
import io.pm.finlight.data.db.dao.TransactionAnalyticsDao
import io.pm.finlight.data.db.dao.TransactionQueryDao
import io.pm.finlight.data.db.dao.TransactionReimbursementDao
import io.pm.finlight.data.db.dao.TransactionWriteDao
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import app.cash.turbine.test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

import io.pm.finlight.utils.TestDispatcherProvider

@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class TransactionRepositoryDomainDaoTest {
    private val writeDao: TransactionWriteDao = mockk(relaxed = true)
    private val queryDao: TransactionQueryDao = mockk(relaxed = true)
    private val analyticsDao: TransactionAnalyticsDao = mockk(relaxed = true)
    private val reimbursementDao: TransactionReimbursementDao = mockk(relaxed = true)
    private val db: AppDatabase = mockk(relaxed = true)
    private val testDispatcherProvider = TestDispatcherProvider()

    private lateinit var repository: TransactionRepository

    @Before
    fun setup() {
        every { queryDao.getAllTransactions() } returns flowOf(emptyList())

        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { any<AppDatabase>().withTransaction<Any?>(any()) } coAnswers {
            val block = secondArg<suspend () -> Any?>()
            block()
        }

        repository =
            TransactionRepository(
                transactionWriteDao = writeDao,
                transactionQueryDao = queryDao,
                transactionAnalyticsDao = analyticsDao,
                transactionReimbursementDao = reimbursementDao,
                db = db,
                dispatcherProvider = testDispatcherProvider,
            )
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun testDelegationToWriteDao() =
        runTest {
            val txn =
                Transaction(
                    id = 1,
                    description = "Test Txn",
                    amount = 100.0,
                    date = 1000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "Manual",
                )
            coEvery { writeDao.insert(any()) } returns 10L

            val id = repository.insertTransactionWithTags(txn, emptySet())
            assertEquals(10L, id)
            coVerify(exactly = 1) { writeDao.insert(txn) }

            repository.updateTransactionWithTags(txn, emptySet())
            coVerify(exactly = 1) { writeDao.update(txn) }

            repository.delete(txn)
            coVerify(exactly = 1) { writeDao.delete(txn) }
        }

    @Test
    fun testDelegationToQueryDao() =
        runTest {
            every { queryDao.getFirstTransactionDate() } returns flowOf(123456L)

            val result = repository.getFirstTransactionDate().first()
            assertEquals(123456L, result)
            verify(exactly = 1) { queryDao.getFirstTransactionDate() }
        }

    @Test
    fun testDelegationToAnalyticsDao() =
        runTest {
            val summary = FinancialSummary(totalIncome = 500.0, totalExpenses = 200.0)
            every { analyticsDao.getFinancialSummaryForRangeFlow(any(), any()) } returns flowOf(summary)

            val result = repository.getFinancialSummaryForRangeFlow(100L, 200L).first()
            assertNotNull(result)
            assertEquals(500.0, result.totalIncome)
            assertEquals(200.0, result.totalExpenses)
            verify(exactly = 1) { analyticsDao.getFinancialSummaryForRangeFlow(100L, 200L) }
        }

    @Test
    fun testDelegationToGetDailySpendingForDateRange() =
        runTest {
            val dailyTotals = listOf(DailyTotal("2025-09-01", 100.0))
            every { analyticsDao.getDailySpendingForDateRange(100L, 200L) } returns flowOf(dailyTotals)

            val result = repository.getDailySpendingForDateRange(100L, 200L).first()
            assertEquals(dailyTotals, result)
            verify(exactly = 1) { analyticsDao.getDailySpendingForDateRange(100L, 200L) }
        }

    @Test
    fun testDelegationToReimbursementDao() =
        runTest {
            val incomeTxn = Transaction(id = 1, description = "Income", amount = 50.0, date = 1000L, accountId = 1, categoryId = 1, transactionType = TransactionType.INCOME, notes = null, parentReimbursementId = null)
            val linkedIncomeTxn = incomeTxn.copy(parentReimbursementId = 2)
            val expenseTxn = Transaction(id = 2, description = "Expense", amount = 100.0, date = 1000L, accountId = 1, categoryId = 1, transactionType = TransactionType.EXPENSE, notes = null)

            coEvery { queryDao.getTransactionByIdSync(1) } returnsMany listOf(incomeTxn, linkedIncomeTxn)
            coEvery { queryDao.getTransactionByIdSync(2) } returns expenseTxn
            coJustRun { reimbursementDao.linkReimbursement(any(), any(), any()) }

            repository.linkReimbursement(1, 2)
            coVerify(exactly = 1) { reimbursementDao.linkReimbursement(1, 2, null) }

            coJustRun { reimbursementDao.unlinkReimbursement(any()) }
            repository.unlinkReimbursement(1)
            coVerify(exactly = 1) { reimbursementDao.unlinkReimbursement(1) }
        }

    @Test
    fun testDelegationToGetReimbursementsForAccountExpenses() =
        runTest {
            val reimbursement = Transaction(id = 3, description = "Splitwise Refund", amount = 250.0, date = 2000L, accountId = 5, categoryId = 1, transactionType = TransactionType.INCOME, notes = null, parentReimbursementId = 10)
            every { reimbursementDao.getReimbursementsForAccountExpenses(7) } returns flowOf(listOf(reimbursement))

            repository.getReimbursementsForAccountExpenses(7).test {
                assertEquals(listOf(reimbursement), awaitItem())
                awaitComplete()
            }
            verify(exactly = 1) { reimbursementDao.getReimbursementsForAccountExpenses(7) }
        }

    @Test
    fun testDelegationToFindPotentialTransfers() =
        runTest {
            val candidate = Transaction(id = 2, description = "Income", amount = 100.0, date = 1000L, accountId = 2, categoryId = 1, transactionType = TransactionType.INCOME, notes = null)
            coEvery { queryDao.findPotentialTransfers(100.0, 1, TransactionType.EXPENSE, 500L, 1500L) } returns listOf(candidate)

            val result = repository.findPotentialTransfers(100.0, 1, TransactionType.EXPENSE, 500L, 1500L)
            assertEquals(listOf(candidate), result)
            coVerify(exactly = 1) { queryDao.findPotentialTransfers(100.0, 1, TransactionType.EXPENSE, 500L, 1500L) }
        }

    @Test
    fun testDelegationToLinkTransfer() =
        runTest {
            coJustRun { writeDao.updateTransferLinkStatus(any(), any(), any()) }

            repository.linkTransfer(1, 2)

            coVerify(exactly = 1) { any<AppDatabase>().withTransaction<Any?>(any()) }
            coVerify(exactly = 1) { writeDao.updateTransferLinkStatus(1, 2, true) }
            coVerify(exactly = 1) { writeDao.updateTransferLinkStatus(2, 1, true) }
        }

    @Test
    fun testDelegationToGetPendingTransactionsFlow() =
        runTest {
            val pendingTxn =
                Transaction(
                    id = 1,
                    description = "Pending Bill",
                    amount = 100.0,
                    date = 1000L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    status = TransactionStatus.PENDING,
                )
            every { queryDao.getPendingTransactions() } returns flowOf(listOf(pendingTxn))

            repository.getPendingTransactionsFlow().test {
                assertEquals(listOf(pendingTxn), awaitItem())
                awaitComplete()
            }
            verify(exactly = 1) { queryDao.getPendingTransactions() }
        }

    @Test
    fun testDelegationToConfirmTransactionWithoutAmount() =
        runTest {
            coJustRun { writeDao.confirmTransaction(any()) }

            repository.confirmTransaction(transactionId = 42)

            coVerify(exactly = 1) { any<AppDatabase>().withTransaction<Any?>(any()) }
            coVerify(exactly = 0) { writeDao.updateAmount(any(), any()) }
            coVerify(exactly = 1) { writeDao.confirmTransaction(42) }
        }

    @Test
    fun testDelegationToConfirmTransactionWithAmount() =
        runTest {
            coJustRun { writeDao.updateAmount(any(), any()) }
            coJustRun { writeDao.confirmTransaction(any()) }

            repository.confirmTransaction(transactionId = 42, confirmedAmount = 150.0)

            coVerify(exactly = 1) { any<AppDatabase>().withTransaction<Any?>(any()) }
            coVerifyOrder {
                writeDao.updateAmount(42, 150.0)
                writeDao.confirmTransaction(42)
            }
        }

    @Test
    fun testDelegationToConfirmTransactionPropagatesExceptionWhenUpdateAmountFails() =
        runTest {
            coEvery { writeDao.updateAmount(42, 150.0) } throws RuntimeException("DB write failed")

            assertFailsWith<RuntimeException> {
                repository.confirmTransaction(transactionId = 42, confirmedAmount = 150.0)
            }

            coVerify(exactly = 1) { any<AppDatabase>().withTransaction<Any?>(any()) }
            coVerify(exactly = 1) { writeDao.updateAmount(42, 150.0) }
            coVerify(exactly = 0) { writeDao.confirmTransaction(42) }
        }

    @Test
    fun testConfirmTransactionWithInvalidAmountThrowsIllegalArgumentException() =
        runTest {
            val invalidAmounts = listOf(0.0, -50.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)
            for (invalidAmount in invalidAmounts) {
                assertFailsWith<IllegalArgumentException> {
                    repository.confirmTransaction(transactionId = 42, confirmedAmount = invalidAmount)
                }
            }

            coVerify(exactly = 0) { any<AppDatabase>().withTransaction<Any?>(any()) }
            coVerify(exactly = 0) { writeDao.updateAmount(any(), any()) }
            coVerify(exactly = 0) { writeDao.confirmTransaction(any()) }
        }

    @Test
    fun testDelegationToSkipTransaction() =
        runTest {
            coJustRun { writeDao.skipTransaction(any()) }

            repository.skipTransaction(transactionId = 42)

            coVerify(exactly = 1) { writeDao.skipTransaction(42) }
        }

    @Test
    fun testDelegationToWorkerAnalyticsAndQueryApis() =
        runTest {
            val sampleTxn =
                Transaction(
                    id = 7,
                    description = "Electricity Bill",
                    amount = 1200.0,
                    date = 1500L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    smsSignature = "sig_elec",
                    status = TransactionStatus.PENDING,
                    recurringRuleId = 10,
                )

            coEvery { queryDao.hasExecutedTransactionForRuleSince(10, 1000L) } returns true
            coEvery { queryDao.getPendingTransactionForRule(10) } returns sampleTxn
            coEvery { queryDao.getPendingTransactionsSync() } returns listOf(sampleTxn)
            coEvery { analyticsDao.getAverageDailySpendingForRange(100L, 200L) } returns 45.5
            coEvery { queryDao.getTransactionsWithSignatureSince(500L) } returns listOf(sampleTxn)
            coEvery { queryDao.getTransactionsBySignature("sig_elec") } returns listOf(sampleTxn)

            assertEquals(true, repository.hasExecutedTransactionForRuleSince(10, 1000L))
            coVerify(exactly = 1) { queryDao.hasExecutedTransactionForRuleSince(10, 1000L) }

            assertEquals(sampleTxn, repository.getPendingTransactionForRule(10))
            coVerify(exactly = 1) { queryDao.getPendingTransactionForRule(10) }

            assertEquals(listOf(sampleTxn), repository.getPendingTransactions())
            coVerify(exactly = 1) { queryDao.getPendingTransactionsSync() }

            assertEquals(45.5, repository.getAverageDailySpendingForRange(100L, 200L))
            coVerify(exactly = 1) { analyticsDao.getAverageDailySpendingForRange(100L, 200L) }

            assertEquals(listOf(sampleTxn), repository.getTransactionsWithSignatureSince(500L))
            coVerify(exactly = 1) { queryDao.getTransactionsWithSignatureSince(500L) }

            assertEquals(listOf(sampleTxn), repository.getTransactionsBySignature("sig_elec"))
            coVerify(exactly = 1) { queryDao.getTransactionsBySignature("sig_elec") }
        }

    @Test
    fun testDelegationToInsertTransactionAndUpdateRecurringRuleId() =
        runTest {
            val sampleTxn =
                Transaction(
                    id = 15,
                    description = "Wifi",
                    amount = 800.0,
                    date = 2000L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                )
            coEvery { writeDao.insert(sampleTxn) } returns 15L
            coJustRun { writeDao.updateRecurringRuleId(15, 20) }

            val insertedId = repository.insertTransaction(sampleTxn)
            assertEquals(15L, insertedId)
            coVerify(exactly = 1) { writeDao.insert(sampleTxn) }

            repository.updateRecurringRuleId(15, 20)
            coVerify(exactly = 1) { writeDao.updateRecurringRuleId(15, 20) }
        }
}
