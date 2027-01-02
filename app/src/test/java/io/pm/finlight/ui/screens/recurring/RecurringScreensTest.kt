package io.pm.finlight.ui.screens.recurring

import android.os.Build
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.pm.finlight.RecurringPattern
import io.pm.finlight.RecurringTransaction
import io.pm.finlight.RecurringTransactionViewModel
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionStatus
import io.pm.finlight.TransactionType
import io.pm.finlight.ui.MASKED_CURRENCY
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.setThemedContent
import io.pm.finlight.ui.viewmodel.PendingTransactionsViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class RecurringScreensTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val navController = mockk<NavController>(relaxed = true)
    private val recurringViewModel = mockk<RecurringTransactionViewModel>(relaxed = true)
    private val pendingViewModel = mockk<PendingTransactionsViewModel>(relaxed = true)

    private fun renderRecurringScreen(
        rules: List<RecurringTransaction>,
        isPrivacyModeEnabled: Boolean = false,
    ) {
        every { recurringViewModel.allRecurringTransactions } returns MutableStateFlow(rules)
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            RecurringTransactionScreen(navController = navController, viewModel = recurringViewModel)
        }
    }

    private fun renderUpcomingPayments(isPrivacyModeEnabled: Boolean = false) {
        val pendingTxn =
            Transaction(
                id = 1,
                description = "Netflix Subscription",
                amount = 499.0,
                date = System.currentTimeMillis(),
                accountId = 1,
                categoryId = 1,
                notes = null,
                status = TransactionStatus.PENDING,
            )
        every { pendingViewModel.pendingTransactions } returns MutableStateFlow(listOf(pendingTxn))
        every { pendingViewModel.uiEvent } returns MutableSharedFlow()
        every { recurringViewModel.allRecurringTransactions } returns MutableStateFlow(emptyList())
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            UpcomingPaymentsCard(
                navController = navController,
                pendingViewModel = pendingViewModel,
                recurringViewModel = recurringViewModel,
            )
        }
    }

    private fun renderSuggestions(isPrivacyModeEnabled: Boolean = false) {
        val pattern =
            RecurringPattern(
                smsSignature = "SIG_1",
                description = "Gym Membership",
                amount = 2500.0,
                transactionType = TransactionType.EXPENSE,
                accountId = 1,
                categoryId = 1,
                occurrences = 4,
                firstSeen = System.currentTimeMillis(),
                lastSeen = System.currentTimeMillis(),
                isDismissed = false,
            )
        every { recurringViewModel.patternSuggestions } returns MutableStateFlow(listOf(pattern))
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            RecurringSuggestionsCard(navController = navController, recurringViewModel = recurringViewModel)
        }
    }

    private fun sampleRule() =
        RecurringTransaction(
            id = 7,
            description = "Rent",
            amount = 18500.0,
            transactionType = TransactionType.EXPENSE,
            recurrenceInterval = "Monthly",
            startDate = System.currentTimeMillis(),
            accountId = 1,
            categoryId = 1,
        )

    @Test
    fun recurringTransactionScreen_rendersEmptyStateWhenNoRules() {
        renderRecurringScreen(rules = emptyList())

        composeTestRule.onNodeWithText("No recurring transactions set up. Tap the '+' to add one.").assertExists()
    }

    @Test
    fun recurringTransactionScreen_privacyModeDisabled_rendersRuleAmount() {
        renderRecurringScreen(rules = listOf(sampleRule()))

        composeTestRule.onNodeWithText("Rent").assertExists()
        composeTestRule.onNodeWithText("₹18,500.00").assertExists()
    }

    @Test
    fun recurringTransactionScreen_privacyModeEnabled_masksRuleAmount() {
        renderRecurringScreen(rules = listOf(sampleRule()), isPrivacyModeEnabled = true)

        composeTestRule.onNodeWithText("Rent").assertExists()
        composeTestRule.assertTextsAbsent("18,500.00")
        composeTestRule.onNodeWithText(MASKED_CURRENCY).assertExists()
    }

    @Test
    fun upcomingPaymentsCard_rendersPendingTransactions() {
        renderUpcomingPayments()

        composeTestRule.onNodeWithText("Upcoming Payments").assertExists()
        composeTestRule.onNodeWithText("Netflix Subscription").assertExists()
        composeTestRule.onNodeWithText("₹499.00", useUnmergedTree = true).assertExists()
    }

    @Test
    fun upcomingPaymentsCard_privacyModeEnabled_masksPendingAmount() {
        renderUpcomingPayments(isPrivacyModeEnabled = true)

        composeTestRule.onNodeWithText("Netflix Subscription").assertExists()
        composeTestRule.assertTextsAbsent("499.00")
        composeTestRule.onNodeWithText(MASKED_CURRENCY, useUnmergedTree = true).assertExists()
    }

    @Test
    fun recurringSuggestionsCard_rendersSuggestionsWhenAvailable() {
        renderSuggestions()

        composeTestRule.onNodeWithText("Recurring Suggestions").assertExists()
        composeTestRule.onNodeWithText("Gym Membership").assertExists()
        composeTestRule.onNodeWithText("Set Up Rule").assertExists()
        composeTestRule.onNodeWithText("4 occurrences \u00b7 ").assertExists()
        composeTestRule.onNodeWithText("₹2,500.00").assertExists()
    }

    @Test
    fun recurringSuggestionsCard_privacyModeEnabled_masksPatternAmount() {
        renderSuggestions(isPrivacyModeEnabled = true)

        composeTestRule.assertTextsAbsent("2,500.00")
        composeTestRule.onNodeWithText("4 occurrences \u00b7 ").assertExists()
        composeTestRule.onNodeWithText(MASKED_CURRENCY).assertExists()
        composeTestRule.onNodeWithContentDescription("Hidden balance").assertExists()
    }
}
