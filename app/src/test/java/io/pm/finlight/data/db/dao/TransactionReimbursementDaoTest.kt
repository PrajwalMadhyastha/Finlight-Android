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
class TransactionReimbursementDaoTest {
    @get:Rule
    val dbRule = DatabaseTestRule()

    private lateinit var reimbursementDao: TransactionReimbursementDao
    private lateinit var writeDao: TransactionWriteDao
    private lateinit var accountDao: AccountDao
    private lateinit var categoryDao: CategoryDao

    private val account1 = Account(id = 1, name = "Salary Account", type = "Bank")
    private val account2 = Account(id = 2, name = "Credit Card", type = "Card")
    private val account3 = Account(id = 3, name = "Other Bank", type = "Bank")
    private val category1 = Category(id = 1, name = "Business", iconKey = "work", colorKey = "blue")

    @Before
    fun setup() =
        runTest {
            reimbursementDao = dbRule.db.transactionReimbursementDao()
            writeDao = dbRule.db.transactionWriteDao()
            accountDao = dbRule.db.accountDao()
            categoryDao = dbRule.db.categoryDao()

            accountDao.insertAll(listOf(account1, account2, account3))
            categoryDao.insertAll(listOf(category1))
        }

    private suspend fun insertTransaction(
        description: String,
        amount: Double,
        accountId: Int,
        transactionType: TransactionType,
        date: Long = 1000L,
        parentReimbursementId: Int? = null,
    ): Int =
        writeDao.insert(
            Transaction(
                description = description,
                amount = amount,
                date = date,
                transactionType = transactionType,
                accountId = accountId,
                categoryId = category1.id,
                notes = null,
                source = "Manual",
                parentReimbursementId = parentReimbursementId,
            ),
        ).toInt()

    @Test
    fun testReimbursementLinking() =
        runTest {
            val expenseTxn =
                Transaction(
                    description = "Flight Ticket",
                    amount = 5000.0,
                    date = 1000L,
                    transactionType = TransactionType.EXPENSE,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "Manual"
                )
            val incomeTxn =
                Transaction(
                    description = "Flight Reimbursement",
                    amount = 5000.0,
                    date = 2000L,
                    transactionType = TransactionType.INCOME,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "Manual"
                )

            val expenseId = writeDao.insert(expenseTxn).toInt()
            val incomeId = writeDao.insert(incomeTxn).toInt()

            val candidates = reimbursementDao.getCandidateReimbursements(excludeExpenseId = expenseId).first()
            assertEquals(1, candidates.size)
            assertEquals(incomeId, candidates.first().transaction.id)

            // Link them with optional surplusTxnId
            val surplusTxn =
                Transaction(
                    description = "Flight Reimbursement (Surplus)",
                    amount = 500.0,
                    date = 2000L,
                    transactionType = TransactionType.INCOME,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    source = "Manual"
                )
            val surplusId = writeDao.insert(surplusTxn).toInt()

            reimbursementDao.linkReimbursement(incomeId = incomeId, expenseId = expenseId, surplusTxnId = surplusId)

            val reimbursementsForExpense = reimbursementDao.getReimbursementsForExpense(expenseId).first()
            assertEquals(1, reimbursementsForExpense.size)
            assertEquals(incomeId, reimbursementsForExpense.first().transaction.id)
            assertEquals(surplusId, reimbursementsForExpense.first().transaction.linkedSurplusTxnId)

            val linkedExpense = reimbursementDao.getLinkedExpenseForReimbursement(incomeId).first()
            assertNotNull(linkedExpense)
            assertEquals(expenseId, linkedExpense.transaction.id)

            val countSync = reimbursementDao.getReimbursementsCountSync(expenseId)
            assertEquals(1, countSync)

            // Unlink
            reimbursementDao.unlinkReimbursement(incomeId = incomeId)
            val unlinkedAfter = reimbursementDao.getLinkedExpenseForReimbursement(incomeId).first()
            assertNull(unlinkedAfter)
        }

    @Test
    fun testReimbursementsWhenNoneExist() =
        runTest {
            val reimbursements = reimbursementDao.getReimbursementsForExpense(999).first()
            assertTrue(reimbursements.isEmpty())

            val count = reimbursementDao.getReimbursementsCountSync(999)
            assertEquals(0, count)

            val linked = reimbursementDao.getLinkedExpenseForReimbursement(999).first()
            assertNull(linked)
        }

