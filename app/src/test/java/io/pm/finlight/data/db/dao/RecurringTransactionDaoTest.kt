package io.pm.finlight.data.db.dao

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import io.pm.finlight.Account
import io.pm.finlight.RecurringTransaction
import io.pm.finlight.RecurringTransactionDao
import io.pm.finlight.TestApplication
import io.pm.finlight.TransactionType
import io.pm.finlight.util.DatabaseTestRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Calendar
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class RecurringTransactionDaoTest {
    @get:Rule
    val dbRule = DatabaseTestRule()

    private lateinit var recurringTransactionDao: RecurringTransactionDao
    private lateinit var accountDao: AccountDao

    @Before
    fun setup() =
        runTest {
            recurringTransactionDao = dbRule.db.recurringTransactionDao()
            accountDao = dbRule.db.accountDao()
            accountDao.insert(Account(id = 1, name = "Savings", type = "Bank"))
        }

    @Test
    fun `insert returns new row id`() =
        runTest {
            // Arrange
            val rule =
                RecurringTransaction(
                    description = "Netflix",
                    amount = 149.0,
                    transactionType = TransactionType.EXPENSE,
                    recurrenceInterval = "Monthly",
                    startDate = 0L,
                    accountId = 1,
                    categoryId = null,
                )

            // Act
            val newId = recurringTransactionDao.insert(rule)

            // Assert
            assertEquals(1L, newId)
        }

    @Test
    fun `updateLastRunDate correctly updates the timestamp`() =
        runTest {
            // Arrange
            val ruleId =
                recurringTransactionDao.insert(
                    RecurringTransaction(
                        description = "Spotify",
                        amount = 129.0,
                        transactionType = TransactionType.EXPENSE,
                        recurrenceInterval = "Monthly",
                        startDate = 0L,
                        accountId = 1,
                        categoryId = null,
                    ),
                ).toInt()

            val newTimestamp = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis

            // Act
            recurringTransactionDao.updateLastRunDate(ruleId, newTimestamp)

            // Assert
            recurringTransactionDao.getById(ruleId).test {
                val updatedRule = awaitItem()
                assertNotNull(updatedRule)
                assertEquals(newTimestamp, updatedRule?.lastRunDate)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `updateLastRunAndSkipCount updates both timestamp and skipCount atomically`() =
        runTest {
            // Arrange
            val ruleId =
                recurringTransactionDao.insert(
                    RecurringTransaction(
                        description = "Spotify",
                        amount = 129.0,
                        transactionType = TransactionType.EXPENSE,
                        recurrenceInterval = "Monthly",
                        startDate = 0L,
                        accountId = 1,
                        categoryId = null,
                        skipCount = 0,
                    ),
                ).toInt()

            val newTimestamp = 1700000000000L
            val newSkipCount = 3

            // Act
            recurringTransactionDao.updateLastRunAndSkipCount(ruleId, newTimestamp, newSkipCount)

            // Assert
            val updatedRule = recurringTransactionDao.getRuleById(ruleId)
            assertNotNull(updatedRule)
            assertEquals(newTimestamp, updatedRule?.lastRunDate)
            assertEquals(newSkipCount, updatedRule?.skipCount)
        }

    @Test
    fun `getRuleById returns correct rule`() =
        runTest {
            // Arrange
            val ruleId =
                recurringTransactionDao.insert(
                    RecurringTransaction(
                        description = "Gym",
                        amount = 45.0,
                        transactionType = TransactionType.EXPENSE,
                        recurrenceInterval = "Monthly",
                        startDate = 0L,
                        accountId = 1,
                        categoryId = null,
                    ),
                ).toInt()

            // Act
            val result = recurringTransactionDao.getRuleById(ruleId)

            // Assert
            assertNotNull(result)
            assertEquals(ruleId, result?.id)
            assertEquals("Gym", result?.description)
        }

    @Test
    fun `getRuleById returns null for non-existent id`() =
        runTest {
            val result = recurringTransactionDao.getRuleById(9999)
            assertNull(result)
        }

    @Test
    fun `update modifies rule correctly`() =
        runTest {
            // Arrange
            val id =
                recurringTransactionDao.insert(
                    RecurringTransaction(
                        description = "Old",
                        amount = 1.0,
                        transactionType = TransactionType.EXPENSE,
                        recurrenceInterval = "Monthly",
                        startDate = 0L,
                        accountId = 1,
                        categoryId = null,
                    ),
                ).toInt()
            val updatedRule =
                RecurringTransaction(
                    id = id,
                    description = "New",
                    amount = 2.0,
                    transactionType = TransactionType.INCOME,
                    recurrenceInterval = "Weekly",
                    startDate = 1L,
                    accountId = 1,
                    categoryId = null,
                )

            // Act
            recurringTransactionDao.update(updatedRule)

            // Assert
            recurringTransactionDao.getById(id).test {
                val fromDb = awaitItem()
                assertEquals("New", fromDb?.description)
                assertEquals(2.0, fromDb?.amount)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `delete removes a rule`() =
        runTest {
            // Arrange
            val rule =
                RecurringTransaction(
                    description = "Test",
                    amount = 1.0,
                    transactionType = TransactionType.EXPENSE,
                    recurrenceInterval = "Monthly",
                    startDate = 0L,
                    accountId = 1,
                    categoryId = null,
                )
            val id = recurringTransactionDao.insert(rule).toInt()

            // Act
            recurringTransactionDao.delete(rule.copy(id = id))

            // Assert
            recurringTransactionDao.getById(id).test {
                assertNull(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `getAllRulesFlow and getAllRulesList return all rules`() =
        runTest {
            // Arrange
            val rules =
                listOf(
                    RecurringTransaction(
                        description = "Rule1",
                        amount = 1.0,
                        transactionType = TransactionType.EXPENSE,
                        recurrenceInterval = "Monthly",
                        startDate = 0L,
                        accountId = 1,
                        categoryId = null,
                    ),
                    RecurringTransaction(
                        description = "Rule2",
                        amount = 2.0,
                        transactionType = TransactionType.EXPENSE,
                        recurrenceInterval = "Weekly",
                        startDate = 0L,
                        accountId = 1,
                        categoryId = null,
                    ),
                )
            rules.forEach { recurringTransactionDao.insert(it) }

            // Act & Assert for Flow
            recurringTransactionDao.getAllRulesFlow().test {
                assertEquals(2, awaitItem().size)
                cancelAndIgnoreRemainingEvents()
            }

            // Act & Assert for List
            val listResult = recurringTransactionDao.getAllRulesList()
            assertEquals(2, listResult.size)
        }

    @Test
    fun `getById returns correct rule`() =
        runTest {
            // Arrange
            val rule =
                RecurringTransaction(
                    description = "Netflix",
                    amount = 149.0,
                    transactionType = TransactionType.EXPENSE,
                    recurrenceInterval = "Monthly",
                    startDate = 0L,
                    accountId = 1,
                    categoryId = null,
                )
            val id = recurringTransactionDao.insert(rule).toInt()

            // Act & Assert
            recurringTransactionDao.getById(id).test {
                val fromDb = awaitItem()
                assertNotNull(fromDb)
                assertEquals(id, fromDb?.id)
                assertEquals("Netflix", fromDb?.description)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `getById returns null for non-existent id`() =
        runTest {
            // Arrange
            val rule =
                RecurringTransaction(
                    description = "Netflix",
                    amount = 149.0,
                    transactionType = TransactionType.EXPENSE,
                    recurrenceInterval = "Monthly",
                    startDate = 0L,
                    accountId = 1,
                    categoryId = null,
                )
            recurringTransactionDao.insert(rule)

            // Act & Assert
            recurringTransactionDao.getById(999).test { // A non-existent ID
                val fromDb = awaitItem()
                assertNull(fromDb)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `reassignRecurringTransactions updates accountId for matching rules`() =
        runTest {
            // Arrange
            accountDao.insert(Account(id = 2, name = "Target Account", type = "Bank"))
            val rule =
                RecurringTransaction(
                    description = "Gym",
                    amount = 50.0,
                    transactionType = TransactionType.EXPENSE,
                    recurrenceInterval = "Monthly",
                    startDate = 0L,
                    accountId = 1,
                    categoryId = null,
                )
            val ruleId = recurringTransactionDao.insert(rule).toInt()

            // Act
            recurringTransactionDao.reassignRecurringTransactions(listOf(1), 2)

            // Assert
            val allRules = recurringTransactionDao.getAllRulesList()
            val updatedRule = allRules.find { it.id == ruleId }
            assertNotNull(updatedRule)
            assertEquals(2, updatedRule?.accountId)
        }

    private fun rule(description: String) =
        RecurringTransaction(
            description = description,
            amount = 10.0,
            recurrenceInterval = "Monthly",
            startDate = 0L,
            accountId = 1,
            categoryId = null,
        )

    @Test
    fun `insertAll stores every rule and deleteAll removes them`() =
        runTest {
            val rules = listOf(rule("Water").copy(id = 1), rule("Power").copy(id = 2))

            recurringTransactionDao.insertAll(rules)
            assertEquals(rules, recurringTransactionDao.getAllRulesList().sortedBy { it.id })

            recurringTransactionDao.deleteAll()
            assertTrue(recurringTransactionDao.getAllRulesList().isEmpty())
        }
}
