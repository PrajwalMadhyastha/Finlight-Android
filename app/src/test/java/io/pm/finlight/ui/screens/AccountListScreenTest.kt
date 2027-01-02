package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.pm.finlight.Account
import io.pm.finlight.AccountWithBalance
import io.pm.finlight.CreditCardMetrics
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.assertContentDescriptionCount
import io.pm.finlight.ui.assertContentDescriptions
import io.pm.finlight.ui.components.HIDDEN_BALANCE_DESCRIPTION
import io.pm.finlight.ui.components.rememberSafeBankLogoPainter
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import io.pm.finlight.ui.viewmodel.AccountViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.text.NumberFormat
import java.util.Locale

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class AccountListScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val navController: NavController = mockk(relaxed = true)
    private val currencyFormat: NumberFormat = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN"))

    @Test
    fun `AccountListScreen renders account named Bank of India without crashing`() {
        renderAccountListScreen(
            accounts =
                listOf(
                    AccountWithBalance(
                        account = Account(id = 1, name = "Bank of India", type = "Savings"),
                        balance = 25000.0,
                    ),
                    AccountWithBalance(
                        account = Account(id = 2, name = "BOI Savings", type = "Savings"),
                        balance = 15000.0,
                    ),
                ),
        )

        // Verify items display without throwing 'Unknown command for: R' or any other exception
        composeTestRule.onNodeWithText("Bank of India").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Bank of India Logo").assertIsDisplayed()
        composeTestRule.onNodeWithText("BOI Savings").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("BOI Savings Logo").assertIsDisplayed()
    }

    @Test
    fun `rememberSafeBankLogoPainter falls back cleanly when invalid or unmapped resource is provided`() {
        composeTestRule.setContent {
            Image(
                painter = rememberSafeBankLogoPainter(logoResId = -9999),
                contentDescription = "Fallback Logo",
            )
        }

        composeTestRule.onNodeWithContentDescription("Fallback Logo").assertIsDisplayed()
    }

    @Test
    fun `AccountListScreen renders credit card with metrics and omits personal spend when zero delta`() {
        renderSingleCreditCard(
            creditLimit = 100000.0,
            currentCycleSpend = 25000.0,
            currentCycleUnbilled = 25000.0,
            utilizationPercentage = 25.0f,
            daysRemainingInCycle = 11,
        )

        composeTestRule.onNodeWithText("HDFC Regalia").assertIsDisplayed()
        composeTestRule.onNodeWithText("Unbilled: ${currencyFormat.format(25000.0)} / ${currencyFormat.format(100000.0)}").assertIsDisplayed()
        composeTestRule.onNodeWithText("25.0% used • 11d left").assertIsDisplayed()
        composeTestRule.onNodeWithText("Personal spend:", substring = true).assertDoesNotExist()
    }

    @Test
    fun `AccountListScreen renders personal spend caption with limit when excluded or repaid amount exists`() {
        renderSingleCreditCard(
            creditLimit = 100000.0,
            currentCycleSpend = 20000.0,
            currentCycleUnbilled = 25000.0,
            utilizationPercentage = 25.0f,
            daysRemainingInCycle = 11,
        )

        composeTestRule.onNodeWithText("Unbilled: ${currencyFormat.format(25000.0)} / ${currencyFormat.format(100000.0)}").assertIsDisplayed()
        composeTestRule.onNodeWithText("Personal spend: ${currencyFormat.format(20000.0)}").assertIsDisplayed()
    }

    @Test
    fun `AccountListScreen renders unbilled and personal spend caption without limit`() {
        renderSingleCreditCard(
            creditLimit = null,
            currentCycleSpend = 6000.0,
            currentCycleUnbilled = 9000.0,
            utilizationPercentage = null,
            daysRemainingInCycle = 7,
        )

        composeTestRule.onNodeWithText("Unbilled: ${currencyFormat.format(9000.0)} • 7d left").assertIsDisplayed()
        composeTestRule.onNodeWithText("Personal spend: ${currencyFormat.format(6000.0)}").assertIsDisplayed()
    }

    @Test
    fun `AccountListScreen omits personal spend caption when delta is sub-paisa`() {
        renderSingleCreditCard(
            creditLimit = null,
            currentCycleSpend = 10000.0,
            currentCycleUnbilled = 10000.004,
            utilizationPercentage = null,
            daysRemainingInCycle = 7,
        )

        composeTestRule.onNodeWithText("Unbilled: ${currencyFormat.format(10000.004)} • 7d left").assertIsDisplayed()
        composeTestRule.onNodeWithText("Personal spend:", substring = true).assertDoesNotExist()
    }

    @Test
    fun `AccountListScreen in reorder mode shows contextual top bar, hides merge suggestion, and handles buttons`() {
        val accountA = AccountWithBalance(Account(id = 1, name = "Alpha Bank", type = "Bank"), 1000.0)
        val accountB = AccountWithBalance(Account(id = 2, name = "Beta Wallet", type = "Cash"), 500.0)
        val accounts = listOf(accountA, accountB)
        val mockVm =
            renderAccountListScreen(
                accounts = accounts,
                isReorderMode = true,
                reorderDraftAccounts = accounts,
                suggestedMerges = listOf(accountA.account to accountB.account),
            )

        composeTestRule.onNodeWithText("Reorder Accounts").assertIsDisplayed()
        composeTestRule.onNodeWithText("Done").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Cancel Reorder").assertIsDisplayed()
        composeTestRule.onNodeWithText("Potential Duplicates Found").assertDoesNotExist()

        composeTestRule.onNodeWithContentDescription("Move Alpha Bank up").assertIsNotEnabled()
        composeTestRule.onNodeWithContentDescription("Move Alpha Bank down").assertIsEnabled()
        composeTestRule.onNodeWithContentDescription("Move Beta Wallet up").assertIsEnabled()
        composeTestRule.onNodeWithContentDescription("Move Beta Wallet down").assertIsNotEnabled()

        composeTestRule.onNodeWithContentDescription("Move Alpha Bank down").performClick()
        verify { mockVm.moveReorderAccount(0, 1) }

        composeTestRule.onNodeWithContentDescription("Move Beta Wallet up").performClick()
        verify { mockVm.moveReorderAccount(1, 0) }

        composeTestRule.onNodeWithText("Done").performClick()
        verify { mockVm.saveReorder() }

        composeTestRule.onNodeWithContentDescription("Cancel Reorder").performClick()
        verify { mockVm.cancelReorderMode() }
    }

    @Test
    fun `AccountListScreen with initialReorder true invokes enterReorderMode once`() {
        val mockVm =
            renderAccountListScreen(
                accounts =
                    listOf(
                        AccountWithBalance(Account(id = 1, name = "Alpha", type = "Bank"), 100.0),
                        AccountWithBalance(Account(id = 2, name = "Beta", type = "Cash"), 200.0),
                    ),
                initialReorder = true,
            )

        composeTestRule.waitForIdle()
        verify(exactly = 1) { mockVm.enterReorderMode(null) }
    }

    @Test
    fun `AccountListScreen masks all balances, limits, and unbilled amounts when privacy mode enabled`() {
        val creditWithLimit =
            AccountWithBalance(
                account = Account(id = 10, name = "HDFC Regalia", type = "Credit Card", creditLimit = 100000.0, billingCycleDay = 15),
                balance = -25000.0,
            )
        val creditNoLimit =
            AccountWithBalance(
                account = Account(id = 11, name = "ICICI Coral", type = "Credit Card", creditLimit = null, billingCycleDay = 10),
                balance = -9000.0,
            )
        val savings = AccountWithBalance(Account(id = 12, name = "SBI Savings", type = "Bank"), 45000.0)
        val creditNoMetricsWithLimit =
            AccountWithBalance(
                account = Account(id = 13, name = "Amex Gold", type = "Credit Card", creditLimit = 50000.0),
                balance = -1000.0,
            )
        val metrics =
            mapOf(
                10 to
                    CreditCardMetrics(
                        creditLimit = 100000.0,
                        billingCycleDay = 15,
                        currentCycleSpend = 20000.0,
                        availableLimit = 75000.0,
                        utilizationPercentage = 25.0f,
                        cycleStartDate = 1729036800000L,
                        cycleEndDate = 1731628800000L,
                        daysRemainingInCycle = 11,
                        currentCycleUnbilled = 25000.0,
                    ),
                11 to
                    CreditCardMetrics(
                        creditLimit = null,
                        billingCycleDay = 10,
                        currentCycleSpend = 6000.0,
                        availableLimit = null,
                        utilizationPercentage = null,
                        cycleStartDate = 1729036800000L,
                        cycleEndDate = 1731628800000L,
                        daysRemainingInCycle = 7,
                        currentCycleUnbilled = 9000.0,
                    ),
            )

        renderAccountListScreen(
            accounts = listOf(creditWithLimit, creditNoLimit, savings, creditNoMetricsWithLimit),
            metrics = metrics,
            isPrivacyModeEnabled = true,
        )

        composeTestRule.onNodeWithText("Unbilled: ₹ **** / ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Unbilled: hidden balance / hidden balance").assertIsDisplayed()
        composeTestRule.onNodeWithText("Unbilled: ₹ **** • 7d left").assertIsDisplayed()
        composeTestRule.onNodeWithText("Balance: ₹ ****").assertIsDisplayed()
        composeTestRule.assertContentDescriptionCount(HIDDEN_BALANCE_DESCRIPTION, 0)
        composeTestRule.assertContentDescriptions(
            "Unbilled: hidden balance • 7d left",
            "Balance: hidden balance",
            "Personal spend: hidden balance",
            useUnmergedTree = true,
        )
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Amex Gold"))
        composeTestRule.onNodeWithText("Limit: ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹25,000.00", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("₹45,000.00", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("₹50,000.00", substring = true).assertDoesNotExist()
    }

    private fun renderSingleCreditCard(
        creditLimit: Double?,
        currentCycleSpend: Double,
        currentCycleUnbilled: Double,
        utilizationPercentage: Float?,
        daysRemainingInCycle: Int,
    ) {
        val account =
            AccountWithBalance(
                account =
                    Account(
                        id = 10,
                        name = "HDFC Regalia",
                        type = "Credit Card",
                        creditLimit = creditLimit,
                        billingCycleDay = 15,
                    ),
                balance = -currentCycleUnbilled,
            )
        val metrics =
            CreditCardMetrics(
                creditLimit = creditLimit,
                billingCycleDay = 15,
                currentCycleSpend = currentCycleSpend,
                availableLimit = creditLimit?.let { (it - currentCycleUnbilled).coerceAtLeast(0.0) },
                utilizationPercentage = utilizationPercentage,
                cycleStartDate = 1729036800000L,
                cycleEndDate = 1731628800000L,
                daysRemainingInCycle = daysRemainingInCycle,
                currentCycleUnbilled = currentCycleUnbilled,
            )
        renderAccountListScreen(
            accounts = listOf(account),
            metrics = mapOf(10 to metrics),
        )
    }

    private fun renderAccountListScreen(
        accounts: List<AccountWithBalance>,
        metrics: Map<Int, CreditCardMetrics> = emptyMap(),
        isReorderMode: Boolean = false,
        reorderDraftAccounts: List<AccountWithBalance> = emptyList(),
        suggestedMerges: List<Pair<Account, Account>> = emptyList(),
        initialReorder: Boolean = false,
        isPrivacyModeEnabled: Boolean = false,
    ): AccountViewModel {
        val mockViewModel: AccountViewModel =
            mockk(relaxed = true) {
                every { accountsWithBalance } returns MutableStateFlow(accounts)
                every { isSelectionModeActive } returns MutableStateFlow(false)
                every { selectedAccountIds } returns MutableStateFlow(emptySet())
                every { isReorderModeActive } returns MutableStateFlow(isReorderMode)
                every { this@mockk.reorderDraftAccounts } returns MutableStateFlow(reorderDraftAccounts)
                every { this@mockk.suggestedMerges } returns MutableStateFlow(suggestedMerges)
                every { creditCardMetrics } returns MutableStateFlow(metrics)
                every { uiEvent } returns MutableSharedFlow()
            }

        composeTestRule.setContent {
            PersonalFinanceAppTheme(isPrivacyModeEnabled = isPrivacyModeEnabled) {
                AccountListScreen(
                    navController = navController,
                    viewModel = mockViewModel,
                    initialReorder = initialReorder,
                )
            }
        }
        return mockViewModel
    }
}