    @Test
    fun getReimbursementsForAccountExpenses_returnsSameAndExternalAccountReimbursements() =
        runTest {
            val expenseId =
                insertTransaction(
                    description = "CC Hotel",
                    amount = 4000.0,
                    accountId = account2.id,
                    transactionType = TransactionType.EXPENSE,
                )
            val sameAccountReimbId =
                insertTransaction(
                    description = "Same Card Refund",
                    amount = 1000.0,
                    accountId = account2.id,
                    transactionType = TransactionType.INCOME,
                    date = 2000L,
                )
            val externalAccountReimbId =
                insertTransaction(
                    description = "Bank UPI Reimbursement",
                    amount = 3000.0,
                    accountId = account1.id,
                    transactionType = TransactionType.INCOME,
                    date = 3000L,
                )

            reimbursementDao.linkReimbursement(incomeId = sameAccountReimbId, expenseId = expenseId)
            reimbursementDao.linkReimbursement(incomeId = externalAccountReimbId, expenseId = expenseId)

            val results = reimbursementDao.getReimbursementsForAccountExpenses(account2.id).first()
            assertEquals(setOf(sameAccountReimbId, externalAccountReimbId), results.map { it.id }.toSet())
        }

    @Test
    fun getReimbursementsForAccountExpenses_excludesReimbursementsForOtherAccounts() =
        runTest {
            val cardExpenseId =
                insertTransaction(
                    description = "Card Expense",
                    amount = 2000.0,
                    accountId = account2.id,
                    transactionType = TransactionType.EXPENSE,
                )
            val otherExpenseId =
                insertTransaction(
                    description = "Other Expense",
                    amount = 1500.0,
                    accountId = account3.id,
                    transactionType = TransactionType.EXPENSE,
                )
            val cardReimbId =
                insertTransaction(
                    description = "Reimb for Card",
                    amount = 2000.0,
                    accountId = account1.id,
                    transactionType = TransactionType.INCOME,
                )
            val otherReimbOnCardId =
                insertTransaction(
                    description = "Reimb for Other",
                    amount = 1500.0,
                    accountId = account2.id,
                    transactionType = TransactionType.INCOME,
                )

            reimbursementDao.linkReimbursement(incomeId = cardReimbId, expenseId = cardExpenseId)
            reimbursementDao.linkReimbursement(incomeId = otherReimbOnCardId, expenseId = otherExpenseId)

            val cardResults = reimbursementDao.getReimbursementsForAccountExpenses(account2.id).first()
            assertEquals(listOf(cardReimbId), cardResults.map { it.id })

            val otherResults = reimbursementDao.getReimbursementsForAccountExpenses(account3.id).first()
            assertEquals(listOf(otherReimbOnCardId), otherResults.map { it.id })
        }

    @Test
    fun getReimbursementsForAccountExpenses_excludesNonIncomeRowsLinkedToAccountExpense() =
        runTest {
            val expenseId =
                insertTransaction(
                    description = "Team Dinner",
                    amount = 3000.0,
                    accountId = account2.id,
                    transactionType = TransactionType.EXPENSE,
                )
            val validIncomeId =
                insertTransaction(
                    description = "Valid Income Reimb",
                    amount = 1000.0,
                    accountId = account1.id,
                    transactionType = TransactionType.INCOME,
                    parentReimbursementId = expenseId,
                )
            insertTransaction(
                description = "Malformed Expense Row",
                amount = 500.0,
                accountId = account1.id,
                transactionType = TransactionType.EXPENSE,
                parentReimbursementId = expenseId,
            )
            insertTransaction(
                description = "Malformed Transfer Row",
                amount = 500.0,
                accountId = account1.id,
                transactionType = TransactionType.TRANSFER,
                parentReimbursementId = expenseId,
            )

            val results = reimbursementDao.getReimbursementsForAccountExpenses(account2.id).first()
            assertEquals(listOf(validIncomeId), results.map { it.id })
        }

    @Test
    fun getReimbursementsForAccountExpenses_emitsEmptyListWhenNoLinkedReimbursementsExist() =
        runTest {
            insertTransaction(
                description = "Unlinked Expense",
                amount = 500.0,
                accountId = account2.id,
                transactionType = TransactionType.EXPENSE,
            )
            insertTransaction(
                description = "Unlinked Income",
                amount = 500.0,
                accountId = account1.id,
                transactionType = TransactionType.INCOME,
            )

            assertTrue(reimbursementDao.getReimbursementsForAccountExpenses(account2.id).first().isEmpty())
            assertTrue(reimbursementDao.getReimbursementsForAccountExpenses(999).first().isEmpty())
        }
}
