package io.pm.finlight.ui.viewmodel

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import io.pm.finlight.*
import io.pm.finlight.utils.DateUtils
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.Captor
import org.mockito.Mock
import org.mockito.Mockito.*
import org.robolectric.annotation.Config
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min

@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class AccountViewModelTest : BaseViewModelTest() {
    @Mock
    private lateinit var accountRepository: AccountRepository

    @Mock
    private lateinit var transactionRepository: TransactionRepository

    @Mock
    private lateinit var settingsRepository: SettingsRepository

    @Mock
    private lateinit var mergeAccountsUseCase: io.pm.finlight.domain.usecase.MergeAccountsUseCase

    private lateinit var viewModel: AccountViewModel

    @Captor
    private lateinit var accountCaptor: ArgumentCaptor<Account>

    @Before
    override fun setup() {
        super.setup()

        // Setup default mock behaviors needed for ViewModel initialization
        `when`(accountRepository.accountsWithBalance).thenReturn(flowOf(emptyList()))
        `when`(settingsRepository.getDismissedMergeSuggestions()).thenReturn(flowOf(emptySet()))
        `when`(accountRepository.allAccounts).thenReturn(flowOf(emptyList()))
        `when`(transactionRepository.getReimbursementsForAccountExpenses(anyInt())).thenReturn(flowOf(emptyList()))
        runBlocking {
            `when`(accountRepository.getAllAccountsSnapshot()).thenReturn(emptyList())
        }

        viewModel =
            AccountViewModel(
                accountRepository,
                transactionRepository,
                settingsRepository,
                mergeAccountsUseCase,
                testDispatcher,
            )
    }

    @Test
    fun `accountsWithBalance should emit what the repository provides`() =
        runTest {
            // ARRANGE
            val mockAccounts =
                listOf(
                    AccountWithBalance(Account(id = 1, name = "Savings", type = "Bank"), 1000.0),
                    AccountWithBalance(Account(id = 2, name = "Credit Card", type = "Card"), -500.0),
                )
            `when`(accountRepository.accountsWithBalance).thenReturn(flowOf(mockAccounts))

            // ACT
            viewModel =
                AccountViewModel(
                    accountRepository,
                    transactionRepository,
                    settingsRepository,
                    mergeAccountsUseCase,
                    testDispatcher,
                )
            val result = viewModel.accountsWithBalance.first()

            // ASSERT
            assertEquals(mockAccounts, result)
        }

    @Test
    fun `toggleAccountSelection should add and remove ids from selection`() =
        runTest {
            // ACT
            viewModel.enterSelectionMode(null) // Enter selection mode first
            viewModel.toggleAccountSelection(1)
            // ASSERT
            assertEquals(setOf(1), viewModel.selectedAccountIds.value)

            // ACT
            viewModel.toggleAccountSelection(2)
            // ASSERT
            assertEquals(setOf(1, 2), viewModel.selectedAccountIds.value)

            // ACT
            viewModel.toggleAccountSelection(1)
            // ASSERT
            assertEquals(setOf(2), viewModel.selectedAccountIds.value)
        }

    @Test
    fun `clearSelectionMode should reset selection state`() =
        runTest {
            // ARRANGE
            viewModel.enterSelectionMode(1)
            viewModel.toggleAccountSelection(2)

            // ACT
            viewModel.clearSelectionMode()

            // ASSERT
            assertEquals(false, viewModel.isSelectionModeActive.value)
            assertTrue(viewModel.selectedAccountIds.value.isEmpty())
        }

    @Test
    fun `mergeSelectedAccounts should call repository and clear selection`() =
        runTest {
            // ARRANGE
            val destinationId = 1
            val sourceIds = listOf(2, 3)
            viewModel.enterSelectionMode(null)
            viewModel.toggleAccountSelection(destinationId)
            viewModel.toggleAccountSelection(sourceIds[0])
            viewModel.toggleAccountSelection(sourceIds[1])

            // ACT
            viewModel.mergeSelectedAccounts(destinationId)
            advanceUntilIdle()

            // ASSERT
            viewModel.uiEvent.test {
                assertEquals("Accounts merged successfully.", awaitItem())
            }
            verify(mergeAccountsUseCase).invoke(destinationId, sourceIds)
            assertEquals(false, viewModel.isSelectionModeActive.value)
            assertTrue(viewModel.selectedAccountIds.value.isEmpty())
        }

    @Test
    fun `suggestedMerges should identify similar account names`() =
        runTest {
            // ARRANGE
            val mockAccounts =
                listOf(
                    AccountWithBalance(Account(id = 1, name = "ICICI Bank", type = "Bank"), 1000.0),
                    AccountWithBalance(Account(id = 2, name = "ICICI - xx1234", type = "Card"), -500.0),
                    AccountWithBalance(Account(id = 3, name = "HDFC Bank", type = "Bank"), 2000.0),
                )
            `when`(accountRepository.accountsWithBalance).thenReturn(flowOf(mockAccounts))

            // ACT - Re-init to trigger the logic in the init block
            viewModel =
                AccountViewModel(
                    accountRepository,
                    transactionRepository,
                    settingsRepository,
                    mergeAccountsUseCase,
                    testDispatcher,
                )
            // Ensure all coroutines launched in init complete before we assert
            advanceUntilIdle()

            // ASSERT
            viewModel.suggestedMerges.test {
                // The flow has already settled on its final value. Await the one and only item.
                val suggestions = awaitItem()
                assertEquals(1, suggestions.size)
                val suggestion = suggestions.first()
                assertEquals(setOf(1, 2), setOf(suggestion.first.id, suggestion.second.id))

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `addAccount with existing name sends error event`() =
        runTest {
            // Arrange
            val accountName = "Existing Account"
            val existingAccount = Account(1, accountName, "Bank")
            `when`(accountRepository.getAllAccountsSnapshot()).thenReturn(listOf(existingAccount))

            // Act & Assert
            viewModel.uiEvent.test {
                viewModel.addAccount(accountName, "Card")
                advanceUntilIdle()

                assertEquals("An account named '$accountName' already exists.", awaitItem())
                verify(accountRepository, never()).insert(anyObject())
            }
        }

    @Test
    fun `addAccount failure sends error event`() =
        runTest {
            // Arrange
            val errorMessage = "DB Error"
            `when`(accountRepository.getAllAccountsSnapshot()).thenReturn(emptyList())
            `when`(accountRepository.insert(anyObject())).thenThrow(RuntimeException(errorMessage))

            // Act & Assert
            viewModel.uiEvent.test {
                viewModel.addAccount("New Account", "Bank")
                advanceUntilIdle()

                assertEquals("Error creating account: $errorMessage", awaitItem())
            }
        }

    @Test
    fun `deleteAccount success sends success event`() =
        runTest {
            // Arrange
            val accountToDelete = Account(1, "Test Account", "Bank")

            // Act & Assert
            viewModel.uiEvent.test {
                viewModel.deleteAccount(accountToDelete)
                advanceUntilIdle()

                verify(accountRepository).delete(accountToDelete)
                assertEquals("Account '${accountToDelete.name}' deleted.", awaitItem())
            }
        }

    @Test
    fun `deleteAccount failure sends error event`() =
        runTest {
            // Arrange
            val accountToDelete = Account(1, "Test Account", "Bank")
            val errorMessage = "DB Error"
            `when`(accountRepository.delete(anyObject())).thenThrow(RuntimeException(errorMessage))

            // Act & Assert
            viewModel.uiEvent.test {
                viewModel.deleteAccount(accountToDelete)
                advanceUntilIdle()

                assertEquals("Error deleting account: $errorMessage", awaitItem())
            }
        }

    @Test
    fun `mergeSelectedAccounts with invalid selection sends error event`() =
        runTest {
            // Arrange
            viewModel.enterSelectionMode(1) // Select only one account

            // Act & Assert
            viewModel.uiEvent.test {
                viewModel.mergeSelectedAccounts(1)
                advanceUntilIdle()

                assertEquals("Error: Invalid selection for merge.", awaitItem())
                verify(mergeAccountsUseCase, never()).invoke(anyInt(), anyList())
            }
        }

    @Test
    fun `mergeSelectedAccounts failure sends error event`() =
        runTest {
            // Arrange
            val destinationId = 1
            val sourceIds = listOf(2)
            val errorMessage = "DB Error"
            `when`(mergeAccountsUseCase.invoke(destinationId, sourceIds)).thenThrow(RuntimeException(errorMessage))

            viewModel.enterSelectionMode(null)
            viewModel.toggleAccountSelection(destinationId)
            viewModel.toggleAccountSelection(sourceIds[0])
            advanceUntilIdle()

            // Act & Assert
            viewModel.uiEvent.test {
                viewModel.mergeSelectedAccounts(destinationId)
                advanceUntilIdle()

                assertEquals("Error merging accounts: $errorMessage", awaitItem())
                // ViewModel should still clear selection mode even on failure
                assertEquals(false, viewModel.isSelectionModeActive.value)
                assertTrue(viewModel.selectedAccountIds.value.isEmpty())
            }
        }

    @Test
    fun `getAccountById calls repository`() =
        runTest {
            // Arrange
            val accountId = 1
            val account = Account(id = accountId, name = "Test", type = "Bank")
            `when`(accountRepository.getAccountById(accountId)).thenReturn(flowOf(account))

            // Act & Assert
            viewModel.getAccountById(accountId).test {
                assertEquals(account, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            verify(accountRepository).getAccountById(accountId)
        }

    @Test
    fun `getAccountBalance correctly calculates from transactions`() =
        runTest {
            // Arrange
            val accountId = 1
            val transactions =
                listOf(
                    TransactionDetails(
                        Transaction(
                            id = 1,
                            description = "",
                            categoryId = 1,
                            amount = 1000.0,
                            date = 0,
                            accountId = accountId,
                            notes = null,
                            transactionType = TransactionType.INCOME,
                        ),
                        emptyList(),
                        "",
                        "",
                        "",
                        "",
                        "",
                    ),
                    TransactionDetails(
                        Transaction(
                            id = 2,
                            description = "",
                            categoryId = 1,
                            amount = 250.0,
                            date = 0,
                            accountId = accountId,
                            notes = null,
                            transactionType = TransactionType.EXPENSE,
                        ),
                        emptyList(),
                        "",
                        "",
                        "",
                        "",
                        "",
                    ),
                    TransactionDetails(
                        Transaction(
                            id = 3,
                            description = "",
                            categoryId = 1,
                            amount = 50.50,
                            date = 0,
                            accountId = accountId,
                            notes = null,
                            transactionType = TransactionType.EXPENSE,
                        ),
                        emptyList(),
                        "",
                        "",
                        "",
                        "",
                        "",
                    ),
                )
            `when`(transactionRepository.getTransactionsForAccount(accountId)).thenReturn(flowOf(transactions.map { it.transaction }))

            // Act & Assert
            viewModel.getAccountBalance(accountId).test {
                val balance = awaitItem()
                // 1000.0 - 250.0 - 50.50 = 699.5, rounded to 700
                assertEquals(700L, balance)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `getTransactionsForAccount calls repository`() =
        runTest {
            // Arrange
            val accountId = 1
            val transactionDetails =
                listOf(
                    TransactionDetails(
                        Transaction(
                            id = 1,
                            description = "Test",
                            categoryId = 1,
                            amount = 100.0,
                            date = 0,
                            accountId = accountId,
                            notes = null,
                        ),
                        emptyList(),
                        "",
                        "",
                        "",
                        "",
                        "",
                    ),
                )
            `when`(transactionRepository.getTransactionsForAccountDetails(accountId)).thenReturn(flowOf(transactionDetails))

            // Act & Assert
            viewModel.getTransactionsForAccount(accountId).test {
                assertEquals(transactionDetails, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            verify(transactionRepository).getTransactionsForAccountDetails(accountId)
        }

    @Test
    fun `updateAccount calls repository`() =
        runTest {
            // Arrange
            val account = Account(id = 1, name = "Test", type = "Bank")

            // Act
            viewModel.updateAccount(account)
            advanceUntilIdle()

            // Assert
            verify(accountRepository).update(account)
        }

    @Test
    fun `renameAccount finds account and calls repository update`() =
        runTest {
            // Arrange
            val accountId = 1
            val originalAccount = Account(id = accountId, name = "Old Name", type = "Bank")
            val newName = "New Name"
            `when`(accountRepository.getAccountByIdSync(accountId)).thenReturn(originalAccount)

            // Act
            viewModel.renameAccount(accountId, newName)
            advanceUntilIdle()

            // Assert
            verify(accountRepository).update(capture(accountCaptor))
            val updatedAccount = accountCaptor.value
            assertEquals(newName, updatedAccount.name)
            assertEquals(accountId, updatedAccount.id)
        }

    @Test
    fun `renameAccount failure sends error event`() =
        runTest {
            val accountId = 1
            `when`(accountRepository.getAccountByIdSync(accountId)).thenThrow(RuntimeException("Sync error"))

            viewModel.uiEvent.test {
                viewModel.renameAccount(accountId, "New Name")
                val event = awaitItem()
                assertTrue(event.contains("Sync error"))
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `dismissMergeSuggestion calls settings repository`() =
        runTest {
            // Arrange
            val account1 = Account(id = 1, name = "Acc 1", type = "Bank")
            val account2 = Account(id = 2, name = "Acc 2", type = "Bank")
            val suggestion = Pair(account1, account2)
            val expectedKey = "${min(account1.id, account2.id)}|${max(account1.id, account2.id)}"

            // Act
            viewModel.dismissMergeSuggestion(suggestion)

            // Assert
            verify(settingsRepository).addDismissedMergeSuggestion(expectedKey)
        }

    @Test
    fun `dismissMergeSuggestion handles repository exception gracefully`() =
        runTest {
            // Arrange
            val account1 = Account(id = 1, name = "Acc 1", type = "Bank")
            val account2 = Account(id = 2, name = "Acc 2", type = "Bank")
            val suggestion = Pair(account1, account2)
            val expectedKey = "${min(account1.id, account2.id)}|${max(account1.id, account2.id)}"
            `when`(settingsRepository.addDismissedMergeSuggestion(expectedKey)).thenThrow(RuntimeException("Storage error"))

            // Act & Assert
            viewModel.uiEvent.test {
                viewModel.dismissMergeSuggestion(suggestion)
                assertEquals("Error dismissing merge suggestion: Storage error", awaitItem())
            }
            verify(settingsRepository).addDismissedMergeSuggestion(expectedKey)
        }

    @Test
    fun `enterSelectionModeWithSuggestions sets state correctly`() =
        runTest {
            // Arrange
            val accounts =
                listOf(
                    Account(id = 5, name = "Acc 5", type = "Bank"),
                    Account(id = 10, name = "Acc 10", type = "Bank"),
                )

            // Act
            viewModel.enterSelectionModeWithSuggestions(accounts)

            // Assert
            assertTrue(viewModel.isSelectionModeActive.value)
            assertEquals(setOf(5, 10), viewModel.selectedAccountIds.value)
        }

    @Test
    fun `enterSelectionMode sets state correctly`() =
        runTest {
            // Act (with ID)
            viewModel.enterSelectionMode(7)

            // Assert (with ID)
            assertTrue(viewModel.isSelectionModeActive.value)
            assertEquals(setOf(7), viewModel.selectedAccountIds.value)

            // Act (with null)
            viewModel.enterSelectionMode(null)

            // Assert (with null)
            assertTrue(viewModel.isSelectionModeActive.value)
            assertTrue(viewModel.selectedAccountIds.value.isEmpty())
        }

    @Test
    fun `checkAccountName returns EXACT for exact match`() =
        runTest {
            val account = Account(id = 1, name = "Exact Name", type = "Bank")
            `when`(accountRepository.getAllAccountsSnapshot()).thenReturn(listOf(account))

            val match = viewModel.checkAccountName("exact name", null)

            assertEquals(MatchType.EXACT, match.matchType)
            assertEquals(account, match.account)
        }

    @Test
    fun `checkAccountName returns SIMILAR for similar match`() =
        runTest {
            val account = Account(id = 1, name = "Amazon Pay", type = "Wallet")
            `when`(accountRepository.getAllAccountsSnapshot()).thenReturn(listOf(account))

            val match = viewModel.checkAccountName("Amazon Pays", null)

            assertEquals(MatchType.SIMILAR, match.matchType)
            assertEquals(account, match.account)
        }

    @Test
    fun `checkAccountName returns NONE for no match`() =
        runTest {
            val account = Account(id = 1, name = "Amazon Pay", type = "Wallet")
            `when`(accountRepository.getAllAccountsSnapshot()).thenReturn(listOf(account))

            val match = viewModel.checkAccountName("Google Pay", null)

            assertEquals(MatchType.NONE, match.matchType)
        }

    @Test
    fun `checkAccountName excludes given account ID`() =
        runTest {
            val account = Account(id = 1, name = "Amazon Pay", type = "Wallet")
            `when`(accountRepository.getAllAccountsSnapshot()).thenReturn(listOf(account))

            val match = viewModel.checkAccountName("Amazon Pay", excludeAccountId = 1)

            assertEquals(MatchType.NONE, match.matchType)
        }

    @Test
    fun `mergeAccounts overload triggers success callback`() =
        runTest {
            var callbackTriggered = false
            var successResult = false

            viewModel.mergeAccounts(1, listOf(2)) { success ->
                callbackTriggered = true
                successResult = success
            }
            advanceUntilIdle()

            verify(mergeAccountsUseCase).invoke(1, listOf(2))
            assertTrue(callbackTriggered)
            assertTrue(successResult)
        }

    @Test
    fun `mergeAccounts overload triggers error callback on exception`() =
        runTest {
            val errorMessage = "Merge Error"
            `when`(mergeAccountsUseCase.invoke(anyInt(), anyList())).thenThrow(RuntimeException(errorMessage))

            var callbackTriggered = false
            var successResult = true

            viewModel.mergeAccounts(1, listOf(2)) { success ->
                callbackTriggered = true
                successResult = success
            }
            advanceUntilIdle()

            assertTrue(callbackTriggered)
            assertEquals(false, successResult)
        }

    @Test
    fun `updateAccount with existing name triggers error callback`() =
        runTest {
            val account = Account(id = 1, name = "Duplicate", type = "Bank")
            val existing = Account(id = 2, name = "Duplicate", type = "Bank")
            `when`(accountRepository.getAllAccountsSnapshot()).thenReturn(listOf(existing))

            var callbackTriggered = false
            var successResult = true

            viewModel.updateAccount(account) { success ->
                callbackTriggered = true
                successResult = success
            }
            advanceUntilIdle()

            verify(accountRepository, never()).update(account)
            assertTrue(callbackTriggered)
            assertEquals(false, successResult)
        }

    @Test
    fun `addAccount success triggers callback`() =
        runTest {
            `when`(accountRepository.getAllAccountsSnapshot()).thenReturn(emptyList())

            var callbackTriggered = false
            var successResult = false

            viewModel.addAccount("New Account", "Bank") { success ->
                callbackTriggered = true
                successResult = success
            }
            advanceUntilIdle()

            verify(accountRepository).insert(anyObject())
            assertTrue(callbackTriggered)
            assertTrue(successResult)
        }

    @Test
    fun `checkAccountName with default excludeAccountId parameter finds match`() =
        runTest {
            val account = Account(id = 1, name = "HDFC", type = "Bank")
            `when`(accountRepository.getAllAccountsSnapshot()).thenReturn(listOf(account))

            val match = viewModel.checkAccountName("HDFC")

            assertEquals(MatchType.EXACT, match.matchType)
            assertEquals(account, match.account)
        }

    @Test
    fun `mergeAccounts with default callback executes successfully`() =
        runTest {
            viewModel.mergeAccounts(1, listOf(2))
            advanceUntilIdle()

            verify(mergeAccountsUseCase).invoke(1, listOf(2))
        }

    @Test
    fun `addAccount success when existing accounts have different names`() =
        runTest {
            val existing = Account(id = 1, name = "Different Name", type = "Bank")
            `when`(accountRepository.getAllAccountsSnapshot()).thenReturn(listOf(existing))

            var callbackTriggered = false
            var successResult = false

            viewModel.addAccount("New Unique Account", "Bank") { success ->
                callbackTriggered = true
                successResult = success
            }
            advanceUntilIdle()

            verify(accountRepository).insert(Account(name = "New Unique Account", type = "Bank"))
            assertTrue(callbackTriggered)
            assertTrue(successResult)
        }

    @Test
    fun `updateAccount succeeds when existing account has same id and same name`() =
        runTest {
            val account = Account(id = 1, name = "My Account", type = "Card")
            val sameAccountInDb = Account(id = 1, name = "My Account", type = "Bank")
            val otherAccountInDb = Account(id = 2, name = "Other Account", type = "Bank")
            `when`(accountRepository.getAllAccountsSnapshot()).thenReturn(listOf(sameAccountInDb, otherAccountInDb))

            var callbackTriggered = false
            var successResult = false

            viewModel.updateAccount(account) { success ->
                callbackTriggered = true
                successResult = success
            }
            advanceUntilIdle()

            verify(accountRepository).update(account)
            assertTrue(callbackTriggered)
            assertTrue(successResult)
        }

    @Test
    fun `checkAccountName handles extremely long names without freezing`() =
        runTest {
            val longName = "A".repeat(10_000)
            val existing = Account(id = 1, name = "A".repeat(10_000), type = "Bank")
            `when`(accountRepository.getAllAccountsSnapshot()).thenReturn(listOf(existing))

            val match = viewModel.checkAccountName(longName)
            assertEquals(MatchType.EXACT, match.matchType)
            assertEquals(1, match.account?.id)
        }

    @Test
    fun `suggestedMerges handles massive account name pair safely`() =
        runTest {
            val account1 = Account(id = 1, name = "A".repeat(5000), type = "Bank")
            val account2 = Account(id = 2, name = "A".repeat(5000), type = "Bank")
            `when`(accountRepository.accountsWithBalance).thenReturn(
                flowOf(listOf(AccountWithBalance(account1, 0.0), AccountWithBalance(account2, 0.0))),
            )

            val vm =
                AccountViewModel(
                    accountRepository,
                    transactionRepository,
                    settingsRepository,
                    mergeAccountsUseCase,
                    testDispatcher,
                )
            advanceUntilIdle()

            assertTrue(vm.suggestedMerges.value.isNotEmpty())
        }

    @Test
    fun `calculateCreditCardMetrics returns null for non-credit card and valid metrics for credit card without limit`() {
        val bankAccount = Account(id = 1, name = "Savings", type = "Bank", creditLimit = 50000.0, billingCycleDay = 15)
        val ccNoLimit = Account(id = 2, name = "Card", type = "Credit Card", creditLimit = null, billingCycleDay = 15)
        val ccZeroLimit = Account(id = 3, name = "Card", type = "Credit Card", creditLimit = 0.0, billingCycleDay = 15)

        assertEquals(null, viewModel.calculateCreditCardMetrics(bankAccount, emptyList()))

        val noLimitMetrics = viewModel.calculateCreditCardMetrics(ccNoLimit, emptyList())
        org.junit.Assert.assertNotNull(noLimitMetrics)
        assertEquals(null, noLimitMetrics?.creditLimit)
        assertEquals(null, noLimitMetrics?.availableLimit)
        assertEquals(null, noLimitMetrics?.utilizationPercentage)
        assertEquals(0.0, noLimitMetrics?.currentCycleSpend ?: 0.0, 0.01)

        val zeroLimitMetrics = viewModel.calculateCreditCardMetrics(ccZeroLimit, emptyList())
        org.junit.Assert.assertNotNull(zeroLimitMetrics)
        assertEquals(null, zeroLimitMetrics?.creditLimit)
    }

    @Test
    fun `calculateCreditCardMetrics excludes linked transfer bill payments from offsetting cycle spend`() {
        val testTime =
            Calendar.getInstance().apply {
                set(2025, Calendar.NOVEMBER, 10, 12, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val card = Account(id = 10, name = "HDFC Regalia", type = "Credit Card", creditLimit = 100000.0, billingCycleDay = 1)

        val insideCycleExpense =
            Calendar.getInstance().apply {
                set(2025, Calendar.NOVEMBER, 5, 10, 0, 0)
            }.timeInMillis
        val insideCycleBillPayment =
            Calendar.getInstance().apply {
                set(2025, Calendar.NOVEMBER, 6, 10, 0, 0)
            }.timeInMillis

        val txns =
            listOf(
                Transaction(id = 1, description = "Groceries", amount = 15000.0, date = insideCycleExpense, accountId = 10, categoryId = 1, notes = null, transactionType = TransactionType.EXPENSE),
                // Bill payment transferred from bank to credit card
                Transaction(id = 2, description = "Bill Payment", amount = 15000.0, date = insideCycleBillPayment, accountId = 10, categoryId = 1, notes = null, transactionType = TransactionType.INCOME, linkedTransferId = 999),
            )

        val metrics = viewModel.calculateCreditCardMetrics(card, txns, testTime)
        org.junit.Assert.assertNotNull(metrics)
        assertEquals(15000.0, metrics!!.currentCycleSpend, 0.01)
    }

    @Test
    fun `calculateCreditCardMetrics calculates correct spend, available limit, and utilization`() {
        val testTime =
            Calendar.getInstance().apply {
                set(2025, Calendar.NOVEMBER, 10, 12, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val card = Account(id = 10, name = "HDFC Regalia", type = "Credit Card", creditLimit = 100000.0, billingCycleDay = 24)

        // Active cycle for testTime is Oct 25, 2025 -> Nov 24, 2025
        val insideCycleExpense =
            Calendar.getInstance().apply {
                set(2025, Calendar.NOVEMBER, 5, 10, 0, 0)
            }.timeInMillis
        val insideCycleIncomeRefund =
            Calendar.getInstance().apply {
                set(2025, Calendar.NOVEMBER, 6, 10, 0, 0)
            }.timeInMillis
        val outsideCycleExpense =
            Calendar.getInstance().apply {
                set(2025, Calendar.OCTOBER, 20, 10, 0, 0)
            }.timeInMillis

        val txns =
            listOf(
                Transaction(id = 1, description = "Groceries", amount = 25000.0, date = insideCycleExpense, accountId = 10, categoryId = 1, notes = null, transactionType = TransactionType.EXPENSE),
                Transaction(id = 2, description = "Refund", amount = 5000.0, date = insideCycleIncomeRefund, accountId = 10, categoryId = 1, notes = null, transactionType = TransactionType.INCOME),
                Transaction(id = 3, description = "Old Spend", amount = 10000.0, date = outsideCycleExpense, accountId = 10, categoryId = 1, notes = null, transactionType = TransactionType.EXPENSE),
                Transaction(id = 4, description = "Excluded", amount = 5000.0, date = insideCycleExpense, accountId = 10, categoryId = 1, notes = null, transactionType = TransactionType.EXPENSE, isExcluded = true),
            )

        val metrics = viewModel.calculateCreditCardMetrics(card, txns, testTime)
        org.junit.Assert.assertNotNull(metrics)
        metrics!!

        // Net spend: 25000 - 5000 = 20000; Unbilled includes excluded 5000 -> 25000
        assertEquals(20000.0, metrics.currentCycleSpend, 0.01)
        assertEquals(25000.0, metrics.currentCycleUnbilled, 0.01)
        assertEquals(5000.0, metrics.excludedAndRepaidAmount, 0.01)
        assertEquals(75000.0, metrics.availableLimit ?: 0.0, 0.01)
        assertEquals(25.0f, metrics.utilizationPercentage ?: 0f, 0.01f)
        assertEquals(24, metrics.billingCycleDay)
        assertEquals(100000.0, metrics.creditLimit ?: 0.0, 0.01)
        assertTrue(metrics.daysRemainingInCycle > 0)
    }

    @Test
    fun `addAccount with creditLimit and billingCycleDay saves full details`() =
        runTest {
            var callbackTriggered = false
            var successResult = false

            viewModel.addAccount(
                name = "Axis Magnus",
                type = "Credit Card",
                creditLimit = 300000.0,
                billingCycleDay = 18,
            ) { success ->
                callbackTriggered = true
                successResult = success
            }
            advanceUntilIdle()

            verify(accountRepository).insert(
                Account(
                    name = "Axis Magnus",
                    type = "Credit Card",
                    creditLimit = 300000.0,
                    billingCycleDay = 18,
                ),
            )
            assertTrue(callbackTriggered)
            assertTrue(successResult)
        }

    @Test
    fun `getCreditCardMetrics emits metrics for credit card and null for others`() =
        runTest {
            val card = Account(id = 20, name = "ICICI Sapphiro", type = "Credit Card", creditLimit = 200000.0, billingCycleDay = 15)
            `when`(accountRepository.getAccountById(20)).thenReturn(flowOf(card))
            `when`(transactionRepository.getTransactionsForAccount(20)).thenReturn(flowOf(emptyList()))

            val metrics = viewModel.getCreditCardMetrics(20).first()
            org.junit.Assert.assertNotNull(metrics)
            assertEquals(200000.0, metrics?.creditLimit ?: 0.0, 0.01)

            val bank = Account(id = 21, name = "HDFC Salary", type = "Bank")
            `when`(accountRepository.getAccountById(21)).thenReturn(flowOf(bank))
            val bankMetrics = viewModel.getCreditCardMetrics(21).first()
            assertEquals(null, bankMetrics)
        }

    @Test
    fun `creditCardMetrics emits empty map when accountsWithBalance has no credit cards`() =
        runTest {
            val nonCcAccounts =
                listOf(
                    AccountWithBalance(Account(id = 1, name = "Savings", type = "Bank"), 1000.0),
                    AccountWithBalance(Account(id = 2, name = "Cash Wallet", type = "Wallet"), 500.0),
                )
            `when`(accountRepository.accountsWithBalance).thenReturn(flowOf(nonCcAccounts))

            viewModel =
                AccountViewModel(
                    accountRepository,
                    transactionRepository,
                    settingsRepository,
                    mergeAccountsUseCase,
                    testDispatcher,
                )

            viewModel.creditCardMetrics.test {
                val emission = awaitItem()
                assertEquals(emptyMap<Int, CreditCardMetrics>(), emission)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `creditCardMetrics emits map of metrics for active credit cards`() =
        runTest {
            val card = Account(id = 10, name = "HDFC Card", type = "Credit Card", creditLimit = 50000.0, billingCycleDay = 15)
            val accounts =
                listOf(
                    AccountWithBalance(card, 0.0),
                    AccountWithBalance(Account(id = 11, name = "SBI Savings", type = "Savings"), 2000.0),
                )
            val txns =
                listOf(
                    Transaction(
                        id = 1,
                        description = "Amazon",
                        amount = 5000.0,
                        date = System.currentTimeMillis(),
                        accountId = 10,
                        categoryId = 1,
                        notes = null,
                        transactionType = TransactionType.EXPENSE,
                    ),
                )

            `when`(accountRepository.accountsWithBalance).thenReturn(flowOf(accounts))
            `when`(transactionRepository.getTransactionsForAccount(10)).thenReturn(flowOf(txns))

            viewModel =
                AccountViewModel(
                    accountRepository,
                    transactionRepository,
                    settingsRepository,
                    mergeAccountsUseCase,
                    testDispatcher,
                )

            viewModel.creditCardMetrics.test {
                var item = awaitItem()
                if (item.isEmpty()) {
                    item = awaitItem()
                }
                assertTrue(item.containsKey(10))
                assertEquals(50000.0, item[10]?.creditLimit ?: 0.0, 0.01)
                assertEquals(5000.0, item[10]?.currentCycleSpend ?: 0.0, 0.01)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `getCreditCardMetrics returns null for null or non-credit card account, and metrics for cards with or without limit`() =
        runTest {
            // Null account
            `when`(accountRepository.getAccountById(99)).thenReturn(flowOf(null))
            assertEquals(null, viewModel.getCreditCardMetrics(99).first())

            // Non-credit card account
            val bankAccount = Account(id = 100, name = "Bank", type = "Bank")
            `when`(accountRepository.getAccountById(100)).thenReturn(flowOf(bankAccount))
            assertEquals(null, viewModel.getCreditCardMetrics(100).first())

            // Credit card with null limit still computes metrics
            val cardNullLimit = Account(id = 101, name = "Card", type = "Credit Card", creditLimit = null, billingCycleDay = 15)
            `when`(accountRepository.getAccountById(101)).thenReturn(flowOf(cardNullLimit))
            `when`(transactionRepository.getTransactionsForAccount(101)).thenReturn(flowOf(emptyList()))
            val nullLimitMetrics = viewModel.getCreditCardMetrics(101).first()
            org.junit.Assert.assertNotNull(nullLimitMetrics)
            assertEquals(null, nullLimitMetrics?.creditLimit)
            assertEquals(15, nullLimitMetrics?.billingCycleDay)
        }

    @Test
    fun `calculateCreditCardMetrics defaults billing cycle day to 1 when null`() {
        val card = Account(id = 10, name = "Card", type = "Credit Card", creditLimit = 50000.0, billingCycleDay = null)
        val metrics = viewModel.calculateCreditCardMetrics(card, emptyList())
        org.junit.Assert.assertNotNull(metrics)
        assertEquals(1, metrics?.billingCycleDay)
    }

    @Test
    fun `addAccount delegating overload passes null limit and billing cycle day`() =
        runTest {
            var callbackTriggered = false
            var successResult = false

            viewModel.addAccount(
                name = "Kotak Savings",
                type = "Savings",
            ) { success ->
                callbackTriggered = true
                successResult = success
            }
            advanceUntilIdle()

            verify(accountRepository).insert(
                Account(
                    name = "Kotak Savings",
                    type = "Savings",
                    creditLimit = null,
                    billingCycleDay = null,
                ),
            )
            assertTrue(callbackTriggered)
            assertTrue(successResult)
        }

    @Test
    fun `creditCardMetrics emits empty map when accountsWithBalance is empty`() =
        runTest {
            `when`(accountRepository.accountsWithBalance).thenReturn(flowOf(emptyList()))

            viewModel =
                AccountViewModel(
                    accountRepository,
                    transactionRepository,
                    settingsRepository,
                    mergeAccountsUseCase,
                    testDispatcher,
                )

            viewModel.creditCardMetrics.test {
                val emission = awaitItem()
                assertEquals(emptyMap<Int, CreditCardMetrics>(), emission)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `calculateCreditCardMetrics excludes excluded transactions from personal spend but includes them in unbilled`() {
        val currentTime = System.currentTimeMillis()
        val card = Account(id = 10, name = "Card", type = "Credit Card", creditLimit = 50000.0, billingCycleDay = 15)
        val (cycleStart, _) = DateUtils.getCreditCardBillingCycleRange(15, currentTime)

        val txns =
            listOf(
                Transaction(
                    id = 1,
                    description = "Valid",
                    amount = 2000.0,
                    date = currentTime,
                    accountId = 10,
                    categoryId = 1,
                    notes = null,
                    transactionType = TransactionType.EXPENSE,
                    isExcluded = false,
                ),
                Transaction(
                    id = 2,
                    description = "Excluded",
                    amount = 1500.0,
                    date = currentTime,
                    accountId = 10,
                    categoryId = 1,
                    notes = null,
                    transactionType = TransactionType.EXPENSE,
                    isExcluded = true,
                ),
                Transaction(
                    id = 3,
                    description = "Past",
                    amount = 3000.0,
                    date = cycleStart - 86400000L,
                    accountId = 10,
                    categoryId = 1,
                    notes = null,
                    transactionType = TransactionType.EXPENSE,
                    isExcluded = false,
                ),
            )

        val metrics = viewModel.calculateCreditCardMetrics(card, txns, currentTime)
        org.junit.Assert.assertNotNull(metrics)
        assertEquals(2000.0, metrics?.currentCycleSpend ?: 0.0, 0.01)
        assertEquals(3500.0, metrics?.currentCycleUnbilled ?: 0.0, 0.01)
        assertEquals(1500.0, metrics?.excludedAndRepaidAmount ?: 0.0, 0.01)
        assertEquals(46500.0, metrics?.availableLimit ?: 0.0, 0.01)
        assertEquals(7.0f, metrics?.utilizationPercentage ?: 0.0f, 0.01f)
    }

    private fun novTimestamp(
        day: Int,
        hour: Int = 10,
    ): Long =
        Calendar.getInstance().apply {
            set(2025, Calendar.NOVEMBER, day, hour, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun testCreditCard(
        id: Int = 10,
        limit: Double? = 100000.0,
        billingCycleDay: Int? = 1,
    ) = Account(
        id = id,
        name = "HDFC Regalia",
        type = "Credit Card",
        creditLimit = limit,
        billingCycleDay = billingCycleDay,
    )

    private fun testTxn(
        id: Int,
        amount: Double,
        date: Long,
        accountId: Int = 10,
        type: TransactionType = TransactionType.EXPENSE,
        isExcluded: Boolean = false,
        linkedTransferId: Int? = null,
        parentReimbursementId: Int? = null,
        status: TransactionStatus = TransactionStatus.CONFIRMED,
    ) = Transaction(
        id = id,
        description = "Txn $id",
        amount = amount,
        date = date,
        accountId = accountId,
        categoryId = 1,
        notes = null,
        transactionType = type,
        isExcluded = isExcluded,
        linkedTransferId = linkedTransferId,
        parentReimbursementId = parentReimbursementId,
        status = status,
    )

    @Test
    fun `calculateCreditCardMetrics includes excluded card expenses in unbilled and excludes excluded credits`() {
        val now = novTimestamp(10, 12)
        val card = testCreditCard(limit = 50000.0)
        val txns =
            listOf(
                testTxn(id = 1, amount = 4000.0, date = novTimestamp(5), isExcluded = true),
                // Excluded income credit should not reduce unbilled or personal spend
                testTxn(id = 2, amount = 1000.0, date = novTimestamp(6), type = TransactionType.INCOME, isExcluded = true),
                // Bill-payment transfer should not reduce unbilled or personal spend
                testTxn(id = 3, amount = 4000.0, date = novTimestamp(7), type = TransactionType.INCOME, linkedTransferId = 88),
            )

        val metrics = viewModel.calculateCreditCardMetrics(card, txns, now)!!
        assertEquals(0.0, metrics.currentCycleSpend, 0.01)
        assertEquals(4000.0, metrics.currentCycleUnbilled, 0.01)
        assertEquals(4000.0, metrics.excludedAndRepaidAmount, 0.01)
        assertEquals(46000.0, metrics.availableLimit ?: 0.0, 0.01)
        assertEquals(8.0f, metrics.utilizationPercentage ?: 0f, 0.01f)
    }

    @Test
    fun `calculateCreditCardMetrics restores external reimbursements linked to in-cycle expenses`() {
        val now = novTimestamp(10, 12)
        val card = testCreditCard(limit = 100000.0)
        val (_, cycleEnd) = DateUtils.getCreditCardBillingCycleRange(1, now)
        // Original swipe 5000 reduced to 2000 by ManageReimbursementUseCase after 2000 in-cycle and 1000 post-cycle UPI reimbursements
        val txns = listOf(testTxn(id = 101, amount = 2000.0, date = novTimestamp(5)))
        val reimbursements =
            listOf(
                // Valid external reimbursement in cycle
                testTxn(id = 201, amount = 2000.0, date = novTimestamp(6), accountId = 1, type = TransactionType.INCOME, isExcluded = true, parentReimbursementId = 101),
                // Valid external reimbursement dated after cycle end for an in-cycle expense -> still restores gross swipe
                testTxn(id = 204, amount = 1000.0, date = cycleEnd + 86_400_000L, accountId = 1, type = TransactionType.INCOME, isExcluded = true, parentReimbursementId = 101),
                // Non-INCOME row should be ignored as defense-in-depth
                testTxn(id = 202, amount = 999.0, date = novTimestamp(6), accountId = 1, type = TransactionType.EXPENSE, parentReimbursementId = 101),
                // Unlinked row (parentReimbursementId == null) should be ignored
                testTxn(id = 203, amount = 500.0, date = novTimestamp(6), accountId = 1, type = TransactionType.INCOME, parentReimbursementId = null),
            )

        val metrics = viewModel.calculateCreditCardMetrics(card, txns, now, reimbursements)!!
        assertEquals(2000.0, metrics.currentCycleSpend, 0.01)
        assertEquals(5000.0, metrics.currentCycleUnbilled, 0.01)
        assertEquals(3000.0, metrics.excludedAndRepaidAmount, 0.01)
        assertEquals(95000.0, metrics.availableLimit ?: 0.0, 0.01)
        assertEquals(5.0f, metrics.utilizationPercentage ?: 0f, 0.01f)
    }

    @Test
    fun `calculateCreditCardMetrics keeps direct card reimbursements and refunds deducted from unbilled`() {
        val now = novTimestamp(10, 12)
        val card = testCreditCard(limit = 100000.0)
        // Original swipe 5000 reduced to 3000 by 2000 direct card reimbursement (accountId == card.id, isExcluded = true),
        // plus an unlinked 500 merchant refund (isExcluded = false)
        val txns =
            listOf(
                testTxn(id = 101, amount = 3000.0, date = novTimestamp(5)),
                testTxn(id = 102, amount = 2000.0, date = novTimestamp(6), accountId = 10, type = TransactionType.INCOME, isExcluded = true, parentReimbursementId = 101),
                testTxn(id = 103, amount = 500.0, date = novTimestamp(7), accountId = 10, type = TransactionType.INCOME, isExcluded = false),
            )
        val reimbursements = listOf(txns[1])

        val metrics = viewModel.calculateCreditCardMetrics(card, txns, now, reimbursements)!!
        assertEquals(2500.0, metrics.currentCycleSpend, 0.01)
        assertEquals(2500.0, metrics.currentCycleUnbilled, 0.01)
        assertEquals(0.0, metrics.excludedAndRepaidAmount, 0.01)
        assertEquals(97500.0, metrics.availableLimit ?: 0.0, 0.01)
        assertEquals(2.5f, metrics.utilizationPercentage ?: 0f, 0.01f)
    }

    @Test
    fun `calculateCreditCardMetrics ignores reimbursements linked to out-of-cycle expenses`() {
        val now = novTimestamp(10, 12)
        val card = testCreditCard(limit = 50000.0, billingCycleDay = 1)
        val (cycleStart, _) = DateUtils.getCreditCardBillingCycleRange(1, now)
        val previousCycleDate = cycleStart - 86_400_000L

        val txns =
            listOf(
                testTxn(id = 100, amount = 1000.0, date = previousCycleDate),
                testTxn(id = 101, amount = 2000.0, date = novTimestamp(5)),
            )
        val reimbursements =
            listOf(
                // Reimbursement received in November for an October (out-of-cycle) expense -> must not inflate November unbilled
                testTxn(id = 200, amount = 1500.0, date = novTimestamp(6), accountId = 1, type = TransactionType.INCOME, isExcluded = true, parentReimbursementId = 100),
            )

        val metrics = viewModel.calculateCreditCardMetrics(card, txns, now, reimbursements)!!
        assertEquals(2000.0, metrics.currentCycleSpend, 0.01)
        assertEquals(2000.0, metrics.currentCycleUnbilled, 0.01)
        assertEquals(0.0, metrics.excludedAndRepaidAmount, 0.01)
    }

    @Test
    fun `calculateCreditCardMetrics clamps unbilled and spend to 0_0 when refunds exceed expenses`() {
        val now = novTimestamp(10, 12)
        val card = testCreditCard(limit = 50000.0)
        val txns =
            listOf(
                testTxn(id = 101, amount = 1000.0, date = novTimestamp(5)),
                testTxn(id = 102, amount = 2500.0, date = novTimestamp(6), type = TransactionType.INCOME),
            )

        val metrics = viewModel.calculateCreditCardMetrics(card, txns, now)!!
        assertEquals(0.0, metrics.currentCycleSpend, 0.01)
        assertEquals(0.0, metrics.currentCycleUnbilled, 0.01)
        assertEquals(0.0, metrics.excludedAndRepaidAmount, 0.01)
        assertEquals(50000.0, metrics.availableLimit ?: 0.0, 0.01)
        assertEquals(0.0f, metrics.utilizationPercentage ?: -1f, 0.01f)
    }

    @Test
    fun `creditCardMetrics reacts to reimbursement stream updates via combine`() =
        runTest {
            val card = testCreditCard(id = 10, limit = 50000.0, billingCycleDay = 1)
            val now = System.currentTimeMillis()
            val txnsFlow = MutableStateFlow(listOf(testTxn(id = 101, amount = 3000.0, date = now)))
            val reimbursementsFlow = MutableStateFlow<List<Transaction>>(emptyList())

            `when`(accountRepository.accountsWithBalance).thenReturn(flowOf(listOf(AccountWithBalance(card, -3000.0))))
            `when`(transactionRepository.getTransactionsForAccount(10)).thenReturn(txnsFlow)
            `when`(transactionRepository.getReimbursementsForAccountExpenses(10)).thenReturn(reimbursementsFlow)

            val vm =
                AccountViewModel(
                    accountRepository,
                    transactionRepository,
                    settingsRepository,
                    mergeAccountsUseCase,
                    testDispatcher,
                )

            vm.creditCardMetrics.test {
                var initial = awaitItem()
                if (initial.isEmpty()) initial = awaitItem()
                assertEquals(3000.0, initial[10]?.currentCycleSpend ?: 0.0, 0.01)
                assertEquals(3000.0, initial[10]?.currentCycleUnbilled ?: 0.0, 0.01)

                reimbursementsFlow.value =
                    listOf(
                        testTxn(id = 201, amount = 2000.0, date = now, accountId = 1, type = TransactionType.INCOME, isExcluded = true, parentReimbursementId = 101),
                    )
                val updated = awaitItem()
                assertEquals(3000.0, updated[10]?.currentCycleSpend ?: 0.0, 0.01)
                assertEquals(5000.0, updated[10]?.currentCycleUnbilled ?: 0.0, 0.01)
                assertEquals(2000.0, updated[10]?.excludedAndRepaidAmount ?: 0.0, 0.01)
                assertEquals(45000.0, updated[10]?.availableLimit ?: 0.0, 0.01)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `getCreditCardMetrics reacts to reimbursement stream updates via combine`() =
        runTest {
            val card = testCreditCard(id = 20, limit = 100000.0, billingCycleDay = 1)
            val now = System.currentTimeMillis()
            val txnsFlow = MutableStateFlow(listOf(testTxn(id = 301, amount = 4000.0, date = now, accountId = 20)))
            val reimbursementsFlow = MutableStateFlow<List<Transaction>>(emptyList())

            `when`(accountRepository.getAccountById(20)).thenReturn(flowOf(card))
            `when`(transactionRepository.getTransactionsForAccount(20)).thenReturn(txnsFlow)
            `when`(transactionRepository.getReimbursementsForAccountExpenses(20)).thenReturn(reimbursementsFlow)

            viewModel.getCreditCardMetrics(20).test {
                val initial = awaitItem()!!
                assertEquals(4000.0, initial.currentCycleSpend, 0.01)
                assertEquals(4000.0, initial.currentCycleUnbilled, 0.01)
                assertEquals(96000.0, initial.availableLimit ?: 0.0, 0.01)

                reimbursementsFlow.value =
                    listOf(
                        testTxn(id = 401, amount = 6000.0, date = now, accountId = 2, type = TransactionType.INCOME, isExcluded = true, parentReimbursementId = 301),
                    )
                val updated = awaitItem()!!
                assertEquals(4000.0, updated.currentCycleSpend, 0.01)
                assertEquals(10000.0, updated.currentCycleUnbilled, 0.01)
                assertEquals(6000.0, updated.excludedAndRepaidAmount, 0.01)
                assertEquals(90000.0, updated.availableLimit ?: 0.0, 0.01)
                assertEquals(10.0f, updated.utilizationPercentage ?: 0f, 0.01f)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `calculateCreditCardMetrics ignores PENDING and SKIPPED recurring drafts`() {
        val now = novTimestamp(10, 12)
        val card = testCreditCard(limit = 50000.0)
        val txns =
            listOf(
                testTxn(id = 101, amount = 2500.0, date = novTimestamp(5), status = TransactionStatus.CONFIRMED),
                testTxn(id = 102, amount = 1500.0, date = novTimestamp(6), status = TransactionStatus.PENDING),
                testTxn(id = 103, amount = 900.0, date = novTimestamp(7), status = TransactionStatus.SKIPPED),
            )
        val reimbursements =
            listOf(
                testTxn(
                    id = 201,
                    amount = 400.0,
                    date = novTimestamp(8),
                    accountId = 1,
                    type = TransactionType.INCOME,
                    isExcluded = true,
                    parentReimbursementId = 101,
                    status = TransactionStatus.PENDING,
                ),
            )

        val metrics = viewModel.calculateCreditCardMetrics(card, txns, now, reimbursements)!!
        assertEquals(2500.0, metrics.currentCycleSpend, 0.01)
        assertEquals(2500.0, metrics.currentCycleUnbilled, 0.01)
        assertEquals(47500.0, metrics.availableLimit ?: 0.0, 0.01)
    }

    private fun sampleReorderAccounts(count: Int = 3): List<AccountWithBalance> =
        (1..count).map { idx ->
            AccountWithBalance(
                account = Account(id = idx, name = "Account $idx", type = "Bank", displayOrder = idx - 1),
                balance = idx * 1000.0,
            )
        }

    @Test
    fun `enterReorderMode with initialAccounts deduplicates and clears selection mode`() =
        runTest {
            val items = sampleReorderAccounts(2)
            viewModel.enterSelectionMode(1)

            viewModel.enterReorderMode(initialAccounts = listOf(items[0], items[0], items[1]))

            assertEquals(false, viewModel.isSelectionModeActive.value)
            assertTrue(viewModel.selectedAccountIds.value.isEmpty())
            assertEquals(true, viewModel.isReorderModeActive.value)
            assertEquals(items, viewModel.reorderDraftAccounts.value)
        }

    @Test
    fun `enterReorderMode with fewer than 2 accounts stays inactive and emits message`() =
        runTest {
            viewModel.uiEvent.test {
                viewModel.enterReorderMode(initialAccounts = sampleReorderAccounts(1))

                assertEquals(false, viewModel.isReorderModeActive.value)
                assertTrue(viewModel.reorderDraftAccounts.value.isEmpty())
                assertEquals("Add at least 2 accounts to reorder.", awaitItem())
            }
        }

    @Test
    fun `enterReorderMode without initialAccounts loads from repository and handles empty or error flows`() =
        runTest {
            val items = sampleReorderAccounts(2)
            `when`(accountRepository.accountsWithBalance).thenReturn(flowOf(items))
            val vmWithItems =
                AccountViewModel(accountRepository, transactionRepository, settingsRepository, mergeAccountsUseCase, testDispatcher)
            vmWithItems.enterReorderMode()
            advanceUntilIdle()
            assertEquals(true, vmWithItems.isReorderModeActive.value)
            assertEquals(items, vmWithItems.reorderDraftAccounts.value)

            `when`(accountRepository.accountsWithBalance).thenReturn(kotlinx.coroutines.flow.emptyFlow())
            val vmEmpty =
                AccountViewModel(accountRepository, transactionRepository, settingsRepository, mergeAccountsUseCase, testDispatcher)
            vmEmpty.uiEvent.test {
                vmEmpty.enterReorderMode()
                advanceUntilIdle()
                assertEquals(false, vmEmpty.isReorderModeActive.value)
                assertEquals("Add at least 2 accounts to reorder.", awaitItem())
            }

            var collectCount = 0
            `when`(accountRepository.accountsWithBalance).thenReturn(
                kotlinx.coroutines.flow.flow {
                    if (collectCount++ == 0) emit(emptyList()) else throw RuntimeException("DB fail")
                },
            )
            val vmError =
                AccountViewModel(accountRepository, transactionRepository, settingsRepository, mergeAccountsUseCase, testDispatcher)
            vmError.uiEvent.test {
                vmError.enterReorderMode()
                advanceUntilIdle()
                assertEquals(false, vmError.isReorderModeActive.value)
                assertTrue(vmError.reorderDraftAccounts.value.isEmpty())
                assertEquals("Error loading accounts for reorder: DB fail", awaitItem())
            }
        }

    @Test
    fun `cancelReorderMode and selection modes cancel in-flight enterReorderJob`() =
        runTest {
            val stdDispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
            val items = sampleReorderAccounts(2)
            `when`(accountRepository.accountsWithBalance).thenReturn(flowOf(items))
            val vm = AccountViewModel(accountRepository, transactionRepository, settingsRepository, mergeAccountsUseCase, stdDispatcher)

            vm.enterReorderMode()
            vm.cancelReorderMode()
            advanceUntilIdle()

            assertEquals(false, vm.isReorderModeActive.value)
            assertTrue(vm.reorderDraftAccounts.value.isEmpty())

            vm.enterReorderMode()
            vm.enterSelectionMode(1)
            advanceUntilIdle()
            assertEquals(false, vm.isReorderModeActive.value)
            assertEquals(true, vm.isSelectionModeActive.value)

            vm.enterReorderMode(items)
            vm.enterSelectionModeWithSuggestions(items.map { it.account })
            assertEquals(false, vm.isReorderModeActive.value)
            assertTrue(vm.reorderDraftAccounts.value.isEmpty())
            assertEquals(setOf(1, 2), vm.selectedAccountIds.value)
        }

    @Test
    fun `moveReorderAccount shifts elements and ignores invalid indices`() =
        runTest {
            val items = sampleReorderAccounts(3)
            viewModel.enterReorderMode(items)

            viewModel.moveReorderAccount(0, 2)
            assertEquals(listOf(2, 3, 1), viewModel.reorderDraftAccounts.value.map { it.account.id })

            viewModel.moveReorderAccount(2, 1)
            assertEquals(listOf(2, 1, 3), viewModel.reorderDraftAccounts.value.map { it.account.id })

            // Out-of-bounds and no-op indices are ignored
            viewModel.moveReorderAccount(-1, 1)
            viewModel.moveReorderAccount(0, 5)
            viewModel.moveReorderAccount(1, 1)
            assertEquals(listOf(2, 1, 3), viewModel.reorderDraftAccounts.value.map { it.account.id })
        }

    @Test
    fun `saveReorder persists once with reentrancy guard, handles failure, and ignores inactive state`() =
        runTest {
            // Inactive state is a no-op
            viewModel.saveReorder()
            advanceUntilIdle()
            verify(accountRepository, never()).updateAccountOrders(anyList())

            // Re-entrancy guard & success using StandardTestDispatcher so second tap happens before coroutine runs
            val stdDispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
            val stdVm = AccountViewModel(accountRepository, transactionRepository, settingsRepository, mergeAccountsUseCase, stdDispatcher)
            val items = sampleReorderAccounts(3)
            stdVm.enterReorderMode(items)
            stdVm.moveReorderAccount(2, 0)

            stdVm.saveReorder()
            stdVm.saveReorder() // Second tap while isSavingReorder == true must be ignored
            advanceUntilIdle()

            verify(accountRepository, times(1)).updateAccountOrders(listOf(3, 1, 2))
            assertEquals(false, stdVm.isReorderModeActive.value)
            assertTrue(stdVm.reorderDraftAccounts.value.isEmpty())
            stdVm.uiEvent.test {
                assertEquals("Account order saved.", awaitItem())
            }

            // Failure preserves draft and emits error
            org.mockito.kotlin.whenever(accountRepository.updateAccountOrders(anyList()))
                .thenThrow(RuntimeException("Write error"))
            viewModel.enterReorderMode(items)
            viewModel.uiEvent.test {
                viewModel.saveReorder()
                advanceUntilIdle()
                assertEquals(true, viewModel.isReorderModeActive.value)
                assertEquals(items, viewModel.reorderDraftAccounts.value)
                assertEquals("Error saving account order: Write error", awaitItem())
            }
        }
}
