package io.pm.finlight.ui.components.dashboard

import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.height
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.mockk
import io.mockk.verify
import io.pm.finlight.Account
import io.pm.finlight.AccountWithBalance
import io.pm.finlight.Budget
import io.pm.finlight.BudgetWithSpending
import io.pm.finlight.CreditCardMetrics
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionType
import io.pm.finlight.ui.BottomNavItem
import io.pm.finlight.ui.assertContentDescriptionCount
import io.pm.finlight.ui.assertContentDescriptions
import io.pm.finlight.ui.components.HIDDEN_BALANCE_DESCRIPTION
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class DashboardCardsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var navController: NavController

    @Before
    fun setUp() {
        navController = mockk(relaxed = true)
    }

    @Test
    fun dashboardHeroCard_rendersMetricsAndDispatchesClicks() {
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                DashboardHeroCard(
                    totalBudget = 50000L,
                    amountSpent = 20000L,
                    amountRemaining = 30000L,
                    income = 80000L,
                    safeToSpend = 1000L,
                    navController = navController,
                    monthYear = "November 2026",
                    budgetHealthSummary = "Budget Health: Great",
                    isPrivacyModeEnabled = false,
                )
            }
        }

        composeTestRule.onNodeWithText("Budget Health: Great").assertIsDisplayed()
        composeTestRule.onNodeWithText("Income").assertIsDisplayed()
        composeTestRule.onNodeWithText("Budget").assertIsDisplayed()
        composeTestRule.onNodeWithText("Safe to Spend").assertIsDisplayed()

        composeTestRule.onNodeWithText("Income").performClick()
        verify { navController.navigate("income_screen") }

        composeTestRule.onNodeWithText("Budget").performClick()
        verify { navController.navigate("budget_screen") }
    }

    @Test
    fun accountsCarouselCard_emptyState_dispatchesViewAll() {
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                AccountsCarouselCard(
                    accounts = emptyList(),
                    navController = navController,
                )
            }
        }

        composeTestRule.onNodeWithText("Accounts").assertIsDisplayed()
        composeTestRule.onNodeWithText("View All").assertIsDisplayed()
        composeTestRule.onNodeWithText("View All").performClick()
        verify { navController.navigate("account_list") }
    }

    @Test
    fun accountsCarouselCard_populatedList_rendersAndDispatchesDetailClick() {
        val accounts =
            listOf(
                fakeAccount(id = 1, name = "HDFC Bank", balance = 50000.0),
                fakeAccount(id = 2, name = "Axis Credit Card", type = "Credit Card", limit = 100000.0, balance = -15000.0),
            )
        val metrics =
            mapOf(
                2 to
                    fakeCreditCardMetrics(
                        creditLimit = 100000.0,
                        currentCycleSpend = 12000.0,
                        currentCycleUnbilled = 15000.0,
                        availableLimit = 85000.0,
                        utilizationPercentage = 15.0f,
                        daysRemainingInCycle = 10,
                    ),
            )

        renderAccountsCarousel(accounts = accounts, metrics = metrics)

        composeTestRule.onNodeWithText("HDFC Bank").assertIsDisplayed()
        composeTestRule.onNodeWithText("Axis Credit Card").assertIsDisplayed()
        composeTestRule.onNodeWithText("15%").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹15,000 unbilled • 10d left").assertIsDisplayed()

        composeTestRule.onNodeWithText("HDFC Bank").performClick()
        verify { navController.navigate("account_detail/1") }
    }

    @Test
    fun accountsCarouselCard_hidesReorderWhenLessThanTwoAccounts_andShowsAndNavigatesWhenTwoOrMore() {
        val singleAccount = listOf(fakeAccount(id = 1, name = "HDFC Bank", balance = 50000.0))
        renderAccountsCarousel(accounts = singleAccount, metrics = emptyMap())
        composeTestRule.onNodeWithContentDescription("Reorder Accounts").assertDoesNotExist()
    }

    @Test
    fun accountsCarouselCard_showsReorderButtonWhenTwoOrMoreAccounts_andPreservesSuppliedOrder() {
        val accounts =
            listOf(
                fakeAccount(id = 2, name = "Zebra Wallet", balance = 500.0),
                fakeAccount(id = 1, name = "Alpha Bank", balance = 50000.0),
            )
        renderAccountsCarousel(accounts = accounts, metrics = emptyMap())

        val zebraX = composeTestRule.onNodeWithText("Zebra Wallet").getBoundsInRoot().left
        val alphaX = composeTestRule.onNodeWithText("Alpha Bank").getBoundsInRoot().left
        assert(zebraX < alphaX) { "Expected Zebra Wallet ($zebraX) to render before Alpha Bank ($alphaX)" }

        composeTestRule.onNodeWithContentDescription("Reorder Accounts").assertIsDisplayed().performClick()
        verify { navController.navigate("account_list?reorder=true") }
    }

    @Test
    fun accountsCarouselCard_noLimitCreditCard_rendersUnbilledCopy() {
        val accounts =
            listOf(
                fakeAccount(id = 3, name = "ICICI Amazon Pay", type = "Credit Card", limit = null, balance = -8500.0),
            )
        val metrics =
            mapOf(
                3 to
                    fakeCreditCardMetrics(
                        creditLimit = null,
                        currentCycleSpend = 5000.0,
                        currentCycleUnbilled = 8500.0,
                        availableLimit = null,
                        utilizationPercentage = null,
                        daysRemainingInCycle = 12,
                    ),
            )

        renderAccountsCarousel(accounts = accounts, metrics = metrics)

        composeTestRule.onNodeWithText("ICICI Amazon Pay").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹8,500 unbilled").assertIsDisplayed()
        composeTestRule.onNodeWithText("12d left in cycle").assertIsDisplayed()
    }

    @Test
    fun accountsCarouselCard_largeFontScale_expandsWithoutClippingBottomText() {
        val accounts =
            listOf(
                fakeAccount(id = 2, name = "Axis Credit Card", type = "Credit Card", limit = 100000.0, balance = -15000.0),
            )
        val metrics =
            mapOf(
                2 to
                    fakeCreditCardMetrics(
                        creditLimit = 100000.0,
                        currentCycleSpend = 12000.0,
                        currentCycleUnbilled = 15000.0,
                        availableLimit = 85000.0,
                        utilizationPercentage = 15.0f,
                        daysRemainingInCycle = 10,
                    ),
            )

        composeTestRule.setContent {
            val currentDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = currentDensity.density, fontScale = 2.0f),
            ) {
                PersonalFinanceAppTheme {
                    AccountsCarouselCard(
                        accounts = accounts,
                        creditCardMetrics = metrics,
                        navController = navController,
                    )
                }
            }
        }

        val unbilledNode = composeTestRule.onNodeWithText("₹15,000 unbilled • 10d left")
        unbilledNode.assertIsDisplayed()
        val clippedBounds = unbilledNode.getBoundsInRoot()
        val unclippedBounds = unbilledNode.getUnclippedBoundsInRoot()
        assertEquals(unclippedBounds.height.value, clippedBounds.height.value, 0.5f)
        val cardBounds =
            composeTestRule
                .onNode(
                    matcher = hasClickAction() and hasAnyDescendant(hasText("Axis Credit Card")),
                    useUnmergedTree = true,
                ).getBoundsInRoot()
        assert(cardBounds.height.value > 124f)
    }

    @Test
    fun budgetWatchCard_emptyState_rendersMessageAndDispatchesClick() {
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                BudgetWatchCard(
                    budgetStatus = emptyList(),
                    navController = navController,
                )
            }
        }

        composeTestRule.onNodeWithText("Budget Watch").assertIsDisplayed()
        composeTestRule.onNodeWithText("No category-specific budgets set for this month.").assertIsDisplayed()

        composeTestRule.onNodeWithText("Budget Watch").performClick()
        verify { navController.navigate("budget_screen") }
    }

    @Test
    fun budgetWatchCard_populatedList_rendersCategoryGauge() {
        val budgets =
            listOf(
                fakeBudget(id = 10, category = "Groceries", amount = 10000.0, spent = 3500.0),
            )

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                BudgetWatchCard(
                    budgetStatus = budgets,
                    navController = navController,
                )
            }
        }

        composeTestRule.onNodeWithText("Groceries").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹6,500 left").assertIsDisplayed()

        composeTestRule.onNodeWithText("Groceries").performClick()
        verify { navController.navigate("budget_screen") }
    }

    @Test
    fun accountsCarouselCard_privacyModeEnabled_masksAllAmountsAndSetsAccessibility() {
        val accounts =
            listOf(
                fakeAccount(id = 1, name = "HDFC Bank", balance = 50000.0),
                fakeAccount(id = 2, name = "Axis Credit Card", type = "Credit Card", limit = 100000.0, balance = -15000.0),
                fakeAccount(id = 3, name = "ICICI Amazon Pay", type = "Credit Card", limit = null, balance = -8500.0),
            )
        val metrics =
            mapOf(
                2 to fakeCreditCardMetrics(100000.0, 12000.0, 15000.0, 85000.0, 15.0f, 10),
                3 to fakeCreditCardMetrics(null, 5000.0, 8500.0, null, null, 12),
            )

        renderAccountsCarousel(accounts = accounts, metrics = metrics, isPrivacyModeEnabled = true)

        composeTestRule.onNodeWithText("Limit: ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹ **** unbilled • 10d left").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹ ****").assertIsDisplayed()
        composeTestRule.assertContentDescriptionCount(HIDDEN_BALANCE_DESCRIPTION, 1)
        composeTestRule.assertContentDescriptions("Limit: hidden balance", "hidden balance unbilled • 10d left", useUnmergedTree = true)
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("ICICI Amazon Pay"))
        composeTestRule.onNodeWithText("₹ **** unbilled").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹50,000").assertDoesNotExist()
        composeTestRule.onNodeWithText("₹15,000", substring = true).assertDoesNotExist()
    }

    @Test
    fun budgetWatchCard_privacyModeEnabled_masksRemainingAmount() {
        val budgets = listOf(fakeBudget(id = 10, category = "Groceries", amount = 10000.0, spent = 3500.0))

        composeTestRule.setContent {
            PersonalFinanceAppTheme(isPrivacyModeEnabled = true) {
                BudgetWatchCard(budgetStatus = budgets, navController = navController)
            }
        }

        composeTestRule.onNodeWithText("₹ **** left").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹6,500 left").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("hidden balance left").assertIsDisplayed()
    }

    @Test
    fun auroraRecentTransactionsCard_privacyModeEnabled_masksTransactionItemAmount() {
        val txn = fakeTransaction(id = 42, description = "Starbucks Coffee", category = "Dining")

        composeTestRule.setContent {
            PersonalFinanceAppTheme(isPrivacyModeEnabled = true) {
                AuroraRecentTransactionsCard(
                    transactions = listOf(txn),
                    navController = navController,
                    onCategoryClick = {},
                )
            }
        }

        composeTestRule.onNodeWithText("₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹350.00").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Hidden balance").assertIsDisplayed()
    }

    @Test
    fun auroraRecentTransactionsCard_emptyState_dispatchesAddAndViewAll() {
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                AuroraRecentTransactionsCard(
                    transactions = emptyList(),
                    navController = navController,
                    onCategoryClick = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Recent Transactions").assertIsDisplayed()
        composeTestRule.onNodeWithText("No transactions yet.").assertIsDisplayed()

        composeTestRule.onNodeWithText("Add").performClick()
        verify { navController.navigate("add_transaction") }

        composeTestRule.onNodeWithText("View All").performClick()
        verify { navController.navigate(BottomNavItem.Transactions.route, any<androidx.navigation.NavOptionsBuilder.() -> Unit>()) }
    }

    @Test
    fun auroraRecentTransactionsCard_populatedList_rendersItemsAndDispatchesClicks() {
        val txn = fakeTransaction(id = 42, description = "Starbucks Coffee", category = "Dining")
        var categoryClicked: TransactionDetails? = null

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                AuroraRecentTransactionsCard(
                    transactions = listOf(txn),
                    navController = navController,
                    onCategoryClick = { categoryClicked = it },
                )
            }
        }

        composeTestRule.onNodeWithText("Starbucks Coffee").assertIsDisplayed()
        composeTestRule.onNodeWithText("Starbucks Coffee").performClick()
        verify { navController.navigate("transaction_detail/42") }

        composeTestRule.onNodeWithContentDescription("Dining").performClick()
        assertEquals(42, categoryClicked?.transaction?.id)
    }

    @Test
    fun auroraQuickActionsCard_dispatchesNavigation() {
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                AuroraQuickActionsCard(navController = navController)
            }
        }

        composeTestRule.onNodeWithText("View Trends").assertIsDisplayed()
        composeTestRule.onNodeWithText("View Categories").assertIsDisplayed()

        composeTestRule.onNodeWithText("View Trends").performClick()
        verify { navController.navigate(BottomNavItem.Reports.route, any<androidx.navigation.NavOptionsBuilder.() -> Unit>()) }

        composeTestRule.onNodeWithText("View Categories").performClick()
        verify { navController.navigate("transaction_list?initialTab=1", any<androidx.navigation.NavOptionsBuilder.() -> Unit>()) }
    }

    @Test
    fun auroraSimulatorsCard_dispatchesNavigation() {
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                AuroraSimulatorsCard(navController = navController)
            }
        }

        composeTestRule.onNodeWithText("Financial Simulators").assertIsDisplayed()

        composeTestRule.onNodeWithTag("btn_monthly_simulator").performClick()
        verify { navController.navigate("what_if_simulator") }

        composeTestRule.onNodeWithTag("btn_annual_simulator").performClick()
        verify { navController.navigate("annual_simulator") }
    }

    private fun renderAccountsCarousel(
        accounts: List<AccountWithBalance>,
        metrics: Map<Int, CreditCardMetrics>,
        isPrivacyModeEnabled: Boolean = false,
    ) {
        composeTestRule.setContent {
            PersonalFinanceAppTheme(isPrivacyModeEnabled = isPrivacyModeEnabled) {
                AccountsCarouselCard(
                    accounts = accounts,
                    creditCardMetrics = metrics,
                    navController = navController,
                )
            }
        }
    }

    private fun fakeCreditCardMetrics(
        creditLimit: Double?,
        currentCycleSpend: Double,
        currentCycleUnbilled: Double,
        availableLimit: Double?,
        utilizationPercentage: Float?,
        daysRemainingInCycle: Int,
    ) = CreditCardMetrics(
        creditLimit = creditLimit,
        billingCycleDay = 15,
        currentCycleSpend = currentCycleSpend,
        availableLimit = availableLimit,
        utilizationPercentage = utilizationPercentage,
        cycleStartDate = 1000L,
        cycleEndDate = 2000L,
        daysRemainingInCycle = daysRemainingInCycle,
        currentCycleUnbilled = currentCycleUnbilled,
    )

    private fun fakeAccount(
        id: Int,
        name: String,
        type: String = "Savings",
        limit: Double? = null,
        balance: Double = 0.0,
    ) = AccountWithBalance(
        account = Account(id = id, name = name, type = type, creditLimit = limit),
        balance = balance,
    )

    private fun fakeBudget(
        id: Int,
        category: String,
        amount: Double,
        spent: Double,
    ) = BudgetWithSpending(
        budget = Budget(id = id, categoryName = category, amount = amount, month = 11, year = 2026),
        spent = spent,
        iconKey = "groceries",
        colorKey = "green",
    )

    private fun fakeTransaction(
        id: Int,
        description: String,
        category: String,
    ) = TransactionDetails(
        transaction =
            Transaction(
                id = id,
                description = description,
                categoryId = 1,
                amount = 350.0,
                date = System.currentTimeMillis(),
                accountId = 1,
                notes = null,
                transactionType = TransactionType.EXPENSE,
            ),
        images = emptyList(),
        accountName = "HDFC Bank",
        categoryName = category,
        categoryIconKey = "restaurant",
        categoryColorKey = "orange",
        tagNames = null,
    )
}
