// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/ui/screens/DashboardScreen.kt
// REASON: FIX - Updated `DashboardScreen` to pass the required `year` parameter
// to `ConsistencyCalendar`. The year is derived from the `yearlyConsistencyData`
// or defaults to the current year. This fixes the build error.
// =================================================================================
package io.pm.finlight.ui.screens

import android.widget.Toast
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import io.pm.finlight.*
import io.pm.finlight.ui.components.*
import io.pm.finlight.ui.components.dashboard.AccountsCarouselCard
import io.pm.finlight.ui.components.dashboard.AuroraQuickActionsCard
import io.pm.finlight.ui.components.dashboard.AuroraRecentTransactionsCard
import io.pm.finlight.ui.components.dashboard.AuroraSimulatorsCard
import io.pm.finlight.ui.components.dashboard.BudgetWatchCard
import io.pm.finlight.ui.components.dashboard.DashboardHeroCard
import io.pm.finlight.ui.screens.recurring.RecurringSuggestionsCard
import io.pm.finlight.ui.screens.recurring.UpcomingPaymentsCard
import io.pm.finlight.ui.viewmodel.AccountViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Calendar

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    navController: NavController,
    dashboardViewModel: DashboardViewModel,
    transactionViewModel: TransactionViewModel,
    accountViewModel: AccountViewModel? = null,
) {
    val visibleCards by dashboardViewModel.visibleCards.collectAsState()
    val yearlyConsistencyData by dashboardViewModel.yearlyConsistencyData.collectAsState()
    val budgetHealthSummary by dashboardViewModel.budgetHealthSummary.collectAsState()
    val isPrivacyModeEnabled by dashboardViewModel.privacyModeEnabled.collectAsState()
    val creditCardMetrics by (accountViewModel?.creditCardMetrics ?: MutableStateFlow(emptyMap())).collectAsState()

    // --- NEW: Collect state for the summary card ---
    val showLastMonthSummary by dashboardViewModel.showLastMonthSummaryCard.collectAsState()
    val lastMonthSummary by dashboardViewModel.lastMonthSummary.collectAsState()

    // --- NEW: Collect state for the merge suggestion ---
    val mergeSuggestion by dashboardViewModel.mergeSuggestion.collectAsState()

    LaunchedEffect(Unit) {
        dashboardViewModel.refreshBudgetSummary()
    }

    val context = LocalContext.current
    LaunchedEffect(Unit) {
        dashboardViewModel.uiEvent.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.testTag("dashboard_lazy_column"),
    ) {
        // Always render the hero card first if it's visible.
        val heroCard = visibleCards.find { it == DashboardCardType.HERO_BUDGET }
        if (heroCard != null) {
            item(key = heroCard.name) {
                DashboardCard(
                    cardType = heroCard,
                    navController = navController,
                    dashboardViewModel = dashboardViewModel,
                    transactionViewModel = transactionViewModel,
                    creditCardMetrics = creditCardMetrics,
                    yearlyConsistencyData = yearlyConsistencyData,
                    budgetHealthSummary = budgetHealthSummary,
                    isPrivacyModeEnabled = isPrivacyModeEnabled,
                )
            }
        }

        // --- NEW: Conditionally display the Merge Suggestion card ---
        if (mergeSuggestion != null) {
            item(key = "merge_suggestion_card") {
                MergeSuggestionCard(
                    suggestion = mergeSuggestion!!,
                    onMerge = {
                        val childIds = mergeSuggestion!!.second.map { it.transaction.id }
                        dashboardViewModel.executeMerge(mergeSuggestion!!.first.transaction.id, childIds)
                    },
                    onDismiss = {
                        val childIds = mergeSuggestion!!.second.map { it.transaction.id }
                        dashboardViewModel.dismissMergeSuggestion(childIds)
                    }
                )
            }
        }

        // Conditionally display the summary card right after the hero card.
        if (showLastMonthSummary && lastMonthSummary != null) {
            item(key = "last_month_summary_card") {
                LastMonthSummaryCard(
                    summary = lastMonthSummary!!,
                    navController = navController,
                    onDismiss = { dashboardViewModel.dismissLastMonthSummaryCard() },
                )
            }
        }

        // Render the rest of the cards, excluding the hero card which is already rendered.
        val otherCards = visibleCards.filter { it != DashboardCardType.HERO_BUDGET }
        items(otherCards, key = { it.name }) { cardType ->
            Box(modifier = Modifier.animateItemPlacement(animationSpec = spring())) {
                DashboardCard(
                    cardType = cardType,
                    navController = navController,
                    dashboardViewModel = dashboardViewModel,
                    transactionViewModel = transactionViewModel,
                    creditCardMetrics = creditCardMetrics,
                    yearlyConsistencyData = yearlyConsistencyData,
                    budgetHealthSummary = budgetHealthSummary,
                    isPrivacyModeEnabled = isPrivacyModeEnabled,
                )
            }
        }
    }
}

