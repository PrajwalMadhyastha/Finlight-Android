// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/ui/viewmodel/DashboardViewModel.kt
// REASON: REFACTOR (Consistency) - The `yearlyConsistencyData` flow has been
// rewritten to use the new centralized `transactionRepository
// .getMonthlyConsistencyData` function. It now combines the data for all 12
// months of the current year, ensuring the dashboard heatmap uses the same
// "Monthly-First" logic as all other consistency views.
// FIX (Bug) - The old, buggy `generateYearlyConsistencyData` function has been
// completely removed, eliminating the data inconsistency and truncation bug.
//
// REASON: FIX (Consistency) - The `overallMonthlyBudget` collector is updated
// to handle the new nullable `Float?` from `SettingsRepository`. It now uses
// `map { (it ?: 0f).roundToLong() }`. This safely displays "₹0" in the hero card
// if no budget is set for the current month, preventing a crash.
//
// REASON: FIX (Flaky Test) - The `_summaryRefreshTrigger` is now a `Long`
// counter instead of a `System.currentTimeMillis()` timestamp. This fixes a
// race condition in unit tests where the trigger could be updated with the
// same millisecond value, preventing the StateFlow from emitting a new value
// and causing the test to time out.
// =================================================================================
package io.pm.finlight

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.pm.finlight.domain.usecase.GetMonthlyConsistencyDataUseCase
import io.pm.finlight.utils.DateUtils
import io.pm.finlight.utils.DefaultDispatcherProvider
import io.pm.finlight.utils.DispatcherProvider
import io.pm.finlight.utils.FormatUtils
import io.pm.finlight.utils.TimeProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToLong

import io.pm.finlight.domain.usecase.LinkedReimbursementAnchorMergeException
import io.pm.finlight.domain.usecase.LinkedReimbursementChildMergeException
import io.pm.finlight.domain.usecase.MergeTransactionsUseCase
import io.pm.finlight.domain.usecase.ReimbursedChildMergeException
import io.pm.finlight.domain.usecase.ReimbursedNetIncomeMergeException
import io.pm.finlight.domain.usecase.SplitOrPendingMergeException
import io.pm.finlight.ui.viewmodel.delegate.LINKED_REIMBURSEMENT_ANCHOR_MERGE_MESSAGE
import io.pm.finlight.ui.viewmodel.delegate.LINKED_REIMBURSEMENT_CHILD_MERGE_MESSAGE
import io.pm.finlight.ui.viewmodel.delegate.REIMBURSED_CHILD_MERGE_MESSAGE
import io.pm.finlight.ui.viewmodel.delegate.SPLIT_OR_PENDING_MERGE_MESSAGE
import io.pm.finlight.utils.SecureLog

data class ConsistencyStats(val goodDays: Int, val badDays: Int, val noSpendDays: Int, val noDataDays: Int)

