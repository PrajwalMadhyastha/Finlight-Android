package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.pm.finlight.data.db.entity.GoalContribution
import io.pm.finlight.GoalWithAccountName
import io.pm.finlight.PotentialTransaction
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.MASKED_CURRENCY
import io.pm.finlight.ui.assertTextCount
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.privacyTestTransaction
import io.pm.finlight.ui.setThemedContent
import io.pm.finlight.ui.viewmodel.GoalProgressState
import io.pm.finlight.ui.viewmodel.GoalViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class PrivacyModeGoalAndLinkScreensTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val navController: NavController = mockk(relaxed = true)

    private val goal =
        GoalWithAccountName(
            id = 1,
            name = "Vacation",
            targetAmount = 50000.0,
            savedAmount = 2000.0,
            targetDate = null,
            accountId = 1,
            accountName = "HDFC",
            notes = null,
            iconEmoji = null,
            priority = 0,
        )

    private val linkedTxn = privacyTestTransaction(id = 9, description = "Bonus", amount = 7000.0, date = System.currentTimeMillis())

    private val contribution = GoalContribution(id = 3, goalId = 1, amount = 1500.0, date = System.currentTimeMillis(), description = "Cash")

    private val potentialTxn =
        PotentialTransaction(
            sourceSmsId = 77L,
            smsSender = "VM-HDFC",
            amount = 2345.5,
            transactionType = "expense",
            merchantName = "Airtel",
            originalMessage = "Paid Rs.2345.50",
        )

    // totalSaved = 2000 (offline) + 7000 (linked) + 1500 (manual) = 10,500
    private val progress =
        GoalProgressState.create(
            goalWithAccount = goal,
            linkedTotal = 7000.0,
            manualContributionsTotal = 1500.0,
            linkedTransactionCount = 1,
        )

    private val goalViewModel: GoalViewModel =
        mockk(relaxed = true) {
            every { goalsWithProgress } returns MutableStateFlow(listOf(progress))
            every { getGoalProgress(1) } returns flowOf(progress)
            every { getContributionsForGoal(1) } returns flowOf(listOf(contribution))
            every { getLinkedTransactions(1) } returns flowOf(listOf(linkedTxn))
            every { getRecentTransactions(any(), any()) } returns flowOf(emptyList())
        }

    private fun renderTall(
        isPrivacyModeEnabled: Boolean,
        content: @Composable () -> Unit,
    ) {
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            Box(modifier = Modifier.requiredSize(width = 420.dp, height = 2400.dp)) { content() }
        }
    }

    private fun renderGoalScreen(isPrivacyModeEnabled: Boolean) =
        renderTall(isPrivacyModeEnabled) { GoalScreen(navController = navController, goalViewModel = goalViewModel) }

    private fun renderGoalDetail(isPrivacyModeEnabled: Boolean) =
        renderTall(isPrivacyModeEnabled) { GoalDetailScreen(goalId = 1, navController = navController, goalViewModel = goalViewModel) }

    private fun renderLinkCards(isPrivacyModeEnabled: Boolean) =
        renderTall(isPrivacyModeEnabled) {
            Column {
                SmsDetailsCard(pt = potentialTxn)
                LinkCandidateItem(transaction = linkedTxn, onClick = {})
                DuePaymentDetailsCard(pt = potentialTxn)
                RecurringLinkCandidateItem(transaction = linkedTxn, onClick = {})
            }
        }

    @Test
    fun goalScreen_privacyModeDisabled_rendersSavedTargetAndBreakdown() {
        renderGoalScreen(isPrivacyModeEnabled = false)

        composeTestRule.onNodeWithText("₹10,500.00 / ₹50,000.00").assertExists()
        composeTestRule.onNodeWithText("(₹7,000.00 linked + ₹3,500.00 offline)").assertExists()
    }

    @Test
    fun goalScreen_privacyModeEnabled_masksSavedTargetAndBreakdown() {
        renderGoalScreen(isPrivacyModeEnabled = true)

        composeTestRule.assertTextsAbsent("10,500.00", "50,000.00", "7,000.00", "3,500.00")
        composeTestRule.onNodeWithText("$MASKED_CURRENCY / $MASKED_CURRENCY").assertExists()
        composeTestRule.onNodeWithText("($MASKED_CURRENCY linked + $MASKED_CURRENCY offline)").assertExists()
        composeTestRule.onNodeWithContentDescription("hidden balance / hidden balance").assertExists()
        composeTestRule.onNodeWithContentDescription("(hidden balance linked + hidden balance offline)").assertExists()
    }

    @Test
    fun goalDetailScreen_privacyModeDisabled_rendersAllAmounts() {
        renderGoalDetail(isPrivacyModeEnabled = false)

        composeTestRule.onNodeWithText("₹10,500.00 saved of ₹50,000.00").assertExists()
        composeTestRule.onNodeWithText("(₹7,000.00 linked + ₹3,500.00 offline)").assertExists()
        composeTestRule.onNodeWithText("₹1,500.00").assertExists()
        composeTestRule.onNodeWithText("₹7,000.00").assertExists()
    }

    @Test
    fun goalDetailScreen_privacyModeEnabled_masksAllAmounts() {
        renderGoalDetail(isPrivacyModeEnabled = true)

        composeTestRule.assertTextsAbsent("10,500.00", "50,000.00", "7,000.00", "3,500.00", "1,500.00")
        composeTestRule.onNodeWithText("$MASKED_CURRENCY saved of $MASKED_CURRENCY").assertExists()
        composeTestRule.onNodeWithText("($MASKED_CURRENCY linked + $MASKED_CURRENCY offline)").assertExists()
        composeTestRule.assertTextCount(MASKED_CURRENCY, 2)
        composeTestRule.onNodeWithContentDescription("hidden balance saved of hidden balance").assertExists()
    }

    @Test
    fun linkScreenCards_privacyModeDisabled_renderTwoDecimalAmounts() {
        renderLinkCards(isPrivacyModeEnabled = false)

        composeTestRule.onNodeWithText("Amount: ₹2,345.50").assertExists()
        composeTestRule.onNodeWithText("Original Message: Paid Rs.2345.50").assertExists()
        composeTestRule.assertTextCount("₹2,345.50", 1)
        composeTestRule.assertTextCount("₹7,000.00", 2)
    }

    @Test
    fun linkScreenCards_privacyModeEnabled_maskAmounts() {
        renderLinkCards(isPrivacyModeEnabled = true)

        composeTestRule.assertTextsAbsent("2,345.50", "7,000.00", "2345", "7000")
        composeTestRule.onNodeWithText("Original Message: Paid Rs.****").assertExists()
        composeTestRule.onNodeWithText("Amount: $MASKED_CURRENCY").assertExists()
        composeTestRule.assertTextCount(MASKED_CURRENCY, 3)
    }
}
