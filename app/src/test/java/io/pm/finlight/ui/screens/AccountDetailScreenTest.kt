package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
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
import io.pm.finlight.ui.viewmodel.AccountViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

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
    ) {
        val account = buildCreditCardAccount()
        val mockViewModel: AccountViewModel =
            mockk(relaxed = true) {
                every { getAccountById(account.id) } returns MutableStateFlow(account)
                every { getAccountBalance(account.id) } returns MutableStateFlow(balance)
                every { getTransactionsForAccount(account.id) } returns MutableStateFlow(transactions)
                every { getCreditCardMetrics(account.id) } returns MutableStateFlow(metrics)
            }

        composeTestRule.setContent {
            AccountDetailScreen(
                navController = navController,
                viewModel = mockViewModel,
                accountId = account.id,
            )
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

    @Test
    fun `transaction items continue to render normally in current cycle`() {
        val sampleTxn =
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

        setAccountDetailContent(
            metrics =
                buildMetrics(
                    currentCycleSpend = 1500.0,
                    currentCycleUnbilled = 1500.0,
                ),
            transactions = listOf(sampleTxn),
        )

        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Amazon Pay"))
        composeTestRule.onNodeWithText("Amazon Pay").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹1,500.00").assertIsDisplayed()
    }
}