data class LastMonthSummary(
    val totalIncome: Double,
    val totalExpenses: Double,
)

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModel(
    private val transactionRepository: ITransactionRepository,
    private val accountRepository: IAccountRepository,
    private val budgetRepository: IBudgetRepository,
    private val settingsRepository: ISettingsRepository,
    // Added dependency
    private val timeProvider: TimeProvider,
    private val recurringTransactionRepository: IRecurringTransactionRepository,
    private val getMonthlyConsistencyDataUseCase: GetMonthlyConsistencyDataUseCase,
    private val mergeTransactionsUseCase: MergeTransactionsUseCase,
    val dispatcherProvider: DispatcherProvider = DefaultDispatcherProvider(),
) : ViewModel() {
    val userName: StateFlow<String>
    val profilePictureUri: StateFlow<String?>

    val netWorth: StateFlow<Long>
    val monthlyIncome: StateFlow<Long>
    val monthlyExpenses: StateFlow<Long>
    val recentTransactions: StateFlow<List<TransactionDetails>>
    val budgetStatus: StateFlow<List<BudgetWithSpending>>
    val overallMonthlyBudget: StateFlow<Long>
    val amountRemaining: StateFlow<Long>
    val safeToSpendPerDay: StateFlow<Long>
    val accountsSummary: StateFlow<List<AccountWithBalance>>
    val monthYear: String

    val visibleCards: StateFlow<List<DashboardCardType>>
    val allCards: StateFlow<List<DashboardCardType>>

    private val _cardOrder = MutableStateFlow<List<DashboardCardType>>(emptyList())
    private val _visibleCardsSet = MutableStateFlow<Set<DashboardCardType>>(emptySet())

    val yearlyConsistencyData: StateFlow<List<CalendarDayStatus>>
    val budgetHealthSummary: StateFlow<String>

    // --- FIX: Use a counter instead of a timestamp to avoid race conditions in tests ---
    private val _summaryRefreshTrigger = MutableStateFlow(0L)

    private val _lastMonthSummary = MutableStateFlow<LastMonthSummary?>(null)
    val lastMonthSummary: StateFlow<LastMonthSummary?> = _lastMonthSummary.asStateFlow()

    private val _showLastMonthSummaryCard = MutableStateFlow(false)
    val showLastMonthSummaryCard: StateFlow<Boolean> = _showLastMonthSummaryCard.asStateFlow()

    /**
     * Exposes the projected scheduled [RecurringTransaction] rules due within the next 30-day window,
     * sorted in ascending order of their calculated next due date.
     *
     * Architectural Note:
     * - [upcomingPayments] provides rule-based schedule projections directly from [IRecurringTransactionRepository],
     *   gated by the recurring transactions feature flag.
     * - In contrast, [io.pm.finlight.ui.screens.recurring.UpcomingPaymentsCard] observes [io.pm.finlight.ui.viewmodel.PendingTransactionsViewModel.pendingTransactions],
     *   which manages the actionable lifecycle of materialized draft [Transaction] records ([TransactionStatus.PENDING])
     *   generated by [io.pm.finlight.workers.RecurringTransactionWorker] when a rule triggers.
     */
    val upcomingPayments: StateFlow<List<RecurringTransaction>>

    val privacyModeEnabled: StateFlow<Boolean>

    // Buffered so a send from executeMerge never suspends waiting for the screen to collect.
    private val _uiEvent = Channel<String>(Channel.UNLIMITED)

    /** One-off user messages (e.g. why a merge suggestion was refused), shown by the screen as a Toast. */
    val uiEvent: Flow<String> = _uiEvent.receiveAsFlow()

    // --- NEW: Smart Transaction Merge ---
    val mergeSuggestion: StateFlow<Pair<TransactionDetails, List<TransactionDetails>>?>

    init {
        userName =
            settingsRepository.getUserName()
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = "User",
                )

        profilePictureUri =
            settingsRepository.getProfilePictureUri()
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = null,
                )

        privacyModeEnabled =
            settingsRepository.getPrivacyModeEnabled()
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = false,
                )

        viewModelScope.launch {
            settingsRepository.getDashboardCardOrder().collect {
                _cardOrder.value = it
            }
        }
        viewModelScope.launch {
            settingsRepository.getDashboardVisibleCards().collect {
                _visibleCardsSet.value = it
            }
        }

        val isRecurringEnabled = settingsRepository.getRecurringTransactionsEnabled()

        allCards =
            combine(
                _cardOrder,
                isRecurringEnabled,
            ) { order, isRecurring ->
                if (isRecurring) {
                    order
                } else {
                    order.filter {
                        it != DashboardCardType.UPCOMING_PAYMENTS &&
                            it != DashboardCardType.RECURRING_SUGGESTIONS
                    }
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        visibleCards =
            combine(
                _cardOrder,
                _visibleCardsSet,
                isRecurringEnabled,
            ) { order, visible, isRecurring ->
                order.filter {
                    it in visible && (isRecurring || (it != DashboardCardType.UPCOMING_PAYMENTS && it != DashboardCardType.RECURRING_SUGGESTIONS))
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        val calendar = timeProvider.now()
        monthYear = FormatUtils.getFormatter("MMMM", Locale.getDefault()).format(calendar.time)

        checkForLastMonthSummary()

        val monthStart =
            (calendar.clone() as Calendar).apply {
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        val monthEnd =
            (calendar.clone() as Calendar).apply {
                add(Calendar.MONTH, 1)
                set(Calendar.DAY_OF_MONTH, 1)
                add(Calendar.DAY_OF_MONTH, -1)
                set(Calendar.HOUR_OF_DAY, 23)
                set(Calendar.MINUTE, 59)
                set(Calendar.SECOND, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis

        val financialSummaryFlow =
            transactionRepository.getFinancialSummaryForRangeFlow(monthStart, monthEnd)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

        monthlyIncome =
            financialSummaryFlow.map { (it?.totalIncome ?: 0.0).roundToLong() }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

        monthlyExpenses =
            financialSummaryFlow.map { (it?.totalExpenses ?: 0.0).roundToLong() }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

        val currentYear = calendar.get(Calendar.YEAR)
        val currentMonth = calendar.get(Calendar.MONTH) + 1

        overallMonthlyBudget =
            settingsRepository.getOverallBudgetForMonth(currentYear, currentMonth)
                // --- UPDATED: Handle nullable Float? and map null to 0f for this display ---
                .map { (it ?: 0f).roundToLong() }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

        amountRemaining =
            combine(overallMonthlyBudget, monthlyExpenses) { budget, expenses ->
                budget - expenses
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

        // --- NEW (Issue #105): Initialize flows for recurring cards ---
        upcomingPayments =
            combine(
                recurringTransactionRepository.getAll(),
                isRecurringEnabled,
            ) { rules, enabled ->
                if (!enabled) {
                    emptyList()
                } else {
                    val now = timeProvider.now().timeInMillis
                    rules.mapNotNull { rule ->
                        val nextDue =
                            if (rule.lastRunDate == null) {
                                rule.startDate
                            } else {
                                DateUtils.calculateNextDueDate(rule.lastRunDate, rule.recurrenceInterval)
                            }
                        val isExpired = rule.endDate != null && (now > rule.endDate || nextDue > rule.endDate)
                        if (!isExpired && nextDue in now..(now + 30L * 24 * 60 * 60 * 1000)) {
                            rule to nextDue
                        } else {
                            null
                        }
                    }.sortedBy { it.second }.map { it.first }
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        safeToSpendPerDay =
            amountRemaining.map { remaining ->
                val today = timeProvider.now()
                val lastDayOfMonth = today.getActualMaximum(Calendar.DAY_OF_MONTH)
                val remainingDays = (lastDayOfMonth - today.get(Calendar.DAY_OF_MONTH) + 1).coerceAtLeast(1)

                if (remaining > 0) (remaining.toDouble() / remainingDays).roundToLong() else 0L
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

        budgetHealthSummary =
            combine(
                monthlyExpenses,
                overallMonthlyBudget,
                _summaryRefreshTrigger,
            ) { expenses, budget, trigger ->
                Triple(expenses, budget, trigger)
            }.flatMapLatest { (expenses, budget) ->
                if (budget <= 0L) {
                    return@flatMapLatest flowOf("Set a budget to see insights")
                }

                flow {
                    // --- Spending Velocity & Forecasting Logic ---
                    val cal = timeProvider.now()
                    val lookbackPeriodDays = 3
                    val lookbackStartDate = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -lookbackPeriodDays) }.timeInMillis
                    val recentSpend = transactionRepository.getTotalExpensesSince(lookbackStartDate)
                    val spendingVelocity = if (lookbackPeriodDays > 0) recentSpend / lookbackPeriodDays.toDouble() else 0.0

                    val dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
                    val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
                    val daysLeft = (daysInMonth - dayOfMonth).coerceAtLeast(0)
                    val forecastedSpend = expenses + (spendingVelocity * daysLeft)

                    val percentOfMonthPassed = dayOfMonth.toFloat() / daysInMonth.toFloat()
                    val percentOfBudgetSpent = if (budget > 0) (expenses.toFloat() / budget.toFloat()) else 0f

                    val message =
                        when {
                            // Scenario C: Still Pacing High (High total spend AND high recent spend)
                            percentOfBudgetSpent > percentOfMonthPassed && forecastedSpend > budget -> {
                                listOf(
                                    "Pacing high this month",
                                    "Time to ease up on spending",
                                    "Still trending over budget",
                                    "Let's slow things down",
                                    "Watch the spending a bit",
                                    "Pacing is still high",
                                    "A bit too fast this month",
                                    "Time to pump the brakes",
                                    "Budget feeling the pressure",
                                    "Trending to overspend",
                                    "Ease up for a bit",
                                    "Spending's running hot",
                                ).random()
                            }
                            // Scenario D: Recently Slipped Up (OK total spend, but high recent spend)
                            percentOfBudgetSpent <= percentOfMonthPassed && forecastedSpend > budget -> {
                                listOf(
                                    "Spending picked up recently",
                                    "Careful, trending over",
                                    "Watch the recent spending",
                                    "Pace increased lately",
                                    "A recent slip-up",
                                    "Let's get back on track",
                                    "Trending high lately",
                                    "A small adjustment helps",
                                    "Avoid a spending spree",
                                    "Back on the brakes",
                                    "Recent uptick in spending",
                                    "Tighten up a bit",
                                ).random()
                            }
                            // Scenario A: Back on Track (High total spend, but low recent spend)
                            percentOfBudgetSpent > percentOfMonthPassed && forecastedSpend <= budget -> {
                                listOf(
                                    "Nice recovery! On pace now",
                                    "Spending slowed nicely",
                                    "Back on track!",
                                    "Great spending adjustment",
                                    "You've course-corrected!",
                                    "Well done reining it in",
                                    "Pacing is now under control",
                                    "Rest of month looks good",
                                    "Good save! Keep it up",
                                    "Back within your plan",
                                    "Perfect correction",
                                    "Nicely rebalanced",
                                ).random()
                            }
                            // Scenario B: Consistently Good
                            else -> {
                                listOf(
                                    "Excellent pacing!",
                                    "On track with room to spare",
                                    "Well within budget!",
                                    "Budget looking healthy",
                                    "Consistently great spending",
                                    "Keep this momentum going!",
                                    "Smooth sailing this month",
                                    "Building a nice buffer",
                                    "Perfectly on track",
                                    "Another great spending day",
                                    "Crushing it this month",
                                    "Budget in great shape",
                                ).random()
                            }
                        }
                    emit(message)
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "Monthly Budget")

        netWorth =
            accountRepository.accountsWithBalance.map { list ->
                list.sumOf { it.balance }.roundToLong()
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

        recentTransactions =
            transactionRepository.recentTransactions
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        mergeSuggestion =
            recentTransactions.map { transactionsDesc ->
                val transactions = transactionsDesc.reversed()
                for (i in 0 until transactions.size) {
                    val current = transactions[i]
                    if (!isMergeSuggestionCandidate(current.transaction)) continue

                    val matches = mutableListOf<TransactionDetails>()
                    for (j in i + 1 until transactions.size) {
                        val potentialMatch = transactions[j]
                        if (!isMergeSuggestionCandidate(potentialMatch.transaction)) continue

                        if (current.transaction.description == potentialMatch.transaction.description &&
                            current.transaction.accountId == potentialMatch.transaction.accountId &&
                            current.transaction.transactionType == potentialMatch.transaction.transactionType
                        ) {
                            if (Math.abs(current.transaction.date - potentialMatch.transaction.date) <= 3 * 60 * 60 * 1000L) {
                                matches.add(potentialMatch)
                            }
                        }
                    }
                    if (matches.isNotEmpty()) {
                        return@map Pair(current, matches)
                    }
                }
                null
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

        val yearMonthString = FormatUtils.getFormatter("yyyy-MM", Locale.getDefault()).format(calendar.time)
        budgetStatus =
            budgetRepository.getBudgetsForMonthWithSpending(yearMonthString, currentMonth, currentYear)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        accountsSummary =
            accountRepository.accountsWithBalance
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = emptyList(),
                )

        // --- REFACTORED: Use the new "Monthly-First" centralized logic ---
        yearlyConsistencyData =
            flow {
                val today = timeProvider.now()
                val year = today.get(Calendar.YEAR)

                // Create a flow for each month of the current year
                // --- FIX: Add explicit types to resolve build error ---
                val monthlyDataFlows: List<Flow<List<CalendarDayStatus>>> =
                    (1..12).map { month ->
                        getMonthlyConsistencyDataUseCase(year, month)
                    }

                // Combine all 12 flows
                // --- FIX: This is the corrected logic ---
                val combinedFlow: Flow<List<CalendarDayStatus>> =
                    combine(monthlyDataFlows) { monthlyDataArray: Array<List<CalendarDayStatus>> ->
                        monthlyDataArray.toList().flatten() // Flatten the Array<List> into a single List
                    }

                // Collect the combined flow and emit its single list result
                combinedFlow.collect { combinedYearlyData: List<CalendarDayStatus> ->
                    emit(combinedYearlyData)
                }
            }.flowOn(dispatcherProvider.default)
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = emptyList(),
                )
    }

    fun dismissLastMonthSummaryCard() {
        viewModelScope.launch {
            settingsRepository.setLastMonthSummaryDismissed()
        }
        _showLastMonthSummaryCard.value = false
    }

    private fun checkForLastMonthSummary() {
        val today = timeProvider.now()
        if (today.get(Calendar.DAY_OF_MONTH) == 1) {
            viewModelScope.launch {
                val isDismissed = settingsRepository.hasLastMonthSummaryBeenDismissed().first()
                if (!isDismissed) {
                    _showLastMonthSummaryCard.value = true
                    val (start, end) = DateUtils.getPreviousMonthDateRange()
                    transactionRepository.getFinancialSummaryForRangeFlow(start, end).collect { summary ->
                        if (summary != null) {
                            _lastMonthSummary.value =
                                LastMonthSummary(
                                    totalIncome = summary.totalIncome,
                                    totalExpenses = summary.totalExpenses,
                                )
                        }
                    }
                }
            }
        }
    }

    fun refreshBudgetSummary() {
        // --- FIX: Use a counter to guarantee a new value ---
        _summaryRefreshTrigger.value = _summaryRefreshTrigger.value + 1
    }

    // --- DELETED: generateYearlyConsistencyData function ---

    fun updateCardOrder(
        from: Int,
        to: Int,
    ) {
        _cardOrder.update { currentList ->
            currentList.toMutableList().apply {
                add(to, removeAt(from))
            }
        }
        viewModelScope.launch {
            settingsRepository.saveDashboardLayout(_cardOrder.value, _visibleCardsSet.value)
        }
    }

    fun toggleCardVisibility(cardType: DashboardCardType) {
        _visibleCardsSet.update { currentSet ->
            if (cardType in currentSet) {
                currentSet - cardType
            } else {
                currentSet + cardType
            }
        }
        viewModelScope.launch {
            settingsRepository.saveDashboardLayout(_cardOrder.value, _visibleCardsSet.value)
        }
    }

    // --- NEW: Smart Transaction Merge Actions ---
    fun dismissMergeSuggestion(childTxnIds: List<Int>) {
        viewModelScope.launch {
            childTxnIds.forEach { childTxnId ->
                transactionRepository.dismissMerge(childTxnId)
            }
        }
    }

    private fun isMergeSuggestionCandidate(txn: Transaction): Boolean =
        !txn.mergeDismissed &&
            !txn.isSplit &&
            txn.status != TransactionStatus.PENDING &&
            txn.status != TransactionStatus.SKIPPED &&
            txn.parentReimbursementId == null

    fun executeMerge(
        parentTxnId: Int,
        childTxnIds: List<Int>,
    ) {
        viewModelScope.launch {
            try {
                mergeTransactionsUseCase.manualMerge(parentTxnId, childTxnIds)
            } catch (e: LinkedReimbursementAnchorMergeException) {
                _uiEvent.send(LINKED_REIMBURSEMENT_ANCHOR_MERGE_MESSAGE)
            } catch (e: ReimbursedChildMergeException) {
                _uiEvent.send(REIMBURSED_CHILD_MERGE_MESSAGE)
            } catch (e: LinkedReimbursementChildMergeException) {
                _uiEvent.send(LINKED_REIMBURSEMENT_CHILD_MERGE_MESSAGE)
            } catch (e: SplitOrPendingMergeException) {
                _uiEvent.send(SPLIT_OR_PENDING_MERGE_MESSAGE)
            } catch (e: ReimbursedNetIncomeMergeException) {
                SecureLog.w("DashboardViewModel", "Merge suggestion rejected: anchor has linked reimbursements")
            }
        }
    }
}
