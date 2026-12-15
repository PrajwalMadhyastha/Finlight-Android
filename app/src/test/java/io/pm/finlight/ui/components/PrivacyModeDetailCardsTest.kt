package io.pm.finlight.ui.components

import android.os.Build
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.Goal
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionType
import io.pm.finlight.ui.MASKED_CURRENCY
import io.pm.finlight.ui.assertTextCount
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.setThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class PrivacyModeDetailCardsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleTransaction(
        id: Int = 1,
        description: String = "Dinner",
        amount: Double = 1500.0,
        type: TransactionType = TransactionType.EXPENSE,
    ) = Transaction(
        id = id,
        description = description,
        amount = amount,
        date = 1700000000000L,
        accountId = 1,
        categoryId = 1,
        notes = null,
        transactionType = type,
    )

    private fun renderRelatedCard(
        isPrivacyModeEnabled: Boolean,
        topRowAmount: Double,
        bottomRowAmount: Double,
    ) {
        val items =
            listOf(
                RelatedTransactionItem(
                    id = 1,
                    title = "Repayment from Ravi",
                    subtitle = "HDFC",
                    amount = 500.0,
                    amountPrefix = "- ",
                    amountColor = Color.Green,
                ),
            )
        val summary =
            RelatedTransactionSummary(
                topRowLabel = "Original",
                topRowAmount = topRowAmount,
                modifiers = listOf(SummaryModifier(label = "Repaid", amount = 500.0, prefix = "- ", color = Color.Green)),
                bottomRowLabel = "Net",
                bottomRowAmount = bottomRowAmount,
            )
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            RelatedTransactionsCard(
                headerIcon = Icons.Default.Link,
                headerIconTint = Color.Green,
                title = "Repayments",
                subtitle = "Linked repayments",
                emptyStateText = "None",
                items = items,
                summary = summary,
            )
        }
    }

    private fun renderReimbursementBadge(isPrivacyModeEnabled: Boolean) {
        val linkedExpense =
            TransactionDetails(
                transaction = sampleTransaction(description = "Team Dinner", amount = 2400.0),
                images = emptyList(),
                accountName = "ICICI",
                categoryName = "Dining",
                categoryIconKey = "restaurant",
                categoryColorKey = "orange_light",
                tagNames = null,
            )
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            LinkedAsReimbursementBadge(linkedExpense = linkedExpense, onNavigateToExpense = {}, onUnlinkClick = {})
        }
    }

    private fun renderGoalAllocationDialog(isPrivacyModeEnabled: Boolean) {
        val goal = Goal(id = 1, name = "Vacation", targetAmount = 50000.0, targetDate = null, accountId = 1)
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            GoalAllocationDialog(transactionAmount = 3200.0, activeGoals = listOf(goal), onDismiss = {}, onConfirm = {})
        }
    }

    private fun renderTransactionPicker(isPrivacyModeEnabled: Boolean) {
        val transactions =
            listOf(
                sampleTransaction(id = 1, description = "Salary", amount = 75000.0, type = TransactionType.INCOME),
                sampleTransaction(id = 2, description = "Groceries", amount = 1234.5),
            )
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            TransactionPickerSheet(transactions = transactions, onTransactionSelected = {}, onDismiss = {})
        }
    }

    @Test
    fun relatedTransactionsCard_privacyModeEnabled_masksItemAndSummaryAmounts() {
        renderRelatedCard(isPrivacyModeEnabled = true, topRowAmount = 1500.0, bottomRowAmount = -250.0)

        composeTestRule.onNodeWithText("Repayment from Ravi").assertIsDisplayed()
        composeTestRule.assertTextsAbsent("500.00", "1,500.00", "250.00")
        composeTestRule.assertTextCount("- $MASKED_CURRENCY", 3)
        composeTestRule.assertTextCount(MASKED_CURRENCY, 1)
    }

    @Test
    fun relatedTransactionsCard_privacyModeDisabled_rendersSignedSummaryAmounts() {
        renderRelatedCard(isPrivacyModeEnabled = false, topRowAmount = -1500.0, bottomRowAmount = 250.0)

        composeTestRule.assertTextCount("- ₹500.00", 2)
        composeTestRule.onNodeWithText("- ₹1,500.00").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹250.00").assertIsDisplayed()
    }

    @Test
    fun reimbursementBadge_privacyModeEnabled_masksLinkedExpenseAmount() {
        renderReimbursementBadge(isPrivacyModeEnabled = true)

        composeTestRule.onNodeWithText("Team Dinner").assertIsDisplayed()
        composeTestRule.assertTextsAbsent("2,400.00")
        composeTestRule.onNodeWithText(MASKED_CURRENCY).assertIsDisplayed()
    }

    @Test
    fun reimbursementBadge_privacyModeDisabled_rendersLinkedExpenseAmount() {
        renderReimbursementBadge(isPrivacyModeEnabled = false)

        composeTestRule.onNodeWithText("₹2,400.00").assertIsDisplayed()
    }

    @Test
    fun goalAllocationDialog_privacyModeEnabled_masksReceivedAndTargetAmounts() {
        renderGoalAllocationDialog(isPrivacyModeEnabled = true)

        composeTestRule.assertTextsAbsent("3,200.00", "50,000.00")
        composeTestRule.onNodeWithText("You just received $MASKED_CURRENCY.", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Target: $MASKED_CURRENCY").assertIsDisplayed()
    }

    @Test
    fun goalAllocationDialog_privacyModeDisabled_rendersReceivedAndTargetAmounts() {
        renderGoalAllocationDialog(isPrivacyModeEnabled = false)

        composeTestRule.onNodeWithText("You just received ₹3,200.00.", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Target: ₹50,000.00").assertIsDisplayed()
    }

    @Test
    fun transactionPickerSheet_privacyModeEnabled_masksAmounts() {
        renderTransactionPicker(isPrivacyModeEnabled = true)

        composeTestRule.onNodeWithText("Groceries").assertIsDisplayed()
        composeTestRule.assertTextsAbsent("75,000.00", "1,234.50")
        composeTestRule.assertTextCount(MASKED_CURRENCY, 2)
    }

    @Test
    fun transactionPickerSheet_privacyModeDisabled_rendersTwoDecimalAmounts() {
        renderTransactionPicker(isPrivacyModeEnabled = false)

        composeTestRule.onNodeWithText("₹75,000.00").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹1,234.50").assertIsDisplayed()
    }
}
