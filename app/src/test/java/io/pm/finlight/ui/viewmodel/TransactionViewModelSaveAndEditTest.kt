package io.pm.finlight.ui.viewmodel

import android.util.Log
import app.cash.turbine.test
import io.mockk.*
import io.pm.finlight.*
import io.pm.finlight.core.*
import io.pm.finlight.data.db.dao.*
import io.pm.finlight.data.db.entity.*
import io.pm.finlight.utils.SecureLog
import org.robolectric.shadows.ShadowLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.capture
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.wheneverBlocking
import java.lang.RuntimeException
import kotlin.time.Duration.Companion.seconds
import org.mockito.Mockito.`when` as whenever

class TransactionViewModelSaveAndEditTest : TransactionViewModelBaseSetup() {
    @Test
    fun `onSaveTapped with only amount saves directly without category nudge`() =
        runTest {
            // ARRANGE
            val accountId = 1
            var capturedId: Long? = null
            val expectedId = 1L
            whenever(transactionRepository.insertTransactionWithTagsAndImages(any(), any(), any())).thenReturn(expectedId)

            // ACT
            viewModel.onSaveTapped(
                // No description
                description = "",
                amountStr = "100.0",
                accountId = accountId,
                categoryId = null,
                notes = null,
                date = 0L,
                transactionType = "expense",
                imageUris = emptyList(),
            ) { capturedId = it }
            advanceUntilIdle()

            // ASSERT
            assertNull(viewModel.showCategoryNudge.value)
            val transactionCaptor = argumentCaptor<Transaction>()
            verify(transactionRepository).insertTransactionWithTagsAndImages(transactionCaptor.capture(), any(), any())
            assertEquals(100.0, transactionCaptor.firstValue.originalAmount)
            assertEquals(expectedId, capturedId)
        }

    private fun raiseCategoryNudge(
        description: String = "Lunch",
        amountStr: String = "250.0",
        notes: String? = "With friends",
        date: Long = 12345L,
        onSaveComplete: (Long?) -> Unit = {},
    ) {
        viewModel.onSaveTapped(
            description = description,
            amountStr = amountStr,
            accountId = 1,
            categoryId = null,
            notes = notes,
            date = date,
            transactionType = "expense",
            imageUris = emptyList(),
            onSaveComplete = onSaveComplete,
        )
    }

    @Test
    fun `onSaveTapped with description and amount shows category nudge`() =
        runTest {
            // ARRANGE
            var callbackInvoked = false

            // ACT
            raiseCategoryNudge(
                description = "Coffee",
                amountStr = "100.0",
                notes = null,
                date = 0L,
            ) { callbackInvoked = true }
            advanceUntilIdle()

            // ASSERT
            assertNotNull(viewModel.showCategoryNudge.value)
            assertEquals("Coffee", viewModel.showCategoryNudge.value?.description)
            verify(transactionRepository, never()).insertTransactionWithTagsAndImages(any(), any(), any())
            assertFalse(callbackInvoked)
        }

    @Test
    fun `saveWithSelectedCategory saves transaction with correct data from nudge`() =
        runTest {
            // ARRANGE
            val accountId = 1
            var capturedId: Long? = null
            val expectedId = 1L
            val newCategoryId = 5
            val transactionCaptor = argumentCaptor<Transaction>()

            whenever(transactionRepository.insertTransactionWithTagsAndImages(any(), any(), any())).thenReturn(expectedId)

            // First, trigger the nudge
            raiseCategoryNudge()
            advanceUntilIdle()
            assertNotNull(viewModel.showCategoryNudge.value)

            // ACT
            viewModel.saveWithSelectedCategory(newCategoryId) { capturedId = it }
            advanceUntilIdle()

            // ASSERT
            verify(transactionRepository).insertTransactionWithTagsAndImages(transactionCaptor.capture(), any(), any())
            val savedTransaction = transactionCaptor.firstValue
            assertEquals("Lunch", savedTransaction.description)
            assertEquals(250.0, savedTransaction.amount, 0.0)
            assertEquals(accountId, savedTransaction.accountId)
            assertEquals(newCategoryId, savedTransaction.categoryId)
            assertEquals("With friends", savedTransaction.notes)
            assertEquals(12345L, savedTransaction.date)
            assertEquals(250.0, savedTransaction.originalAmount)
            assertEquals(expectedId, capturedId)
            assertNull(viewModel.showCategoryNudge.value) // Nudge should be cleared
        }

