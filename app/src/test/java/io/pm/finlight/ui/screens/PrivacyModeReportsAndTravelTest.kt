package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.pm.finlight.CategorySpending
import io.pm.finlight.FinancialSummary
import io.pm.finlight.MerchantRenameRule
import io.pm.finlight.MerchantSpendingSummary
import io.pm.finlight.MonthlySummaryItem
import io.pm.finlight.TestApplication
import io.pm.finlight.TransactionType
import io.pm.finlight.TripType
import io.pm.finlight.data.db.dao.TripWithStats
import io.pm.finlight.data.model.SpendingAnalysisItem
import io.pm.finlight.data.model.TimePeriod
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.ui.MASKED_CURRENCY
import io.pm.finlight.ui.assertTextCount
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.privacyTestDetails
import io.pm.finlight.ui.privacyTestTransaction
import io.pm.finlight.ui.setThemedContent
import io.pm.finlight.ui.viewmodel.AnalysisUiState
import io.pm.finlight.ui.viewmodel.AnalysisViewModel
import io.pm.finlight.ui.viewmodel.CurrencyViewModel
import io.pm.finlight.ui.viewmodel.HistoricTripsViewModel
import io.pm.finlight.ui.viewmodel.MonthlyBreakdown
import io.pm.finlight.ui.viewmodel.SearchUiState
import io.pm.finlight.ui.viewmodel.SearchViewModel
import io.pm.finlight.ui.viewmodel.TimePeriodReportViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class PrivacyModeReportsAndTravelTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val navController: NavController = mockk(relaxed = true)

    private val sampleTrip =
        TripWithStats(
            tripId = 1,
            tripName = "Goa Trip",
            startDate = 1700000000000L,
            endDate = 1700400000000L,
            totalSpend = 18500.5,
            transactionCount = 4,
            tagId = 10,
            tripType = TripType.DOMESTIC,
            currencyCode = null,
            conversionRate = null,
        )

    @After
    fun tearDown() {
        ServiceLocator.reset()
    }

    private fun renderTall(
        isPrivacyModeEnabled: Boolean,
        content: @Composable () -> Unit,
    ) {
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            Box(modifier = Modifier.requiredSize(width = 420.dp, height = 2400.dp)) { content() }
        }
    }

    private fun renderTimePeriodReport(isPrivacyModeEnabled: Boolean) {
        val reportVm =
            mockk<TimePeriodReportViewModel>(relaxed = true) {
                every { selectedDate } returns MutableStateFlow(Calendar.getInstance())
                every { transactionsForPeriod } returns MutableStateFlow(emptyList())
                every { chartData } returns MutableStateFlow(null)
                every { insights } returns MutableStateFlow(null)
                every { monthlyConsistencyData } returns MutableStateFlow(emptyList())
                every { yearlyConsistencyData } returns MutableStateFlow(emptyList())
                every { consistencyStats } returns MutableStateFlow(mockk(relaxed = true))
                every { totalExpenses } returns MutableStateFlow(45000L)
                every { totalIncome } returns MutableStateFlow(90000L)
                every { monthlyAverageExpenses } returns MutableStateFlow(3750.0)
                every { monthlyAverageIncome } returns MutableStateFlow(7500.0)
                every { yearlyMonthlyBreakdown } returns
                    MutableStateFlow(
                        listOf(
                            MonthlyBreakdown(
                                monthKey = "2026-11",
                                monthName = "November",
                                income = 82000.0,
                                expenses = 31000.0,
                                isIncomeExcluded = false,
                                isExpenseExcluded = false,
                            ),
                        ),
                    )
            }
        ServiceLocator.setTimePeriodReportViewModel(reportVm)
        renderTall(isPrivacyModeEnabled) {
            TimePeriodReportScreen(
                navController = navController,
                timePeriod = TimePeriod.YEARLY,
                transactionViewModel = mockk(relaxed = true),
            )
        }
        composeTestRule.onNodeWithText("Manage Outlier Months").performClick()
    }

    private fun renderAnalysis(isPrivacyModeEnabled: Boolean) {
        val state =
            AnalysisUiState(
                analysisItems =
                    listOf(
                        SpendingAnalysisItem(
                            dimensionId = "1",
                            dimensionName = "Dining",
                            totalAmount = 4250.75,
                            transactionCount = 3,
                        ),
                    ),
                totalSpending = 14250.0,
                isLoading = false,
            )
        val analysisVm =
            mockk<AnalysisViewModel>(relaxed = true) {
                every { uiState } returns MutableStateFlow(state)
            }
        ServiceLocator.setAnalysisViewModel(analysisVm)
        renderTall(isPrivacyModeEnabled) {
            AnalysisScreen(navController = navController)
        }
    }

    private fun renderSearch(
        isPrivacyModeEnabled: Boolean,
        isDrilldown: Boolean,
    ) {
        val tx = privacyTestDetails(privacyTestTransaction(amount = 3450.25))
        val state =
            SearchUiState(
                keyword = if (isDrilldown) "Swiggy" else "",
                displayDate = if (isDrilldown) null else "15 Nov, 2026",
                isDrilldown = isDrilldown,
            )
        val searchVm =
            mockk<SearchViewModel>(relaxed = true) {
                every { uiState } returns MutableStateFlow(state)
                every { daySummary } returns MutableStateFlow(FinancialSummary(totalIncome = 12000.0, totalExpenses = 4500.0))
                every { searchResults } returns MutableStateFlow(if (isDrilldown) listOf(tx) else emptyList())
            }
        renderTall(isPrivacyModeEnabled) {
            SearchScreen(
                navController = navController,
                searchViewModel = searchVm,
                transactionViewModel = mockk(relaxed = true),
                focusSearch = false,
                expandFilters = false,
                safeToSpend = if (isDrilldown) null else 2800L,
            )
        }
    }

    private fun renderCategoryAndMerchantCards(isPrivacyModeEnabled: Boolean) {
        renderTall(isPrivacyModeEnabled) {
            Column {
                CategorySpendingCard(CategorySpending("Food", 3210.5, null, null), totalSpending = 5000.0, onClick = {})
                MerchantSpendingCard(MerchantSpendingSummary("Swiggy", 1890.25, 4), onClick = {})
            }
        }
    }

    private fun renderIncomeHeader(isPrivacyModeEnabled: Boolean) {
        val cal = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 1) }
        val summaries = listOf(MonthlySummaryItem(cal, 19400.0))
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            IncomeHeader(
                selectedMonth = cal,
                monthlySummaries = summaries,
                totalIncome = 55000L,
                onMonthSelected = {},
                isPrivacyModeEnabled = isPrivacyModeEnabled,
            )
        }
        composeTestRule.onNodeWithText("November 2026").performClick()
    }

    private fun setupTripViewModels() {
        val historicVm =
            mockk<HistoricTripsViewModel>(relaxed = true) {
                every { historicTrips } returns MutableStateFlow(listOf(sampleTrip))
                every { uiEvent } returns emptyFlow()
            }
        ServiceLocator.setHistoricTripsViewModel(historicVm)
    }

    private fun renderCurrencyTravel(isPrivacyModeEnabled: Boolean) {
        val currencyVm =
            mockk<CurrencyViewModel>(relaxed = true) {
                every { homeCurrency } returns MutableStateFlow("INR")
                every { travelModeSettings } returns MutableStateFlow(null)
                every { tripToEdit } returns MutableStateFlow(null)
                every { allTags } returns MutableStateFlow(emptyList())
                every { historicTrips } returns MutableStateFlow(listOf(sampleTrip))
                every { uiEvent } returns emptyFlow()
            }
        renderTall(isPrivacyModeEnabled) {
            CurrencyTravelScreen(navController = navController, tripId = null, viewModel = currencyVm)
        }
    }

    private fun renderImpactedSheet(isPrivacyModeEnabled: Boolean) {
        val rule = MerchantRenameRule(originalName = "SWIGGY INDIA", newName = "Swiggy")
        val txs =
            listOf(
                privacyTestDetails(privacyTestTransaction(id = 1, description = "Swiggy", amount = 640.5, type = TransactionType.EXPENSE)),
                privacyTestDetails(privacyTestTransaction(id = 2, description = "Refund", amount = 210.0, type = TransactionType.INCOME)),
            )
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            ImpactedTransactionsSheet(
                rule = rule,
                transactions = txs,
                onDismiss = {},
                onTransactionClick = {},
                onSyncAll = {},
            )
        }
    }

    @Test
    fun timePeriodReport_privacyDisabled_rendersOutlierAmounts() {
        renderTimePeriodReport(isPrivacyModeEnabled = false)
        composeTestRule.onNodeWithText("₹82,000").assertExists()
        composeTestRule.onNodeWithText("₹31,000").assertExists()
    }

    @Test
    fun timePeriodReport_privacyEnabled_masksOutlierAmounts() {
        renderTimePeriodReport(isPrivacyModeEnabled = true)
        composeTestRule.assertTextsAbsent("90,000", "45,000", "82,000", "31,000", "7,500", "3,750")
        composeTestRule.assertTextCount(MASKED_CURRENCY, 4)
        composeTestRule.assertTextCount("Avg: $MASKED_CURRENCY/mo", 2)
    }

    @Test
    fun categoryAndMerchantCards_privacyDisabled_renderTwoDecimals() {
        renderCategoryAndMerchantCards(isPrivacyModeEnabled = false)
        composeTestRule.onNodeWithText("₹3,210.50").assertExists()
        composeTestRule.onNodeWithText("₹1,890.25").assertExists()
    }

    @Test
    fun categoryAndMerchantCards_privacyEnabled_maskAmounts() {
        renderCategoryAndMerchantCards(isPrivacyModeEnabled = true)
        composeTestRule.assertTextsAbsent("3,210.50", "1,890.25")
        composeTestRule.assertTextCount(MASKED_CURRENCY, 2)
    }

    @Test
    fun analysisScreen_privacyDisabled_rendersHeroAndItems() {
        renderAnalysis(isPrivacyModeEnabled = false)
        composeTestRule.onNodeWithText("₹14,250").assertExists()
        composeTestRule.onNodeWithText("₹4,250.75").assertExists()
    }

    @Test
    fun analysisScreen_privacyEnabled_masksHeroAndItems() {
        renderAnalysis(isPrivacyModeEnabled = true)
        composeTestRule.assertTextsAbsent("14,250", "4,250.75")
        composeTestRule.assertTextCount(MASKED_CURRENCY, 2)
    }

    @Test
    fun searchScreen_daySummary_privacyDisabled_rendersAmounts() {
        renderSearch(isPrivacyModeEnabled = false, isDrilldown = false)
        composeTestRule.onNodeWithText("₹2,800").assertExists()
        composeTestRule.onNodeWithText("₹12,000").assertExists()
        composeTestRule.onNodeWithText("₹4,500").assertExists()
    }

    @Test
    fun searchScreen_daySummary_privacyEnabled_masksAmounts() {
        renderSearch(isPrivacyModeEnabled = true, isDrilldown = false)
        composeTestRule.assertTextsAbsent("2,800", "12,000", "4,500")
        composeTestRule.assertTextCount(MASKED_CURRENCY, 3)
    }

    @Test
    fun searchScreen_drilldown_privacyDisabled_rendersTotal() {
        renderSearch(isPrivacyModeEnabled = false, isDrilldown = true)
        composeTestRule.assertTextCount("₹3,450.25", 2)
    }

    @Test
    fun searchScreen_drilldown_privacyEnabled_masksTotal() {
        renderSearch(isPrivacyModeEnabled = true, isDrilldown = true)
        composeTestRule.assertTextsAbsent("3,450.25")
        composeTestRule.assertTextCount(MASKED_CURRENCY, 2)
    }

    @Test
    fun incomeHeader_monthScroller_privacyDisabled_rendersSpend() {
        renderIncomeHeader(isPrivacyModeEnabled = false)
        composeTestRule.onNodeWithText("₹19,400").assertExists()
        composeTestRule.onNodeWithText("₹55,000").assertExists()
    }

    @Test
    fun incomeHeader_monthScroller_privacyEnabled_masksSpend() {
        renderIncomeHeader(isPrivacyModeEnabled = true)
        composeTestRule.assertTextsAbsent("19,400", "55,000")
        composeTestRule.assertTextCount(MASKED_CURRENCY, 2)
    }

    @Test
    fun tripDetailScreen_privacyDisabled_rendersTotalSpend() {
        composeTestRule.setThemedContent(isPrivacyModeEnabled = false) {
            TripDetailHeader(trip = sampleTrip)
        }
        composeTestRule.onNodeWithText("₹18,500.50").assertExists()
    }

    @Test
    fun tripDetailScreen_privacyEnabled_masksTotalSpend() {
        composeTestRule.setThemedContent(isPrivacyModeEnabled = true) {
            TripDetailHeader(trip = sampleTrip)
        }
        composeTestRule.assertTextsAbsent("18,500.50")
        composeTestRule.assertTextCount(MASKED_CURRENCY, 1)
    }

    @Test
    fun travelHistoryScreen_privacyDisabled_rendersTotalSpend() {
        setupTripViewModels()
        renderTall(isPrivacyModeEnabled = false) {
            TravelHistoryScreen(navController = navController)
        }
        composeTestRule.onNodeWithText("₹18,500.50").assertExists()
    }

    @Test
    fun travelHistoryScreen_privacyEnabled_masksTotalSpend() {
        setupTripViewModels()
        renderTall(isPrivacyModeEnabled = true) {
            TravelHistoryScreen(navController = navController)
        }
        composeTestRule.assertTextsAbsent("18,500.50")
        composeTestRule.assertTextCount(MASKED_CURRENCY, 1)
    }

    @Test
    fun currencyTravelScreen_privacyDisabled_rendersTotalSpend() {
        renderCurrencyTravel(isPrivacyModeEnabled = false)
        composeTestRule.onNodeWithText("₹18,500.50").assertExists()
    }

    @Test
    fun currencyTravelScreen_privacyEnabled_masksTotalSpend() {
        renderCurrencyTravel(isPrivacyModeEnabled = true)
        composeTestRule.assertTextsAbsent("18,500.50")
        composeTestRule.assertTextCount(MASKED_CURRENCY, 1)
    }

    @Test
    fun manageMerchantRules_impactedSheet_privacyDisabled_rendersSignedAmounts() {
        renderImpactedSheet(isPrivacyModeEnabled = false)
        composeTestRule.onNodeWithText("-₹640.50").assertExists()
        composeTestRule.onNodeWithText("+₹210.00").assertExists()
    }

    @Test
    fun manageMerchantRules_impactedSheet_privacyEnabled_masksSignedAmounts() {
        renderImpactedSheet(isPrivacyModeEnabled = true)
        composeTestRule.assertTextsAbsent("640.50", "210.00")
        composeTestRule.assertTextCount("-$MASKED_CURRENCY", 1)
        composeTestRule.assertTextCount("+$MASKED_CURRENCY", 1)
    }
}