@Composable
private fun DashboardCard(
    cardType: DashboardCardType,
    navController: NavController,
    dashboardViewModel: DashboardViewModel,
    transactionViewModel: TransactionViewModel,
    creditCardMetrics: Map<Int, CreditCardMetrics> = emptyMap(),
    yearlyConsistencyData: List<CalendarDayStatus>,
    budgetHealthSummary: String,
    isPrivacyModeEnabled: Boolean,
) {
    val monthlyIncome by dashboardViewModel.monthlyIncome.collectAsState()
    val monthlyExpenses by dashboardViewModel.monthlyExpenses.collectAsState()
    val overallBudget by dashboardViewModel.overallMonthlyBudget.collectAsState()
    val recentTransactions by dashboardViewModel.recentTransactions.collectAsState()
    val accountsSummary by dashboardViewModel.accountsSummary.collectAsState()
    val safeToSpendPerDay by dashboardViewModel.safeToSpendPerDay.collectAsState()
    val budgetStatus by dashboardViewModel.budgetStatus.collectAsState()
    val amountRemaining by dashboardViewModel.amountRemaining.collectAsState()
    val monthYear = dashboardViewModel.monthYear

    when (cardType) {
        DashboardCardType.HERO_BUDGET ->
            DashboardHeroCard(
                totalBudget = overallBudget,
                amountSpent = monthlyExpenses,
                amountRemaining = amountRemaining,
                income = monthlyIncome,
                safeToSpend = safeToSpendPerDay,
                navController = navController,
                monthYear = monthYear,
                budgetHealthSummary = budgetHealthSummary,
                isPrivacyModeEnabled = isPrivacyModeEnabled,
            )
        DashboardCardType.QUICK_ACTIONS -> AuroraQuickActionsCard(navController = navController)
        DashboardCardType.RECENT_TRANSACTIONS ->
            AuroraRecentTransactionsCard(
                transactions = recentTransactions,
                navController = navController,
                onCategoryClick = { transactionViewModel.requestCategoryChange(it) },
            )
        DashboardCardType.ACCOUNTS_CAROUSEL ->
            AccountsCarouselCard(
                accounts = accountsSummary,
                creditCardMetrics = creditCardMetrics,
                navController = navController,
            )
        DashboardCardType.BUDGET_WATCH ->
            BudgetWatchCard(
                budgetStatus = budgetStatus,
                navController = navController,
            )
        DashboardCardType.SPENDING_CONSISTENCY -> {
            GlassPanel {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        "Yearly Spending Consistency",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (yearlyConsistencyData.isEmpty()) {
                        CircularProgressIndicator()
                    } else {
                        // FIX: Calculate year from data or default to current year
                        val year =
                            remember(yearlyConsistencyData) {
                                if (yearlyConsistencyData.isNotEmpty()) {
                                    val cal = Calendar.getInstance()
                                    cal.time = yearlyConsistencyData.first().date
                                    cal.get(Calendar.YEAR)
                                } else {
                                    Calendar.getInstance().get(Calendar.YEAR)
                                }
                            }

                        ConsistencyCalendar(
                            data = yearlyConsistencyData,
                            year = year,
                            onDayClick = { date ->
                                // FIX: Now passing safeToSpend argument to search_screen from dashboard calendar too.
                                val dayData =
                                    yearlyConsistencyData.find {
                                        val cal1 = Calendar.getInstance().apply { time = it.date }
                                        val cal2 = Calendar.getInstance().apply { time = date }
                                        cal1.get(Calendar.YEAR) == cal2.get(Calendar.YEAR) && cal1.get(Calendar.DAY_OF_YEAR) == cal2.get(Calendar.DAY_OF_YEAR)
                                    }
                                val safeToSpend = dayData?.safeToSpend ?: 0L
                                navController.navigate("search_screen?date=${date.time}&safeToSpend=$safeToSpend&focusSearch=false")
                            },
                        )
                    }
                }
            }
        }
        DashboardCardType.FINANCIAL_SIMULATORS -> AuroraSimulatorsCard(navController = navController)
        DashboardCardType.UPCOMING_PAYMENTS -> UpcomingPaymentsCard(navController = navController)
        DashboardCardType.RECURRING_SUGGESTIONS -> RecurringSuggestionsCard(navController = navController)
        DashboardCardType.SAVINGS_GOALS -> SavingsGoalsCard(navController = navController)
    }
}