    @Test
    fun `cancelCategoryNudge clears the pending save so nothing stale is saved and the same form nudges again`() =
        runTest {
            // ARRANGE: raise the nudge
            raiseCategoryNudge()
            advanceUntilIdle()
            assertNotNull(viewModel.showCategoryNudge.value)

            // ACT & ASSERT: cancel clears nudge synchronously, then subsequent saves/re-taps behave cleanly
            viewModel.cancelCategoryNudge()
            assertNull(viewModel.showCategoryNudge.value)

            viewModel.saveWithSelectedCategory(5) {}
            advanceUntilIdle()
            verify(transactionRepository, never()).insertTransactionWithTagsAndImages(any(), any(), any())

            viewModel.showCategoryNudge.test {
                assertNull(awaitItem())
                raiseCategoryNudge()
                val reEmitted = awaitItem()
                assertNotNull(reEmitted)
                assertEquals("250.0", reEmitted?.amountStr)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `saveManualTransaction applies currency conversion when international travel mode is active`() =
        runTest {
            // ARRANGE
            val travelSettings =
                TravelModeSettings(
                    isEnabled = true,
                    tripType = TripType.INTERNATIONAL,
                    startDate = 0L,
                    endDate = Long.MAX_VALUE,
                    conversionRate = 85.0f,
                    currencyCode = "USD",
                    tripName = "US Trip",
                )
            // Set up the mock to return the active travel settings
            whenever(settingsRepository.getTravelModeSettings()).thenReturn(flowOf(travelSettings))
            val transactionCaptor = argumentCaptor<Transaction>()
            whenever(transactionRepository.insertTransactionWithTagsAndImages(any(), any(), any())).thenReturn(1L)

            // Re-initialize the ViewModel to pick up the new mock behavior
            initializeViewModel()
            // Ensure the StateFlow in the ViewModel has time to collect the value from the repository
            advanceUntilIdle()

            // ACT
            viewModel.onSaveTapped(
                description = "Starbucks",
                // 5 USD
                amountStr = "5.0",
                accountId = 1,
                // Category provided, so no nudge
                categoryId = 1,
                notes = null,
                // Within trip date range
                date = 1000L,
                transactionType = "expense",
                imageUris = emptyList(),
            ) {}
            advanceUntilIdle() // Run the coroutine launched by onSaveTapped

            // ASSERT
            verify(transactionRepository).insertTransactionWithTagsAndImages(transactionCaptor.capture(), any(), any())
            val savedTransaction = transactionCaptor.firstValue
            assertEquals(425.0, savedTransaction.amount, 0.0) // 5.0 * 85.0
            assertEquals(5.0, savedTransaction.originalAmount!!, 0.0)
            assertEquals("USD", savedTransaction.currencyCode)
            assertEquals(85.0, savedTransaction.conversionRate!!, 0.0)
        }

    @Test
    fun `onSaveTapped shows validation error for zero amount`() =
        runTest {
            // ACT
            viewModel.onSaveTapped("Test", "0.0", 1, 1, null, 0L, "expense", emptyList()) {}
            advanceUntilIdle()

            // ASSERT
            viewModel.validationError.test {
                assertEquals("Please enter a valid, positive amount.", awaitItem())
            }
            verify(transactionRepository, never()).insertTransactionWithTagsAndImages(any(), any(), any())
        }

    @Test
    fun `onSaveTapped shows validation error for missing account`() =
        runTest {
            // ACT
            viewModel.onSaveTapped("Test", "100.0", null, 1, null, 0L, "expense", emptyList()) {}
            advanceUntilIdle()

            // ASSERT
            viewModel.validationError.test {
                assertEquals("An account must be selected.", awaitItem())
            }
            verify(transactionRepository, never()).insertTransactionWithTagsAndImages(any(), any(), any())
        }

    @Test
    fun `onSaveTapped shows validation error for amount exceeding limit`() =
        runTest {
            // ACT
            viewModel.onSaveTapped("Test", "2000000000.0", 1, 1, null, 0L, "expense", emptyList()) {}
            advanceUntilIdle()

            // ASSERT
            viewModel.validationError.test {
                assertEquals("Maximum limit of 1 Billion (1,000,000,000) reached.", awaitItem())
            }
            verify(transactionRepository, never()).insertTransactionWithTagsAndImages(any(), any(), any())
        }

    @Test
    fun `markAsReviewed calls repository successfully`() =
        runTest {
            // Arrange
            val transactionId = 1

            // Act
            viewModel.markAsReviewed(transactionId)
            advanceUntilIdle()

            // Assert
            verify(transactionRepository).clearReviewFlag(transactionId)
        }

    @Test
    fun `saveManualTransaction failure updates validationError`() =
        runTest {
            // ARRANGE
            val errorMessage = "An error occurred while saving."
            whenever(transactionRepository.insertTransactionWithTagsAndImages(any(), any(), any()))
                .thenThrow(RuntimeException("Database insertion failed"))
            var onSaveCompleteCalled = false

            // ACT
            viewModel.onSaveTapped(
                description = "Test",
                amountStr = "100.0",
                accountId = 1,
                categoryId = 1,
                notes = null,
                date = 0L,
                transactionType = "expense",
                imageUris = emptyList(),
            ) { onSaveCompleteCalled = true }
            advanceUntilIdle()

            // ASSERT
            viewModel.validationError.test {
                assertEquals(errorMessage, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            assertFalse("onSaveComplete should not be called on failure", onSaveCompleteCalled)
        }

    @Test
    fun `updateDescription failure sends uiEvent`() =
        runTest {
            // ARRANGE
            val errorMessage = "Failed to update description. Please try again."
            whenever(transactionRepository.updateDescription(anyInt(), anyString())).thenThrow(RuntimeException("DB update failed"))
            whenever(transactionRepository.getTransactionById(anyInt())).thenReturn(flowOf(null)) // To simplify the test logic

            // ACT & ASSERT
            viewModel.uiEvent.test {
                viewModel.updateTransactionDescription(1, "New Description")
                advanceUntilIdle()
                assertEquals(errorMessage, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `updateTransactionDescription deletes rule when description matches original`() =
        runTest {
            // Arrange
            val transactionId = 1
            val originalDesc = "Food in Office"
            val transaction =
                Transaction(
                    id = transactionId,
                    description = "Badminton",
                    amount = 100.0,
                    date = 0L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    originalDescription = originalDesc
                )
            whenever(transactionRepository.getTransactionById(transactionId)).thenReturn(flowOf(transaction))

            // Act
            viewModel.updateTransactionDescription(transactionId, "food in OFFICE") // Case-insensitive match
            advanceUntilIdle()

            // Assert
            verify(merchantRenameRuleRepository).deleteByOriginalName(originalDesc)
            verify(transactionRepository).updateDescription(transactionId, "food in OFFICE")
        }

    @Test
    fun `updateTransactionDescription does not delete rule when description differs`() =
        runTest {
            // Arrange
            val transactionId = 1
            val originalDesc = "Food in Office"
            val transaction =
                Transaction(
                    id = transactionId,
                    description = "Badminton",
                    amount = 100.0,
                    date = 0L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                    originalDescription = originalDesc
                )
            whenever(transactionRepository.getTransactionById(transactionId)).thenReturn(flowOf(transaction))

            // Act
            viewModel.updateTransactionDescription(transactionId, "Another Name")
            advanceUntilIdle()

            // Assert
            verify(merchantRenameRuleRepository, never()).deleteByOriginalName(anyString())
            verify(transactionRepository).updateDescription(transactionId, "Another Name")
        }

    @Test
    fun `updateTransactionType calls repository successfully`() =
        runTest {
            // Arrange
            val transactionId = 1
            val newType = TransactionType.INCOME
            // No exception mocked, so the suspend function will just return (simulating success)

            // Act
            viewModel.updateTransactionType(transactionId, newType)
            advanceUntilIdle()

            // Assert
            verify(transactionRepository).updateTransactionType(transactionId, newType)
            // Ensure no error event was sent on success
            viewModel.uiEvent.test {
                expectNoEvents()
            }
        }

    @Test
    fun `updateTransactionType on repository failure sends uiEvent`() =
        runTest {
            // Arrange
            val transactionId = 1
            val newType = TransactionType.INCOME
            val errorMessage = "DB Error"
            whenever(transactionRepository.updateTransactionType(anyInt(), org.mockito.kotlin.any())).thenThrow(RuntimeException(errorMessage))

            // Act & Assert
            viewModel.uiEvent.test {
                viewModel.updateTransactionType(transactionId, newType)
                advanceUntilIdle()
                assertEquals("Failed to update transaction type.", awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `onAddTransactionDescriptionChanged updates suggestion flow and resets manual select on blank`() =
        runTest {
            // Arrange
            val foodCategory = Category(1, "Food & Drinks", "icon", "color")
            whenever(categoryRepository.allCategories).thenReturn(flowOf(listOf(foodCategory)))
            whenever(categoryRepository.getAllCategoriesSnapshot()).thenReturn(listOf(foodCategory))
            initializeViewModel()

            viewModel.suggestedCategory.test(timeout = 5.seconds) { // Increase timeout for debounce
                assertNull("Initial suggestion should be null", awaitItem())

                // Act 1: Type a keyword
                viewModel.onAddTransactionDescriptionChanged("Coffee")
                advanceTimeBy(500) // Wait for debounce

                // Assert 1: Suggestion appears
                assertEquals("Food & Drinks", awaitItem()?.name)

                // Act 2: Manually select a category (simulated)
                viewModel.onUserManuallySelectedCategory()
                advanceUntilIdle()

                // Act 3: Clear description
                viewModel.onAddTransactionDescriptionChanged("")
                advanceTimeBy(500) // Wait for debounce

                // Assert 3: Suggestion becomes null
                assertEquals(null, awaitItem())

                // Act 4: Type keyword again to see if manual select was reset
                viewModel.onAddTransactionDescriptionChanged("Pizza")
                advanceTimeBy(500) // Wait for debounce

                // Assert 4: Suggestion should reappear, proving manual select was reset
                assertEquals("Food & Drinks", awaitItem()?.name)

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `clearAddTransactionState resets all add-transaction states`() =
        runTest {
            // Arrange
            val foodCategory = Category(1, "Food & Drinks", "icon", "color")
            val testTag = Tag(1, "Test")
            whenever(categoryRepository.allCategories).thenReturn(flowOf(listOf(foodCategory)))
            whenever(categoryRepository.getAllCategoriesSnapshot()).thenReturn(listOf(foodCategory))
            initializeViewModel()

            // Set up a dirty state
            viewModel.onAddTransactionDescriptionChanged("Coffee")
            viewModel.onTagSelected(testTag)
            viewModel.onUserManuallySelectedCategory()
            advanceUntilIdle()

            // Pre-condition asserts
            assertEquals(setOf(testTag), viewModel.selectedTags.value)

            // Act
            viewModel.clearAddTransactionState()
            advanceUntilIdle()

            // Assert 1: Check cleared states
            assertTrue("Selected tags should be empty", viewModel.selectedTags.value.isEmpty())

            // Assert 2: Check if description and manual select were reset by testing suggestedCategory
            viewModel.suggestedCategory.test(timeout = 5.seconds) {
                assertNull("Suggestion should be null initially after clear", awaitItem())

                viewModel.onAddTransactionDescriptionChanged("Coffee")
                advanceTimeBy(500)

                assertEquals("Suggestion should appear, proving state was reset", "Food & Drinks", awaitItem()?.name)

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `saveTransactionSplits calls DAOs within transaction`() =
        runTest {
            // Arrange
            val transactionId = 1
            val parentTxn =
                Transaction(
                    id = transactionId,
                    description = "Parent",
                    amount = 100.0,
                    date = 0L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                )
            val category = Category(1, "Food", "icon", "color")
            val splitItems =
                listOf(
                    SplitItem(-1, "60.0", category, "Lunch"),
                    SplitItem(-2, "40.0", null, "Snacks"),
                )
            var onCompleteCalled = false

            whenever(transactionRepository.getTransactionById(transactionId)).thenReturn(flowOf(parentTxn))
            val listCaptor = argumentCaptor<List<SplitTransaction>>()

            // Act
            viewModel.saveTransactionSplits(transactionId, splitItems) { onCompleteCalled = true }
            advanceUntilIdle()

            // Assert
            verify(splitTransactionRepository).saveSplits(eq(transactionId), listCaptor.capture())

            val capturedSplits = listCaptor.firstValue
            assertEquals(2, capturedSplits.size)
            assertEquals(60.0, capturedSplits[0].amount, 0.001)
            assertEquals(1, capturedSplits[0].categoryId)
            assertEquals("Lunch", capturedSplits[0].notes)
            assertEquals(40.0, capturedSplits[1].amount, 0.001)
            assertNull(capturedSplits[1].categoryId)

            assertTrue(onCompleteCalled)
        }

    @Test
    fun `createAccount success case`() =
        runTest {
            // Arrange
            val newAccountName = "New Bank"
            val newAccountType = "Bank"
            val newAccount = Account(1, newAccountName, newAccountType)
            var createdAccount: Account? = null

            whenever(accountRepository.findByName(newAccountName)).thenReturn(null)
            whenever(accountRepository.insert(Account(name = newAccountName, type = newAccountType))).thenReturn(1L)
            whenever(accountRepository.getAccountByIdSync(1)).thenReturn(newAccount)

            // Act
            viewModel.createAccount(newAccountName, newAccountType) { createdAccount = it }
            advanceUntilIdle()

            // Assert
            verify(accountRepository).insert(Account(name = newAccountName, type = newAccountType))
            assertEquals(newAccount, createdAccount)
        }

    @Test
    fun `createAccount with credit card fields inserts account with limit and billing cycle day`() =
        runTest {
            val cardName = "Axis Atlas"
            val cardType = "Credit Card"
            val limit = 300000.0
            val billingDay = 20
            val cardAccount = Account(1, cardName, cardType, creditLimit = limit, billingCycleDay = billingDay)
            var createdAccount: Account? = null

            whenever(accountRepository.findByName(cardName)).thenReturn(null)
            whenever(
                accountRepository.insert(
                    Account(
                        name = cardName,
                        type = cardType,
                        creditLimit = limit,
                        billingCycleDay = billingDay,
                    ),
                ),
            ).thenReturn(1L)
            whenever(accountRepository.getAccountByIdSync(1)).thenReturn(cardAccount)

            viewModel.createAccount(cardName, cardType, limit, billingDay) { createdAccount = it }
            advanceUntilIdle()

            verify(accountRepository).insert(
                Account(
                    name = cardName,
                    type = cardType,
                    creditLimit = limit,
                    billingCycleDay = billingDay,
                ),
            )
            assertEquals(cardAccount, createdAccount)
        }

    @Test
    fun `createAccount when getAccountByIdSync returns null does not invoke callback`() =
        runTest {
            val newAccountName = "New Bank Null"
            val newAccountType = "Bank"
            var callbackInvoked = false

            whenever(accountRepository.findByName(newAccountName)).thenReturn(null)
            whenever(accountRepository.insert(Account(name = newAccountName, type = newAccountType))).thenReturn(1L)
            whenever(accountRepository.getAccountByIdSync(1)).thenReturn(null)

            viewModel.createAccount(newAccountName, newAccountType) { callbackInvoked = true }
            advanceUntilIdle()

            assertFalse(callbackInvoked)
        }

    @Test
    fun `createAccount failure on duplicate name`() =
        runTest {
            // Arrange
            val existingAccountName = "Existing Bank"
            val existingAccount = Account(1, existingAccountName, "Bank")
            var createdAccount: Account? = null

            whenever(accountRepository.findByName(existingAccountName)).thenReturn(existingAccount)

            // Act & Assert
            viewModel.validationError.test {
                assertNull(awaitItem()) // Initial null
                viewModel.createAccount(existingAccountName, "Bank") { createdAccount = it }
                advanceUntilIdle()

                assertEquals("An account named '$existingAccountName' already exists.", awaitItem())
                assertNull(createdAccount)
                verify(accountRepository, never()).insert(any())
                cancelAndIgnoreRemainingEvents()
            }
        }

    private suspend fun stubNewCategory(
        name: String,
        id: Int,
        iconKey: String = "letter_default",
        colorKey: String = "blue_light",
        readBack: Boolean = true,
    ): Category {
        val category = Category(id, name, iconKey, colorKey)
        whenever(categoryRepository.findByName(name)).thenReturn(null)
        whenever(categoryRepository.allCategories).thenReturn(flowOf(emptyList()))
        whenever(categoryRepository.getAllCategoriesSnapshot()).thenReturn(emptyList())
        whenever(categoryRepository.insert(any<Category>())).thenReturn(id.toLong())
        whenever(categoryRepository.getCategoryById(id)).thenReturn(if (readBack) category else null)
        return category
    }

    private fun gateCategoryInsert(id: Long): CompletableDeferred<Unit> {
        val gate = CompletableDeferred<Unit>()
        wheneverBlocking { categoryRepository.insert(any()) } doSuspendableAnswer {
            gate.await()
            id
        }
        return gate
    }

    private fun gateTransactionInsert(id: Long): CompletableDeferred<Unit> {
        val gate = CompletableDeferred<Unit>()
        wheneverBlocking { transactionRepository.insertTransactionWithTagsAndImages(any(), any(), any()) } doSuspendableAnswer {
            gate.await()
            id
        }
        return gate
    }

    private suspend fun assertNoTransactionSavedOrCallback(callbackInvoked: Boolean) {
        verify(transactionRepository, never()).insertTransactionWithTagsAndImages(any(), any(), any())
        assertFalse(callbackInvoked)
    }

    @Test
    fun `createCategory success case`() =
        runTest {
            // Arrange
            val newCategoryName = "New Stuff"
            val newIcon = "icon"
            val newColor = "color"
            val newCategory = stubNewCategory(newCategoryName, 1, newIcon, newColor)
            var createdCategory: Category? = null

            // Act
            viewModel.createCategory(newCategoryName, newIcon, newColor) { createdCategory = it }
            advanceUntilIdle()

            // Assert
            verify(categoryRepository).insert(Category(name = newCategoryName, iconKey = newIcon, colorKey = newColor))
            assertEquals(newCategory, createdCategory)
        }

    @Test
    fun `createCategory failure on duplicate name`() =
        runTest {
            // Arrange
            val existingCategoryName = "Food"
            val existingCategory = Category(1, existingCategoryName, "icon", "color")
            var createdCategory: Category? = null

            whenever(categoryRepository.findByName(existingCategoryName)).thenReturn(existingCategory)

            // Act & Assert
            viewModel.validationError.test {
                assertNull(awaitItem()) // Initial null
                viewModel.createCategory(existingCategoryName, "icon", "color") { createdCategory = it }
                advanceUntilIdle()

                assertEquals("A category named '$existingCategoryName' already exists.", awaitItem())
                assertNull(createdCategory)
                verify(categoryRepository, never()).insert(any())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `createCategoryAndSaveNudge with an existing name in another case ends the nudge without saving`() =
        runTest {
            whenever(categoryRepository.findByName("food")).thenReturn(Category(1, "Food", "icon", "color"))
            raiseCategoryNudge()
            var callbackInvoked = false

            viewModel.createCategoryAndSaveNudge("food", "icon", "color") { callbackInvoked = true }
            advanceUntilIdle()

            assertNull(viewModel.showCategoryNudge.value)
            assertEquals("A category named 'food' already exists.", viewModel.validationError.value)
            verify(categoryRepository, never()).insert(any())
            assertNoTransactionSavedOrCallback(callbackInvoked)
        }

    @Test
    fun `createCategoryAndSaveNudge when the inserted category cannot be read back ends the nudge without saving`() =
        runTest {
            stubNewCategory("Snacks", id = 5, readBack = false)
            raiseCategoryNudge()
            var callbackInvoked = false

            viewModel.createCategoryAndSaveNudge("Snacks", "icon", "color") { callbackInvoked = true }
            advanceUntilIdle()

            assertNull(viewModel.showCategoryNudge.value)
            assertNoTransactionSavedOrCallback(callbackInvoked)
        }

    @Test
    fun `createCategoryAndSaveNudge with a blank name ends the nudge`() =
        runTest {
            raiseCategoryNudge()
            var callbackInvoked = false

            viewModel.createCategoryAndSaveNudge("  ", "icon", "color") { callbackInvoked = true }

            assertNull(viewModel.showCategoryNudge.value)
            verify(categoryRepository, never()).findByName(any())
            verify(categoryRepository, never()).insert(any())
            assertNoTransactionSavedOrCallback(callbackInvoked)
        }

    @Test
    fun `createCategoryAndSaveNudge success saves the pending snapshot with the new category once`() =
        runTest {
            stubNewCategory("Snacks", id = 5)
            whenever(transactionRepository.insertTransactionWithTagsAndImages(any(), any(), any())).thenReturn(42L)
            raiseCategoryNudge(amountStr = "250.0")
            var capturedId: Long? = null

            viewModel.createCategoryAndSaveNudge("Snacks", "category", "gray_light") { capturedId = it }
            advanceUntilIdle()

            val captor = argumentCaptor<Transaction>()
            verify(transactionRepository, times(1)).insertTransactionWithTagsAndImages(captor.capture(), any(), any())
            assertEquals(5, captor.firstValue.categoryId)
            assertEquals(250.0, captor.firstValue.amount, 0.0)
            assertEquals(5, viewModel.addTransactionCategory.value?.id)
            assertEquals(42L, capturedId)
            assertNull(viewModel.showCategoryNudge.value)
        }

    @Test
    fun `createCategoryAndSaveNudge success after the nudge was cleared in flight creates the category without touching the form`() =
        runTest {
            stubNewCategory("Snacks", id = 5)
            val gate = gateCategoryInsert(5L)
            raiseCategoryNudge()
            var callbackInvoked = false

            viewModel.createCategoryAndSaveNudge("Snacks", "category", "gray_light") { callbackInvoked = true }
            viewModel.clearAddTransactionState()
            gate.complete(Unit)
            advanceUntilIdle()

            verify(categoryRepository).insert(any())
            assertNull(viewModel.addTransactionCategory.value)
            assertFalse(viewModel.hasRestoredManualTransactionState())
            assertNull(viewModel.showCategoryNudge.value)
            assertNoTransactionSavedOrCallback(callbackInvoked)
        }

    private fun assertReplacedNudgeSurvivesInFlightCreate(readBack: Boolean) =
        runTest {
            stubNewCategory("Snacks", id = 5, readBack = readBack)
            val gate = gateCategoryInsert(5L)
            raiseCategoryNudge(amountStr = "250.0")
            var callbackInvoked = false

            viewModel.createCategoryAndSaveNudge("Snacks", "category", "gray_light") { callbackInvoked = true }
            raiseCategoryNudge(amountStr = "999.0")
            val nudgeB = viewModel.showCategoryNudge.value
            gate.complete(Unit)
            advanceUntilIdle()

            assertSame(nudgeB, viewModel.showCategoryNudge.value)
            assertNull(viewModel.addTransactionCategory.value)
            assertNoTransactionSavedOrCallback(callbackInvoked)
        }

    @Test
    fun `createCategoryAndSaveNudge success after the nudge was replaced in flight leaves the new nudge untouched`() =
        assertReplacedNudgeSurvivesInFlightCreate(readBack = true)

    @Test
    fun `createCategoryAndSaveNudge failure after the nudge was replaced in flight leaves the new nudge pending`() =
        assertReplacedNudgeSurvivesInFlightCreate(readBack = false)

    @Test
    fun `createCategoryAndSaveNudge does not double-save when saveWithSelectedCategory is already in flight`() =
        runTest {
            stubNewCategory("Snacks", id = 5)
            val categoryGate = gateCategoryInsert(5L)
            val transactionGate = gateTransactionInsert(42L)
            raiseCategoryNudge()
            var createCallbackInvoked = false
            val sheetIds = mutableListOf<Long?>()

            viewModel.createCategoryAndSaveNudge("Snacks", "category", "gray_light") { createCallbackInvoked = true }
            viewModel.saveWithSelectedCategory(20) { sheetIds += it }
            categoryGate.complete(Unit)
            advanceUntilIdle()
            transactionGate.complete(Unit)
            advanceUntilIdle()

            val captor = argumentCaptor<Transaction>()
            verify(transactionRepository, times(1)).insertTransactionWithTagsAndImages(captor.capture(), any(), any())
            assertEquals(20, captor.firstValue.categoryId)
            verify(categoryRepository, times(1)).insert(any())
            assertEquals(listOf<Long?>(42L), sheetIds)
            assertFalse(createCallbackInvoked)
            assertNull(viewModel.addTransactionCategory.value)
            assertNull(viewModel.showCategoryNudge.value)
        }

    @Test
    fun `createCategoryAndSaveNudge with no nudge pending creates the category without touching the form`() =
        runTest {
            stubNewCategory("Snacks", id = 5)
            var callbackInvoked = false

            viewModel.createCategoryAndSaveNudge("Snacks", "category", "gray_light") { callbackInvoked = true }
            advanceUntilIdle()

            verify(categoryRepository).insert(any())
            assertNull(viewModel.addTransactionCategory.value)
            assertFalse(viewModel.hasRestoredManualTransactionState())
            assertNoTransactionSavedOrCallback(callbackInvoked)
        }

    @Test
    fun `createCategoryAndSaveNudge when the save fails ends the nudge and reports the error`() =
        runTest {
            stubNewCategory("Snacks", id = 5)
            whenever(transactionRepository.insertTransactionWithTagsAndImages(any(), any(), any()))
                .thenThrow(RuntimeException("DB error"))
            raiseCategoryNudge()
            var callbackInvoked = false

            viewModel.createCategoryAndSaveNudge("Snacks", "category", "gray_light") { callbackInvoked = true }
            advanceUntilIdle()

            assertNull(viewModel.showCategoryNudge.value)
            assertEquals("An error occurred while saving.", viewModel.validationError.value)
            assertFalse(callbackInvoked)
        }

    @Test
    fun `clearError resets validationError flow`() =
        runTest {
            // Act & Assert
            viewModel.validationError.test {
                assertNull("Initial state should be null", awaitItem())

                // Manually trigger an error to set the state
                viewModel.onSaveTapped("Test", "0.0", 1, 1, null, 0L, "expense", emptyList()) {}
                advanceUntilIdle()

                assertEquals("Error should be set", "Please enter a valid, positive amount.", awaitItem())

                // Act: Call clearError
                viewModel.clearError()

                assertNull("Error should be cleared to null", awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    // --- NEW TEST ---

    @Test
    fun `onQuickFillSelected populates state correctly`() =
        runTest {
            // Arrange - Setup specific mocks for this test
            whenever(accountRepository.allAccounts).thenReturn(
                flowOf(
                    listOf(
                        Account(id = 1, name = "Cash", type = "Cash"),
                        Account(id = 2, name = "Bank", type = "Bank"),
                    ),
                ),
            )
            whenever(categoryRepository.allCategories).thenReturn(
                flowOf(
                    listOf(
                        Category(id = 10, name = "Food", iconKey = "food", colorKey = "green"),
                        Category(id = 11, name = "Transport", iconKey = "car", colorKey = "blue"),
                    ),
                ),
            )
            whenever(categoryRepository.getAllCategoriesSnapshot()).thenReturn(
                listOf(
                    Category(id = 10, name = "Food", iconKey = "food", colorKey = "green"),
                    Category(id = 11, name = "Transport", iconKey = "car", colorKey = "blue"),
                ),
            )
            whenever(categoryRepository.getCategoryById(10)).thenReturn(
                Category(id = 10, name = "Food", iconKey = "food", colorKey = "green"),
            )

            whenever(accountRepository.getAccountByIdSync(1)).thenReturn(Account(id = 1, name = "Cash", type = "Cash"))

            // Re-initialize ViewModel to pick up the new flows
            initializeViewModel()

            // Ensure values are propagated
            advanceUntilIdle()

            val mockTransaction =
                Transaction(
                    id = 100,
                    description = "Quick Lunch",
                    // Has decimals
                    amount = 120.50,
                    date = System.currentTimeMillis(),
                    // "Cash"
                    accountId = 1,
                    // "Food"
                    categoryId = 10,
                    source = "Manual Entry",
                    transactionType = TransactionType.EXPENSE,
                    notes = null,
                )
            val mockDetails =
                TransactionDetails(
                    transaction = mockTransaction,
                    images = emptyList(),
                    accountName = "Cash",
                    categoryName = "Food",
                    categoryIconKey = "food",
                    categoryColorKey = "green",
                    tagNames = null,
                )

            // Mock getting tags for this transaction (e.g., return empty list)
            whenever(transactionRepository.getTagsForTransactionSimple(100)).thenReturn(emptyList())

            // Act
            viewModel.onQuickFillSelected(mockDetails)

            // Advance time to allow coroutines launched within the VM to complete
            testScheduler.advanceUntilIdle()

            // Assert
            assertEquals("Description should match", "Quick Lunch", viewModel.addTransactionDescription.value)
            assertEquals("Amount should be formatted to 2 decimals", "120.50", viewModel.addTransactionAmount.value)
            assertEquals("Category ID should match", 10, viewModel.addTransactionCategory.value?.id)
            assertEquals("Category Name should match", "Food", viewModel.addTransactionCategory.value?.name)
            assertEquals("Account ID should match", 1, viewModel.addTransactionAccount.value?.id)
            assertEquals("Account Name should match", "Cash", viewModel.addTransactionAccount.value?.name)
        }

    @Test
    fun `createAccount validation fails for blank name or type`() =
        runTest {
            // Act
            viewModel.createAccount("", "Bank") { fail("Should not be called") }
            viewModel.createAccount("Name", "") { fail("Should not be called") }
            advanceUntilIdle()

            // Assert
            verify(accountRepository, never()).insert(any())
        }

    @Test
    fun `createAccount fails for existing account name`() =
        runTest {
            // Arrange
            whenever(accountRepository.findByName("Savings")).thenReturn(Account(1, "Savings", "Bank"))

            // Act
            viewModel.createAccount("Savings", "Bank") { fail("Should not be called") }
            advanceUntilIdle()

            // Assert
            viewModel.validationError.test {
                assertEquals("An account named 'Savings' already exists.", awaitItem())
            }
        }

    @Test
    fun `createCategory validation fails for blank name`() =
        runTest {
            // Act
            viewModel.createCategory("", "icon", "color") { fail("Should not be called") }
            advanceUntilIdle()

            // Assert
            verify(categoryRepository, never()).insert(any())
        }

    @Test
    fun `onAddTransactionAmountChanged updates addTransactionAmount state`() =
        runTest {
            // Act & Assert
            viewModel.addTransactionAmount.test {
                assertEquals("", awaitItem()) // initial

                viewModel.onAddTransactionAmountChanged("250.75")
                assertEquals("250.75", awaitItem())

                viewModel.onAddTransactionAmountChanged("")
                assertEquals("", awaitItem())

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `onAddTransactionCategoryChanged with null category does NOT set userManuallySelected`() =
        runTest {
            // Arrange: set manual flag to false explicitly, then call with null
            viewModel.onAddTransactionCategoryChanged(null)
            advanceUntilIdle()

            // Assert: category is null, manual flag remains false (so suggestedCategory still works)
            assertNull(viewModel.addTransactionCategory.value)

            // Verify the auto-suggest still works (manual flag not set to true)
            val foodCategory = Category(1, "Food & Drinks", "icon", "color")
            whenever(categoryRepository.allCategories).thenReturn(flowOf(listOf(foodCategory)))
            whenever(categoryRepository.getAllCategoriesSnapshot()).thenReturn(listOf(foodCategory))
            initializeViewModel()

            viewModel.suggestedCategory.test(timeout = 5.seconds) {
                assertNull(awaitItem())
                viewModel.onAddTransactionDescriptionChanged("Coffee")
                advanceTimeBy(500)
                assertEquals("Food & Drinks", awaitItem()?.name)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `onAddTransactionCategoryChanged with non-null category sets userManuallySelected to true`() =
        runTest {
            // Arrange
            val foodCategory = Category(1, "Food & Drinks", "food_icon", "green")
            whenever(categoryRepository.allCategories).thenReturn(flowOf(listOf(foodCategory)))
            whenever(categoryRepository.getAllCategoriesSnapshot()).thenReturn(listOf(foodCategory))
            initializeViewModel()

            // Act: set a category
            viewModel.onAddTransactionCategoryChanged(foodCategory)
            advanceUntilIdle()

            // Assert category is set
            assertEquals(foodCategory, viewModel.addTransactionCategory.value)

            // Assert manual flag is true by verifying suggestions stop
            viewModel.suggestedCategory.test(timeout = 5.seconds) {
                assertNull(awaitItem())
                viewModel.onAddTransactionDescriptionChanged("Pizza")
                advanceTimeBy(500)
                // Should remain null because manual flag is true.
                // StateFlow does not emit duplicate nulls, so expect no events.
                expectNoEvents()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `onAddTransactionAccountChanged updates addTransactionAccount state`() =
        runTest {
            // Arrange
            val account = Account(id = 5, name = "Savings", type = "Bank")

            // Act & Assert
            viewModel.addTransactionAccount.test {
                assertNull(awaitItem()) // initial

                viewModel.onAddTransactionAccountChanged(account)
                assertEquals(account, awaitItem())

                viewModel.onAddTransactionAccountChanged(null)
                assertNull(awaitItem())

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `onQuickFillSelected formats integer amount without decimals`() =
        runTest {
            // Arrange
            whenever(accountRepository.allAccounts).thenReturn(
                flowOf(
                    listOf(
                        Account(id = 1, name = "Cash", type = "Cash"),
                    ),
                ),
            )
            whenever(categoryRepository.allCategories).thenReturn(
                flowOf(
                    listOf(
                        Category(id = 10, name = "Food", iconKey = "food", colorKey = "green"),
                    ),
                ),
            )
            whenever(categoryRepository.getAllCategoriesSnapshot()).thenReturn(
                listOf(
                    Category(id = 10, name = "Food", iconKey = "food", colorKey = "green"),
                ),
            )
            whenever(categoryRepository.getCategoryById(10)).thenReturn(
                Category(id = 10, name = "Food", iconKey = "food", colorKey = "green"),
            )
            initializeViewModel()

            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.allAccounts.collect { }
            }
            advanceUntilIdle()

            // Transaction with a whole number amount (e.g. 100.0)
            val mockTransaction =
                Transaction(
                    id = 200,
                    description = "ATM Withdrawal",
                    // Integer amount
                    amount = 500.0,
                    date = System.currentTimeMillis(),
                    accountId = 1,
                    categoryId = 10,
                    source = "Manual Entry",
                    transactionType = TransactionType.EXPENSE,
                    notes = null,
                )
            val mockDetails =
                TransactionDetails(
                    transaction = mockTransaction,
                    images = emptyList(),
                    accountName = "Cash",
                    categoryName = "Food",
                    categoryIconKey = "food",
                    categoryColorKey = "green",
                    tagNames = null,
                )
            whenever(transactionRepository.getTagsForTransactionSimple(200)).thenReturn(emptyList())

            // Act
            viewModel.onQuickFillSelected(mockDetails)
            testScheduler.advanceUntilIdle()

            // Assert: integer amount should be formatted without decimals
            assertEquals("500", viewModel.addTransactionAmount.value)
            assertEquals("ATM Withdrawal", viewModel.addTransactionDescription.value)
        }

    @Test
    fun `clearAddTransactionState resets account to null when not matching default`() =
        runTest {
            // Arrange: set a non-default account
            val nonDefaultAccount = Account(id = 99, name = "Non-default", type = "Bank")
            viewModel.onAddTransactionAccountChanged(nonDefaultAccount)
            advanceUntilIdle()
            assertEquals(nonDefaultAccount, viewModel.addTransactionAccount.value)

            // Act
            viewModel.clearAddTransactionState()
            advanceUntilIdle()

            // Assert: account is cleared to null (since it doesn't match defaultAccount which is null)
            assertNull(viewModel.addTransactionAccount.value)
        }

    @Test
    fun `clearAddTransactionState does not reset account when it equals default account`() =
        runTest {
            // Arrange: simulate a default account being loaded by mocking accountDao
            val defaultAccount = Account(id = 1, name = "Cash Spends", type = "Cash")
            whenever(accountRepository.findByName("Cash Spends")).thenReturn(defaultAccount)
            initializeViewModel()
            advanceUntilIdle()

            // Set the account to the same as default
            viewModel.onAddTransactionAccountChanged(defaultAccount)
            advanceUntilIdle()

            // Act
            viewModel.clearAddTransactionState()
            advanceUntilIdle()

            // Assert: account is NOT cleared because it matches the default (the if-branch is false)
            // The _addTransactionAccount should NOT be set to null
            assertEquals(defaultAccount, viewModel.addTransactionAccount.value)
        }

    // --- findTransactionDetailsById Repository Passthrough Tests ---

    @Test
    fun `findTransactionDetailsById returns raw description when not renamed in repository`() =
        runTest {
            // Arrange
            val transaction =
                Transaction(
                    id = 1,
                    description = "Gateway",
                    originalDescription = "Gateway",
                    amount = 1.0,
                    date = 0L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                )
            val details = TransactionDetails(transaction, emptyList(), "Account", "Category", "icon", "color", null)
            whenever(transactionRepository.getTransactionDetailsById(1)).thenReturn(flowOf(details))

            initializeViewModel()
            advanceUntilIdle()

            // Act & Assert
            viewModel.findTransactionDetailsById(1).test {
                val result = awaitItem()
                assertNotNull(result)
                assertEquals("Gateway", result!!.transaction.description)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `findTransactionDetailsById returns raw description from repository directly`() =
        runTest {
            // Arrange
            val transaction =
                Transaction(
                    id = 1,
                    description = "Gateway",
                    originalDescription = "Gateway",
                    amount = 1.0,
                    date = 0L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                )
            val details = TransactionDetails(transaction, emptyList(), "Account", "Category", "icon", "color", null)
            whenever(transactionRepository.getTransactionDetailsById(1)).thenReturn(flowOf(details))

            initializeViewModel()
            advanceUntilIdle()

            // Act & Assert
            viewModel.findTransactionDetailsById(1).test {
                val result = awaitItem()
                assertEquals("Gateway", result?.transaction?.description)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `findTransactionDetailsById returns alias description when stored in repository`() =
        runTest {
            // Arrange
            // Description is already the alias, meaning it was applied by SmsParser
            val transaction =
                Transaction(
                    id = 1,
                    description = "Water Charges",
                    originalDescription = "Gateway",
                    amount = 1.0,
                    date = 0L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                )
            val details = TransactionDetails(transaction, emptyList(), "Account", "Category", "icon", "color", null)
            whenever(transactionRepository.getTransactionDetailsById(1)).thenReturn(flowOf(details))

            initializeViewModel()
            advanceUntilIdle()

            // Act & Assert
            viewModel.findTransactionDetailsById(1).test {
                val result = awaitItem()
                assertEquals("Water Charges", result?.transaction?.description)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `findTransactionDetailsById preserves custom description from repository`() =
        runTest {
            // Arrange
            // Description is DIFFERENT from original ("Gateway") AND alias ("Water Charges")
            val transaction =
                Transaction(
                    id = 1,
                    description = "Gas Bill",
                    originalDescription = "Gateway",
                    amount = 1.0,
                    date = 0L,
                    accountId = 1,
                    categoryId = 1,
                    notes = null,
                )
            val details = TransactionDetails(transaction, emptyList(), "Account", "Category", "icon", "color", null)
            whenever(transactionRepository.getTransactionDetailsById(1)).thenReturn(flowOf(details))

            initializeViewModel()
            advanceUntilIdle()

            // Act & Assert
            viewModel.findTransactionDetailsById(1).test {
                val result = awaitItem()
                assertEquals("Gas Bill", result?.transaction?.description)
                cancelAndIgnoreRemainingEvents()
            }
        }

    // =========================================================================
    // --- NEW TESTS: Silent Rule Persistence (Bug Fix 1) ---
    // Covers the onAttemptToLeaveScreen else-branch that was previously a no-op.
    // =========================================================================

    /**
     * Helper to set up a transaction whose description has been changed and has no
     * similar transactions in the database, so the "else" branch in
     * onAttemptToLeaveScreen is exercised.
     */

    @Test
    fun `createCategory with default icon and color keys applies normalization`() =
        runTest {
            // Arrange
            // When iconKey == "category" it is normalized to "letter_default"
            // When colorKey == "gray_light" it is replaced by getNextAvailableColor()
            val newCategoryName = "Hobbies"
            val defaultIconKey = "category"
            val defaultColorKey = "gray_light"
            val resolvedIconKey = "letter_default" // expected after normalization
            // CategoryIconHelper.getNextAvailableColor([]) returns the first color
            // We only need to verify insert was called with the resolved icon key.
            val createdCategory = stubNewCategory(newCategoryName, 1, resolvedIconKey, "blue_light")
            var callbackResult: Category? = null

            // Act
            viewModel.createCategory(newCategoryName, defaultIconKey, defaultColorKey) { callbackResult = it }
            advanceUntilIdle()

            // Assert — icon key must have been normalized from "category" to "letter_default"
            val captor = argumentCaptor<Category>()
            verify(categoryRepository).insert(captor.capture())
            assertEquals(resolvedIconKey, captor.firstValue.iconKey)
            // color key must have been replaced (anything other than "gray_light")
            assertTrue("Color should have been resolved", captor.firstValue.colorKey != defaultColorKey)
            assertEquals(createdCategory, callbackResult)
        }

    @Test
    fun `onSaveTapped with TransactionType enum saves directly with correct enum value`() =
        runTest {
            val accountId = 1
            var capturedId: Long? = null
            whenever(transactionRepository.insertTransactionWithTagsAndImages(any(), any(), any())).thenReturn(99L)

            viewModel.onSaveTapped(
                description = "",
                amountStr = "250.0",
                accountId = accountId,
                categoryId = null,
                notes = "Test notes",
                date = 0L,
                transactionType = TransactionType.INCOME,
                imageUris = emptyList(),
            ) { capturedId = it }
            advanceUntilIdle()

            val transactionCaptor = argumentCaptor<Transaction>()
            verify(transactionRepository).insertTransactionWithTagsAndImages(transactionCaptor.capture(), any(), any())
            assertEquals(TransactionType.INCOME, transactionCaptor.firstValue.transactionType)
            assertEquals(250.0, transactionCaptor.firstValue.amount, 0.0)
            assertEquals(99L, capturedId)
        }

    @Test
    fun `approveSmsTransaction converts PotentialTransaction string type to TransactionType enum`() =
        runTest {
            val potential =
                PotentialTransaction(
                    sourceSmsId = 123L,
                    smsSender = "BANK",
                    amount = 500.0,
                    transactionType = "income",
                    merchantName = "Salary",
                    originalMessage = "Received 500",
                    date = 1000L,
                    potentialAccount = PotentialAccount("HDFC", "Bank"),
                )

            val existingAccount = Account(1, "HDFC", "Bank")
            whenever(accountRepository.findByName("HDFC")).thenReturn(existingAccount)
            whenever(accountRepository.allAccounts).thenReturn(flowOf(listOf(existingAccount)))
            whenever(transactionRepository.insertTransactionWithTags(any(), any())).thenReturn(10L)

            val success =
                viewModel.approveSmsTransaction(
                    potentialTxn = potential,
                    description = "Salary",
                    categoryId = 1,
                    notes = "Approved",
                    tags = emptySet(),
                    isForeign = false,
                )
            advanceUntilIdle()

            assertTrue(success)
            val transactionCaptor = argumentCaptor<Transaction>()
            verify(transactionRepository).insertTransactionWithTags(transactionCaptor.capture(), any())
            assertEquals(TransactionType.INCOME, transactionCaptor.firstValue.transactionType)
            assertEquals("Salary", transactionCaptor.firstValue.description)
        }

    // --- SavedStateHandle Form State Restoration Tests ---

    @Test
    fun `manualDescription and manualAmount survive simulated process death via SavedStateHandle`() =
        runTest {
            // Arrange
            viewModel.onAddTransactionDescriptionChanged("Target Grocery")
            viewModel.onAddTransactionAmountChanged("125.50")
            advanceUntilIdle()

            assertEquals("Target Grocery", viewModel.addTransactionDescription.value)
            assertEquals("125.50", viewModel.addTransactionAmount.value)
            assertEquals("Target Grocery", savedStateHandle.get<String>(TransactionViewModel.KEY_MANUAL_DESCRIPTION))
            assertEquals("125.50", savedStateHandle.get<String>(TransactionViewModel.KEY_MANUAL_AMOUNT))

            // Act: Recreate ViewModel with the same savedStateHandle (simulating process death)
            initializeViewModel()
            advanceUntilIdle()

            // Assert: State is restored from SavedStateHandle
            assertEquals("Target Grocery", viewModel.addTransactionDescription.value)
            assertEquals("125.50", viewModel.addTransactionAmount.value)
        }

    @Test
    fun `manual category and account survive simulated process death via SavedStateHandle`() =
        runTest {
            val customCategory = Category(id = 55, name = "Groceries", iconKey = "cart", colorKey = "green")
            val customAccount = Account(id = 88, name = "Chase Checking", type = "Bank")
            whenever(categoryRepository.getCategoryById(55)).thenReturn(customCategory)
            whenever(accountRepository.getAccountByIdSync(88)).thenReturn(customAccount)

            viewModel.onAddTransactionCategoryChanged(customCategory)
            viewModel.onAddTransactionAccountChanged(customAccount)
            advanceUntilIdle()

            assertEquals(customCategory, viewModel.addTransactionCategory.value)
            assertEquals(customAccount, viewModel.addTransactionAccount.value)
            assertEquals(55, savedStateHandle.get<Int>(TransactionViewModel.KEY_MANUAL_CATEGORY_ID))
            assertEquals(88, savedStateHandle.get<Int>(TransactionViewModel.KEY_MANUAL_ACCOUNT_ID))

            // Act: Recreate ViewModel with the same savedStateHandle
            initializeViewModel()
            advanceUntilIdle()

            // Assert: Category and account are restored from SavedStateHandle
            assertEquals(customCategory, viewModel.addTransactionCategory.value)
            assertEquals(customAccount, viewModel.addTransactionAccount.value)
        }

    @Test
    fun `onQuickFillSelected updates SavedStateHandle and survives simulated process death`() =
        runTest {
            // Arrange
            val account = Account(id = 1, name = "Cash", type = "Cash")
            val category = Category(id = 2, name = "Food", iconKey = "food", colorKey = "green")
            whenever(accountRepository.getAccountByIdSync(1)).thenReturn(account)
            whenever(categoryRepository.getCategoryById(2)).thenReturn(category)

            val mockDetails =
                TransactionDetails(
                    transaction =
                        Transaction(
                            id = 301,
                            amount = 85.75,
                            date = 1000L,
                            description = "Coffee Shop",
                            accountId = 1,
                            categoryId = 2,
                            notes = null,
                        ),
                    images = emptyList(),
                    accountName = "Cash",
                    categoryName = "Food",
                    categoryIconKey = "food",
                    categoryColorKey = "green",
                    tagNames = null,
                )
            whenever(transactionRepository.getTagsForTransactionSimple(301)).thenReturn(emptyList())

            // Act
            viewModel.onQuickFillSelected(mockDetails)
            advanceUntilIdle()

            assertEquals("Coffee Shop", viewModel.addTransactionDescription.value)
            assertEquals("85.75", viewModel.addTransactionAmount.value)
            assertEquals(category, viewModel.addTransactionCategory.value)
            assertEquals(account, viewModel.addTransactionAccount.value)
            assertEquals("Coffee Shop", savedStateHandle.get<String>(TransactionViewModel.KEY_MANUAL_DESCRIPTION))
            assertEquals("85.75", savedStateHandle.get<String>(TransactionViewModel.KEY_MANUAL_AMOUNT))
            assertEquals(2, savedStateHandle.get<Int>(TransactionViewModel.KEY_MANUAL_CATEGORY_ID))
            assertEquals(1, savedStateHandle.get<Int>(TransactionViewModel.KEY_MANUAL_ACCOUNT_ID))

            // Simulate process recreation
            initializeViewModel()
            advanceUntilIdle()

            assertEquals("Coffee Shop", viewModel.addTransactionDescription.value)
            assertEquals("85.75", viewModel.addTransactionAmount.value)
            assertEquals(category, viewModel.addTransactionCategory.value)
            assertEquals(account, viewModel.addTransactionAccount.value)
        }

    @Test
    fun `clearAddTransactionState clears entries from SavedStateHandle preventing stale restoration`() =
        runTest {
            // Arrange
            val customCategory = Category(id = 55, name = "Groceries", iconKey = "cart", colorKey = "green")
            val customAccount = Account(id = 88, name = "Chase Checking", type = "Bank")
            viewModel.onAddTransactionDescriptionChanged("Transient Draft")
            viewModel.onAddTransactionAmountChanged("42.00")
            viewModel.onAddTransactionCategoryChanged(customCategory)
            viewModel.onAddTransactionAccountChanged(customAccount)
            advanceUntilIdle()

            // Act
            viewModel.clearAddTransactionState()
            advanceUntilIdle()

            // Assert: values are cleared from viewModel and removed from savedStateHandle
            assertEquals("", viewModel.addTransactionDescription.value)
            assertEquals("", viewModel.addTransactionAmount.value)
            assertNull(viewModel.addTransactionCategory.value)
            assertNull(savedStateHandle.get<String>(TransactionViewModel.KEY_MANUAL_DESCRIPTION))
            assertNull(savedStateHandle.get<String>(TransactionViewModel.KEY_MANUAL_AMOUNT))
            assertNull(savedStateHandle.get<Int>(TransactionViewModel.KEY_MANUAL_CATEGORY_ID))
            assertNull(savedStateHandle.get<Int>(TransactionViewModel.KEY_MANUAL_ACCOUNT_ID))

            // Recreate ViewModel with the cleared savedStateHandle
            initializeViewModel()
            advanceUntilIdle()

            assertEquals("", viewModel.addTransactionDescription.value)
            assertEquals("", viewModel.addTransactionAmount.value)
            assertNull(viewModel.addTransactionCategory.value)
        }

    @Test
    fun `hasRestoredManualTransactionState reflects presence of keys in SavedStateHandle`() =
        runTest {
            assertFalse(viewModel.hasRestoredManualTransactionState())

            viewModel.onAddTransactionDescriptionChanged("Draft Merchant")
            advanceUntilIdle()
            assertTrue(viewModel.hasRestoredManualTransactionState())

            viewModel.clearAddTransactionState()
            advanceUntilIdle()
            assertFalse(viewModel.hasRestoredManualTransactionState())

            viewModel.onAddTransactionAmountChanged("99.99")
            advanceUntilIdle()
            assertTrue(viewModel.hasRestoredManualTransactionState())

            viewModel.clearAddTransactionState()
            advanceUntilIdle()
            assertFalse(viewModel.hasRestoredManualTransactionState())

            viewModel.onAddTransactionCategoryChanged(Category(id = 12, name = "Fuel", iconKey = "fuel", colorKey = "blue"))
            advanceUntilIdle()
            assertTrue(viewModel.hasRestoredManualTransactionState())

            viewModel.clearAddTransactionState()
            advanceUntilIdle()
            assertFalse(viewModel.hasRestoredManualTransactionState())

            viewModel.onAddTransactionAccountChanged(Account(id = 34, name = "Wallet", type = "Cash"))
            advanceUntilIdle()
            assertTrue(viewModel.hasRestoredManualTransactionState())
        }

    @Test
    fun `approveSmsTransaction and deleteTransactionImage omit amounts and image paths and gate debug logs`() =
        runTest {
            try {
                SecureLog.isDebugProvider = { true }
                ShadowLog.clear()

                val invalidTxn =
                    PotentialTransaction(
                        sourceSmsId = 10L,
                        smsSender = "BANK",
                        amount = -123.45,
                        transactionType = "expense",
                        merchantName = "Test",
                        originalMessage = "msg",
                    )
                assertFalse(
                    viewModel.approveSmsTransaction(
                        potentialTxn = invalidTxn,
                        description = "Test",
                        categoryId = null,
                        notes = null,
                        tags = emptySet(),
                        isForeign = false,
                    ),
                )

                val validTxn = invalidTxn.copy(amount = 250.0)
                assertFalse(
                    viewModel.approveSmsTransaction(
                        potentialTxn = validTxn,
                        description = "Test",
                        categoryId = null,
                        notes = null,
                        tags = emptySet(),
                        isForeign = true,
                    ),
                )

                whenever(accountRepository.findOrCreateByName(anyString(), anyString())).thenThrow(RuntimeException("Acct fail"))
                assertFalse(
                    viewModel.approveSmsTransaction(
                        potentialTxn = validTxn,
                        description = "Test",
                        categoryId = null,
                        notes = null,
                        tags = emptySet(),
                        isForeign = false,
                    ),
                )

                whenever(transactionRepository.clearReviewFlag(77)).thenThrow(RuntimeException("Review fail"))
                viewModel.markAsReviewed(77)

                val noSmsTxn = Transaction(id = 405, description = "NoSms", amount = 10.0, date = 1L, accountId = 1, categoryId = null, notes = null, sourceSmsId = null)
                val missingSmsTxn = noSmsTxn.copy(id = 406, sourceSmsId = 999L)
                whenever(transactionRepository.getTransactionById(405)).thenReturn(flowOf(noSmsTxn))
                whenever(transactionRepository.getTransactionById(406)).thenReturn(flowOf(missingSmsTxn))
                whenever(smsRepository.getSmsDetailsById(999L)).thenReturn(null)
                viewModel.reparseTransactionFromSms(405)
                viewModel.reparseTransactionFromSms(406)

                viewModel.deleteTransactionImage(
                    TransactionImage(
                        id = 7,
                        transactionId = 1,
                        imageUri = "/data/user/0/io.pm.finlight/files/secret_receipt.jpg",
                    ),
                )
                advanceUntilIdle()

                val vmLogs = ShadowLog.getLogsForTag("TransactionViewModel")
                assertTrue(vmLogs.isNotEmpty())
                assertFalse(vmLogs.any { it.msg.contains("-123.45") || it.msg.contains("250.0") || it.msg.contains("secret_receipt.jpg") })

                ShadowLog.clear()
                SecureLog.isDebugProvider = { false }
                whenever(transactionRepository.getTransactionById(404)).thenReturn(flowOf(null))
                viewModel.reparseTransactionFromSms(404)
                advanceUntilIdle()
                assertTrue(ShadowLog.getLogsForTag("ReparseSms").none { it.type == Log.DEBUG })
            } finally {
                SecureLog.isDebugProvider = { BuildConfig.DEBUG }
                ShadowLog.clear()
            }
        }
}
