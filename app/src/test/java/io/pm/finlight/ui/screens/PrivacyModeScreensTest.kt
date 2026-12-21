package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.pm.finlight.Budget
import io.pm.finlight.BudgetWithSpending
import io.pm.finlight.MonthlySummaryItem
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionType
import io.pm.finlight.ui.components.MergeSuggestionCard
import io.pm.finlight.ui.components.ReviewMergeBottomSheet
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import io.pm.finlight.ui.viewmodel.BudgetViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.text.NumberFormat
import java.util.Calendar
import java.util.Locale

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class PrivacyModeScreensTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val navController: NavController = mockk(relaxed = true)

    private fun renderBudgetScreen(
        isPrivacyModeEnabled: Boolean,
        overallBudget: Float?,
        categories: List<BudgetWithSpending> = emptyList(),
        monthBudgets: List<Pair<Calendar, Float?>> = listOf(Calendar.getInstance() to overallBudget),
        isAnnualScreen: Boolean = false,
    ) {
        val mockVm: BudgetViewModel =
            mockk(relaxed = true) {
                every { budgetsForSelectedMonth } returns MutableStateFlow(categories)
                every { overallBudgetForSelectedMonth } returns MutableStateFlow(overallBudget)
                every { totalSpendingForSelectedMonth } returns MutableStateFlow(4000L)
                every { selectedMonth } returns MutableStateFlow(monthBudgets.first().first)
                every { monthlySummaries } returns MutableStateFlow(monthBudgets)
                every { annualOverallSummary } returns MutableStateFlow(BudgetViewModel.AnnualOverallSummary(120000f, 2))
                every { annualCategorySummaries } returns
                    MutableStateFlow(listOf(BudgetViewModel.AnnualCategorySummary("Food", 36000.0, 1, null, null)))
                every { selectedPlanningYear } returns MutableStateFlow(2026)
            }
        composeTestRule.setContent {
            PersonalFinanceAppTheme(isPrivacyModeEnabled = isPrivacyModeEnabled) {
                if (isAnnualScreen) {
                    AnnualBudgetPlanningScreen(navController = navController, viewModel = mockVm)
                } else {
                    BudgetScreen(navController = navController, viewModel = mockVm)
                }
            }
        }
    }

    private fun renderMonthlyHeader(isPrivacyModeEnabled: Boolean) {
        val cal = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 1) }
        composeTestRule.setContent {
            PersonalFinanceAppTheme(isPrivacyModeEnabled = isPrivacyModeEnabled) {
                MonthlySummaryHeader(
                    selectedMonth = cal,
                    monthlySummaries = listOf(MonthlySummaryItem(cal, 25000.0)),
                    totalSpent = 25000L,
                    totalIncome = 60000L,
                    budget = 30000f,
                    onMonthSelected = {},
                    isPrivacyModeEnabled = isPrivacyModeEnabled,
                )
            }
        }
    }

    private fun renderMergeSheet(isPrivacyModeEnabled: Boolean) {
        val txns = listOf(sampleTxn(1, "Coffee", 150.0), sampleTxn(2, "Snacks", 250.0))
        composeTestRule.setContent {
            PersonalFinanceAppTheme(isPrivacyModeEnabled = isPrivacyModeEnabled) {
                ReviewMergeBottomSheet(
                    selectedTransactions = txns,
                    anchorTransactionId = 1,
                    categories = emptyList(),
                    onAnchorSelected = {},
                    onSaveAnchorDetails = { _, _, _ -> },
                    onConfirm = {},
                    onCancel = {},
                )
            }
        }
    }

    private fun renderMergeSuggestion(isPrivacyModeEnabled: Boolean) {
        composeTestRule.setContent {
            PersonalFinanceAppTheme(isPrivacyModeEnabled = isPrivacyModeEnabled) {
                MergeSuggestionCard(
                    suggestion = sampleTxn(1, "Uber", 200.0) to listOf(sampleTxn(2, "Uber", 100.0)),
                    onMerge = {},
                    onDismiss = {},
                )
            }
        }
    }

    private fun sampleTxn(
        id: Int,
        desc: String,
        amount: Double,
    ) = TransactionDetails(
        transaction =
            Transaction(
                id = id,
                description = desc,
                amount = amount,
                date = 1729500000000L,
                accountId = 1,
                categoryId = 1,
                transactionType = TransactionType.EXPENSE,
                notes = null,
            ),
        accountName = "HDFC Bank",
        images = emptyList(),
        categoryName = "Food",
        categoryIconKey = null,
        categoryColorKey = null,
        tagNames = null,
    )

    private fun sampleCategoryBudget() =
        BudgetWithSpending(
            budget = Budget(id = 1, categoryName = "Food", amount = 5000.0, month = 11, year = 2026),
            spent = 1200.0,
            iconKey = null,
            colorKey = null,
        )

    @Test
    fun budgetScreen_privacyModeEnabled_masksAllAmountsAndTabs() {
        val cal1 = Calendar.getInstance().apply { set(2026, Calendar.OCTOBER, 1) }
        val cal2 = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 1) }

        renderBudgetScreen(
            isPrivacyModeEnabled = true,
            overallBudget = 10000f,
            categories = listOf(sampleCategoryBudget()),
            monthBudgets = listOf(cal1 to null, cal2 to 10000f),
        )

        composeTestRule.onNodeWithText("Spent: ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithText("Budget: ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Show month selector").performClick()
        composeTestRule.onNodeWithText("Not Set").assertIsDisplayed()
        composeTestRule.onNodeWithTag("budget_lazy_column").performScrollToNode(hasText("Food"))
        composeTestRule.onNodeWithText("of ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹6,000").assertDoesNotExist()
        composeTestRule.onNodeWithText("of ₹5,000", substring = true).assertDoesNotExist()
        assertEquals(6, composeTestRule.onAllNodesWithContentDescription("Hidden balance", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun budgetScreen_privacyModeDisabled_showsUnmaskedAmounts() {
        renderBudgetScreen(
            isPrivacyModeEnabled = false,
            overallBudget = 10000f,
            categories = listOf(sampleCategoryBudget()),
        )

        composeTestRule.onNodeWithText("₹6,000").assertIsDisplayed()
        composeTestRule.onNodeWithText("Spent: ₹4,000").assertIsDisplayed()
        composeTestRule.onNodeWithText("Budget: ₹10,000").assertIsDisplayed()
        composeTestRule.onNodeWithTag("budget_lazy_column").performScrollToNode(hasText("Food"))
        composeTestRule.onNodeWithText("of ₹5,000").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Hidden balance", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun budgetScreen_nullOverallBudget_preservesNotSetLabelEvenInPrivacyMode() {
        renderBudgetScreen(isPrivacyModeEnabled = true, overallBudget = null)

        composeTestRule.onNodeWithText("Not Set").assertIsDisplayed()
        composeTestRule.onNodeWithText("Budget: Not Set").assertIsDisplayed()
        composeTestRule.onNodeWithText("Spent: ₹ ****").assertIsDisplayed()
    }

    @Test
    fun annualBudgetPlanningScreen_masksWhenPrivacyEnabledAndShowsWhenDisabled() {
        val expectedOverall =
            NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN")).apply {
                maximumFractionDigits = 0
            }.format(120000f)
        renderBudgetScreen(isPrivacyModeEnabled = true, overallBudget = 10000f, isAnnualScreen = true)
        composeTestRule.onNodeWithText(expectedOverall).assertDoesNotExist()
        composeTestRule.onNodeWithText("₹36,000").assertDoesNotExist()
        assertEquals(2, composeTestRule.onAllNodesWithContentDescription("Hidden balance", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun annualBudgetPlanningScreen_privacyModeDisabled_showsUnmaskedTotals() {
        val expectedOverall =
            NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN")).apply {
                maximumFractionDigits = 0
            }.format(120000f)
        renderBudgetScreen(isPrivacyModeEnabled = false, overallBudget = 10000f, isAnnualScreen = true)
        composeTestRule.onNodeWithText(expectedOverall).assertIsDisplayed()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Food"))
        composeTestRule.onNodeWithText("₹36,000").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Hidden balance", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun transactionListMonthlySummaryHeader_privacyModeEnabled_masksMonthTabs() {
        renderMonthlyHeader(isPrivacyModeEnabled = true)
        composeTestRule.onNodeWithContentDescription("Show month selector").performClick()
        composeTestRule.onNodeWithText("₹25K").assertDoesNotExist()
        assertEquals(5, composeTestRule.onAllNodesWithContentDescription("Hidden balance", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun transactionListMonthlySummaryHeader_privacyModeDisabled_showsLakhsInMonthTabs() {
        renderMonthlyHeader(isPrivacyModeEnabled = false)
        composeTestRule.onNodeWithContentDescription("Show month selector").performClick()
        composeTestRule.onNodeWithText("₹25K").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Hidden balance", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun mergeComponents_privacyModeEnabled_masksNetTotalsAndItemAmounts() {
        renderMergeSheet(isPrivacyModeEnabled = true)
        composeTestRule.onNodeWithText("Net Result: ₹ **** (Expense)").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Net Result: hidden balance (Expense)").assertIsDisplayed()
        composeTestRule.onNodeWithText("400", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("150", substring = true).assertDoesNotExist()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Snacks"))
        composeTestRule.onNodeWithText("250", substring = true).assertDoesNotExist()
        assertEquals(2, composeTestRule.onAllNodesWithContentDescription("Hidden balance", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun mergeComponents_privacyModeDisabled_showsFormattedTotals() {
        renderMergeSheet(isPrivacyModeEnabled = false)
        composeTestRule.onNodeWithText("Net Result: ₹400.00 (Expense)").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹150.00").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Hidden balance", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun mergeSuggestionCard_privacyModeEnabled_masksButtonAmount() {
        renderMergeSuggestion(isPrivacyModeEnabled = true)
        composeTestRule.onNodeWithText("Merge for a total of ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithText("300", substring = true).assertDoesNotExist()
        assertEquals(
            listOf("Merge for a total of hidden balance"),
            composeTestRule.onNodeWithTag("merge_button")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    fun mergeSuggestionCard_privacyModeDisabled_showsFormattedTotal() {
        renderMergeSuggestion(isPrivacyModeEnabled = false)
        composeTestRule.onNodeWithText("Merge for a total of ₹300.00").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Hidden balance", useUnmergedTree = true).assertDoesNotExist()
        assertNull(
            composeTestRule.onNodeWithTag("merge_button")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.ContentDescription),
        )
    }
}
