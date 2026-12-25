package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.pm.finlight.Account
import io.pm.finlight.CreditCardMetrics
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionType
import io.pm.finlight.ui.assertContentDescriptionCount
import io.pm.finlight.ui.assertContentDescriptions
import io.pm.finlight.ui.components.HIDDEN_BALANCE_DESCRIPTION
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import io.pm.finlight.ui.viewmodel.AccountViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private const val TOTAL_BALANCE_LABEL = "Total Balance: hidden balance"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class AccountDetailScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val navController: NavController = mockk(relaxed = true)

    private fun buildCreditCardAccount() =
        Account(
            id = 10,
            name = "HDFC Regalia",
            type = "Credit Card",
            creditLimit = 100000.0,
            billingCycleDay = 15,
        )

    private fun buildMetrics(
        currentCycleSpend: Double,
        currentCycleUnbilled: Double,
    ) = CreditCardMetrics(
        creditLimit = 100000.0,
        billingCycleDay = 15,
        currentCycleSpend = currentCycleSpend,
        availableLimit = 100000.0 - currentCycleUnbilled,
        utilizationPercentage = ((currentCycleUnbilled / 100000.0) * 100.0).toFloat(),
        cycleStartDate = 1729036800000L,
        cycleEndDate = 1731628800000L,
        daysRemainingInCycle = 11,
        currentCycleUnbilled = currentCycleUnbilled,
    )

    private fun setAccountDetailContent(
        metrics: CreditCardMetrics?,
        transactions: List<TransactionDetails> = emptyList(),
        balance: Long = -25000L,
        isPrivacyModeEnabled: Boolean = false,
        account: Account = buildCreditCardAccount(),
    ) {
        val mockViewModel: AccountViewModel =
            mockk(relaxed = true) {
                every { getAccountById(account.id) } returns MutableStateFlow(account)
                every { getAccountBalance(account.id) } returns MutableStateFlow(balance)
                every { getTransactionsForAccount(account.id) } returns MutableStateFlow(transactions)
                every { getCreditCardMetrics(account.id) } returns MutableStateFlow(metrics)
            }

        composeTestRule.setContent {
            PersonalFinanceAppTheme(isPrivacyModeEnabled = isPrivacyModeEnabled) {
                AccountDetailScreen(
                    navController = navController,
                    viewModel = mockViewModel,
                    accountId = account.id,
                )
            }
        }
    }

    @Test
    fun `header displays Total Unbilled, Personal Spend, and Excluded or Repaid when delta exceeds 0_5`() {
        setAccountDetailContent(
            metrics =
                buildMetrics(
                    currentCycleSpend = 25000.0,
                    currentCycleUnbilled = 30000.0,
                ),
        )

        composeTestRule.onNodeWithText("Total Unbilled").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹30,000").assertIsDisplayed()
        composeTestRule.onNodeWithText("Personal Spend: ₹25,000").assertIsDisplayed()
        composeTestRule.onNodeWithText("Excluded / Repaid: ₹5,000").assertIsDisplayed()
        composeTestRule.onNodeWithText("Current Cycle Spend").assertDoesNotExist()
    }

    @Test
    fun `header displays Excluded or Repaid when delta is just above 0_5 threshold`() {
        setAccountDetailContent(
            metrics =
                buildMetrics(
                    currentCycleSpend = 10000.0,
                    currentCycleUnbilled = 10000.51,
                ),
        )

        composeTestRule.onNodeWithText("Total Unbilled").assertIsDisplayed()
        composeTestRule.onNodeWithText("Personal Spend: ₹10,000").assertIsDisplayed()
        composeTestRule.onNodeWithText("Excluded / Repaid: ₹1").assertIsDisplayed()
    }

    @Test
    fun `header hides Excluded or Repaid when delta equals exact 0_5 HALF_EVEN boundary`() {
        setAccountDetailContent(
            metrics =
                buildMetrics(
                    currentCycleSpend = 10000.0,
                    currentCycleUnbilled = 10000.5,
                ),
        )

        composeTestRule.onNodeWithText("Total Unbilled").assertIsDisplayed()
        composeTestRule.onNodeWithText("Personal Spend: ₹10,000").assertIsDisplayed()
        composeTestRule.onNodeWithText("Excluded / Repaid:", substring = true).assertDoesNotExist()
    }

    @Test
    fun `header hides Excluded or Repaid when fractional amounts round to identical whole rupees`() {
        setAccountDetailContent(
            metrics =
                buildMetrics(
                    currentCycleSpend = 999.6,
                    currentCycleUnbilled = 1000.4,
                ),
        )

        composeTestRule.onNodeWithText("Total Unbilled").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹1,000").assertIsDisplayed()
        composeTestRule.onNodeWithText("Personal Spend: ₹1,000").assertIsDisplayed()
        composeTestRule.onNodeWithText("Excluded / Repaid:", substring = true).assertDoesNotExist()
    }

    @Test
    fun `header displays consistent Excluded or Repaid when fractional amounts round to different whole rupees`() {
        setAccountDetailContent(
            metrics =
                buildMetrics(
                    currentCycleSpend = 1000.4,
                    currentCycleUnbilled = 1000.6,
                ),
        )

        composeTestRule.onNodeWithText("Total Unbilled").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹1,001").assertIsDisplayed()
        composeTestRule.onNodeWithText("Personal Spend: ₹1,000").assertIsDisplayed()
        composeTestRule.onNodeWithText("Excluded / Repaid: ₹1").assertIsDisplayed()
    }

    @Test
    fun `header hides Excluded or Repaid when delta is zero`() {
        setAccountDetailContent(
            metrics =
                buildMetrics(
                    currentCycleSpend = 18500.0,
                    currentCycleUnbilled = 18500.0,
                ),
        )

        composeTestRule.onNodeWithText("Total Unbilled").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹18,500").assertIsDisplayed()
        composeTestRule.onNodeWithText("Personal Spend: ₹18,500").assertIsDisplayed()
        composeTestRule.onNodeWithText("Excluded / Repaid:", substring = true).assertDoesNotExist()
    }

    private fun buildSampleTransaction() =
        TransactionDetails(
            transaction =
                Transaction(
                    id = 1,
                    description = "Amazon Pay",
                    amount = 1500.0,
                    date = 1729500000000L,
                    accountId = 10,
                    categoryId = 1,
                    transactionType = TransactionType.EXPENSE,
                    notes = null,
                ),
            accountName = "HDFC Regalia",
            images = emptyList(),
            categoryName = "Shopping",
            categoryIconKey = null,
            categoryColorKey = null,
            tagNames = null,
        )

    @Test
    fun `transaction items continue to render normally in current cycle`() {
        setAccountDetailContent(
            metrics =
                buildMetrics(
                    currentCycleSpend = 1500.0,
                    currentCycleUnbilled = 1500.0,
                ),
            transactions = listOf(buildSampleTransaction()),
        )

        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Amazon Pay"))
        composeTestRule.onNodeWithText("Amazon Pay").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹1,500.00").assertIsDisplayed()
    }

    @Test
    fun `header and transactions mask all amounts when privacy mode enabled`() {
        setAccountDetailContent(
            metrics = buildMetrics(currentCycleSpend = 25000.0, currentCycleUnbilled = 30000.0),
            transactions = listOf(buildSampleTransaction()),
            isPrivacyModeEnabled = true,
        )

        composeTestRule.onNodeWithText("Personal Spend: ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithText("Excluded / Repaid: ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithText("Total Balance: ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithText("Available: ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithText("Limit: ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹30,000").assertDoesNotExist()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Amazon Pay"))
        composeTestRule.onNodeWithText("₹1,500.00").assertDoesNotExist()
        composeTestRule.assertContentDescriptionCount(HIDDEN_BALANCE_DESCRIPTION, 2)
        composeTestRule.assertContentDescriptions(
            "Personal Spend: hidden balance",
            "Excluded / Repaid: hidden balance",
            TOTAL_BALANCE_LABEL,
            "Available: hidden balance",
            "Limit: hidden balance",
        )
    }

    @Test
    fun `credit card without metrics and regular bank account mask balances when privacy mode enabled`() {
        setAccountDetailContent(metrics = null, balance = -12000L, isPrivacyModeEnabled = true)
        composeTestRule.onNodeWithText("Credit Limit").assertIsDisplayed()
        composeTestRule.onNodeWithText("Total Balance: ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹1,00,000").assertDoesNotExist()
        composeTestRule.assertContentDescriptionCount(HIDDEN_BALANCE_DESCRIPTION, 1)
        composeTestRule.assertContentDescriptions(TOTAL_BALANCE_LABEL)
    }

    @Test
    fun `savings account masks current balance when privacy mode enabled`() {
        setAccountDetailContent(
            metrics = null,
            balance = 45000L,
            isPrivacyModeEnabled = true,
            account = Account(id = 11, name = "SBI Savings", type = "Bank"),
        )
        composeTestRule.onNodeWithText("Current Balance").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹45,000").assertDoesNotExist()
        assertEquals(1, composeTestRule.onAllNodesWithContentDescription("Hidden balance").fetchSemanticsNodes().size)
    }
}
