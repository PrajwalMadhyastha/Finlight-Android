package io.pm.finlight.ui.screens.recurring

import android.os.Build
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.mockk
import io.mockk.verify
import io.pm.finlight.RecurringTransaction
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionStatus
import io.pm.finlight.TransactionType
import io.pm.finlight.ui.MASKED_CURRENCY
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.setThemedContent
import io.pm.finlight.ui.viewmodel.PendingTransactionsViewModel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class ConfirmPendingBottomSheetTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val pendingViewModel = mockk<PendingTransactionsViewModel>(relaxed = true)

    private val transaction =
        Transaction(
            id = 42,
            description = "Electricity Bill",
            amount = 1350.0,
            date = System.currentTimeMillis(),
            accountId = 1,
            categoryId = 1,
            notes = null,
            status = TransactionStatus.PENDING,
            recurringRuleId = 7,
        )

    private val rule =
        RecurringTransaction(
            id = 7,
            description = "Electricity Bill",
            amount = 1200.0,
            transactionType = TransactionType.EXPENSE,
            recurrenceInterval = "Monthly",
            startDate = System.currentTimeMillis(),
            accountId = 1,
            categoryId = 1,
            isVariableBill = false,
        )

    private fun renderSheet(
        rule: RecurringTransaction?,
        isPrivacyModeEnabled: Boolean = false,
    ) {
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            ConfirmPendingBottomSheet(
                transaction = transaction,
                rule = rule,
                onDismiss = {},
                pendingViewModel = pendingViewModel,
            )
        }
    }

    @Test
    fun confirmPendingBottomSheet_rendersDetailsAndConfirmsPayment() {
        renderSheet(rule = rule)

        composeTestRule.onNodeWithText("Electricity Bill").assertExists()
        composeTestRule.onNodeWithText("Expected: ₹1,200.00").assertExists()
        composeTestRule.onNode(hasText("Confirm Payment") and hasClickAction()).assertExists().performClick()

        verify { pendingViewModel.confirmPending(42, 7, null) }
    }

    @Test
    fun confirmPendingBottomSheet_withoutRule_rendersTransactionAmount() {
        renderSheet(rule = null)

        composeTestRule.onNodeWithText("Amount: ₹1,350.00").assertExists()
    }

    @Test
    fun confirmPendingBottomSheet_privacyModeEnabled_masksExpectedAmount() {
        renderSheet(rule = rule, isPrivacyModeEnabled = true)

        composeTestRule.assertTextsAbsent("1,200.00")
        composeTestRule.onNodeWithText("Expected: $MASKED_CURRENCY").assertExists()
    }

    @Test
    fun confirmPendingBottomSheet_privacyModeEnabledWithoutRule_masksTransactionAmount() {
        renderSheet(rule = null, isPrivacyModeEnabled = true)

        composeTestRule.assertTextsAbsent("1,350.00")
        composeTestRule.onNodeWithText("Amount: $MASKED_CURRENCY").assertExists()
    }
}
