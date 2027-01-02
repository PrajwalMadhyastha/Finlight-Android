package io.pm.finlight.ui

import android.app.Application
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.pm.finlight.Account
import io.pm.finlight.AccountRepository
import io.pm.finlight.Category
import io.pm.finlight.CategoryRepository
import io.pm.finlight.FinancialSummary
import io.pm.finlight.MerchantCategoryMappingRepository
import io.pm.finlight.MerchantMappingRepository
import io.pm.finlight.MerchantRenameRuleRepository
import io.pm.finlight.SettingsRepository
import io.pm.finlight.Tag
import io.pm.finlight.TagRepository
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionRepository
import io.pm.finlight.TransactionViewModel
import io.pm.finlight.TravelModeSettings
import io.pm.finlight.data.db.dao.TripWithStats
import io.pm.finlight.data.model.MerchantPrediction
import io.pm.finlight.data.model.TransactionFilterState
import io.pm.finlight.ui.screens.addtransaction.AddTransactionBottomSheet
import io.pm.finlight.ui.screens.addtransaction.ComposerSheet
import io.pm.finlight.ui.viewmodel.CurrencyViewModel
import io.pm.finlight.ui.viewmodel.GoalViewModel
import io.pm.finlight.ui.viewmodel.ProfileViewModel
import io.pm.finlight.ui.viewmodel.SearchUiState
import io.pm.finlight.ui.viewmodel.SearchViewModel
import io.pm.finlight.utils.DefaultDispatcherProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import java.util.Calendar

/** Stubs every flow ApproveTransactionScreen collects on a relaxed [vm] mock. */
internal fun stubApproveTransactionFlows(
    vm: TransactionViewModel,
    categories: List<Category>,
    travelModeSettings: TravelModeSettings? = null,
    selectedTags: MutableStateFlow<Set<Tag>> = MutableStateFlow(emptySet()),
    resolvedTravel: TravelModeSettings? = travelModeSettings,
    uiEvent: Flow<String> = emptyFlow(),
) {
    every { vm.allCategories } returns MutableStateFlow(categories)
    every { vm.allTags } returns MutableStateFlow(emptyList<Tag>())
    every { vm.selectedTags } returns selectedTags
    every { vm.travelModeSettings } returns MutableStateFlow(travelModeSettings)
    coEvery { vm.resolveForeignTravelSettings(any()) } returns resolvedTravel
    every { vm.uiEvent } returns uiEvent
}

/** A relaxed [CurrencyViewModel] mock with every flow CurrencyTravelScreen collects. */
internal fun currencyViewModelStub(
    travelModeSettings: TravelModeSettings? = null,
    tripToEdit: MutableStateFlow<TripWithStats?> = MutableStateFlow(null),
    historicTrips: List<TripWithStats> = emptyList(),
): CurrencyViewModel =
    mockk(relaxed = true) {
        every { homeCurrency } returns MutableStateFlow("INR")
        every { this@mockk.travelModeSettings } returns MutableStateFlow(travelModeSettings)
        every { this@mockk.tripToEdit } returns tripToEdit
        every { allTags } returns MutableStateFlow(emptyList())
        every { this@mockk.historicTrips } returns MutableStateFlow(historicTrips)
        every { uiEvent } returns emptyFlow()
    }

/** A relaxed [ProfileViewModel] mock with the profile flows stubbed. */
internal fun profileViewModelStub(
    userName: String = "Test User",
    profilePictureUri: String? = null,
): ProfileViewModel =
    mockk(relaxed = true) {
        every { this@mockk.userName } returns MutableStateFlow(userName)
        every { this@mockk.profilePictureUri } returns MutableStateFlow(profilePictureUri)
    }

/** A relaxed [SearchViewModel] mock with every flow SearchScreen collects; [uiState] is returned as-is. */
internal fun searchViewModelStub(
    uiState: MutableStateFlow<SearchUiState>,
    daySummary: FinancialSummary? = null,
    results: List<TransactionDetails> = emptyList(),
): SearchViewModel =
    mockk(relaxed = true) {
        every { this@mockk.uiState } returns uiState
        every { this@mockk.daySummary } returns MutableStateFlow(daySummary)
        every { searchResults } returns MutableStateFlow(results)
    }

/** A relaxed [GoalViewModel] mock with the active goals flow stubbed. */
internal fun goalViewModelStub(): GoalViewModel =
    mockk(relaxed = true) {
        every { activeGoals } returns MutableStateFlow(emptyList())
    }

/**
 * Stubs every flow TransactionListScreen and TransactionDetailScreen collect on a relaxed [vm] mock, so both
 * screens render under Robolectric. [details] is what the detail screen loads for any id.
 */
internal fun stubTransactionScreenFlows(
    vm: TransactionViewModel,
    details: TransactionDetails? = null,
) {
    every { vm.transactionsForSelectedMonth } returns MutableStateFlow(listOfNotNull(details))
    every { vm.selectedMonth } returns MutableStateFlow(Calendar.getInstance())
    every { vm.monthlySummaries } returns MutableStateFlow(emptyList())
    every { vm.categorySpendingForSelectedMonth } returns MutableStateFlow(emptyList())
    every { vm.merchantSpendingForSelectedMonth } returns MutableStateFlow(emptyList())
    every { vm.monthlyExpenses } returns MutableStateFlow(0.0)
    every { vm.monthlyIncome } returns MutableStateFlow(0.0)
    every { vm.overallMonthlyBudget } returns MutableStateFlow(0f)
    every { vm.filterState } returns MutableStateFlow(TransactionFilterState())
    every { vm.allAccounts } returns MutableStateFlow(emptyList())
    every { vm.allCategories } returns MutableStateFlow(emptyList())
    every { vm.showFilterSheet } returns MutableStateFlow(false)
    every { vm.isSelectionModeActive } returns MutableStateFlow(false)
    every { vm.selectedTransactionIds } returns MutableStateFlow(emptySet())
    every { vm.showShareSheet } returns MutableStateFlow(false)
    every { vm.shareableFields } returns MutableStateFlow(emptySet())
    every { vm.isPrivacyModeEnabled } returns MutableStateFlow(false)
    every { vm.showReviewMergeSheet } returns MutableStateFlow(false)
    every { vm.anchorTransactionId } returns MutableStateFlow(null)
    every { vm.findTransactionDetailsById(any()) } returns flowOf(details)
    every { vm.getSplitDetailsForTransaction(any()) } returns flowOf(emptyList())
    every { vm.allTags } returns MutableStateFlow(emptyList())
    every { vm.selectedTags } returns MutableStateFlow(emptySet())
    every { vm.transactionImages } returns MutableStateFlow(emptyList())
    every { vm.originalSmsText } returns MutableStateFlow(null)
    every { vm.visitCount } returns MutableStateFlow(0)
    every { vm.retroUpdateSheetState } returns MutableStateFlow(null)
    every { vm.canonicalNudgeState } returns MutableStateFlow(null)
    every { vm.validationError } returns MutableStateFlow(null)
    every { vm.reimbursementsForCurrentExpense } returns MutableStateFlow(emptyList())
    every { vm.linkedExpenseForCurrentIncome } returns MutableStateFlow(null)
    every { vm.showReimbursementPicker } returns MutableStateFlow(false)
    every { vm.candidateReimbursements } returns MutableStateFlow(emptyList())
    every { vm.mergedTransactionBreakdown } returns MutableStateFlow(emptyList())
    every { vm.merchantPredictions } returns MutableStateFlow(emptyList())
    every { vm.navigateBackEvent } returns emptyFlow()
    every { vm.uiEvent } returns emptyFlow()
    every { vm.travelModeSettings } returns MutableStateFlow(null)
}

/**
 * A real [TransactionViewModel] over relaxed repository mocks: [predictions] answer every merchant search, and
 * [accounts], [categories] and [tags] feed the pickers.
 */
internal fun createTestTransactionViewModel(
    predictions: List<MerchantPrediction>,
    accounts: List<Account> = emptyList(),
    categories: List<Category> = emptyList(),
    tags: List<Tag> = emptyList(),
    categoryRepository: CategoryRepository? = null,
    transactionRepository: TransactionRepository? = null,
): TransactionViewModel {
    val application = ApplicationProvider.getApplicationContext<Application>()
    val transactionRepo =
        (transactionRepository ?: mockk<TransactionRepository>(relaxed = true)).apply {
            every { searchMerchants(any()) } returns flowOf(predictions)
            every { getRecentManualTransactions(any()) } returns flowOf(emptyList())
            every { getTransactionDetailsForRange(any(), any(), any(), any(), any()) } returns flowOf(emptyList())
            every { getFinancialSummaryForRangeFlow(any(), any()) } returns flowOf(null)
            every { getSpendingByCategoryForMonth(any(), any(), any(), any(), any(), any()) } returns flowOf(emptyList())
            every { getSpendingByMerchantForMonth(any(), any(), any(), any(), any(), any()) } returns flowOf(emptyList())
            every { getFirstTransactionDate() } returns flowOf(null)
            every { getMonthlyTrends(any()) } returns flowOf(emptyList())
        }
    val accountRepo =
        mockk<AccountRepository>(relaxed = true).apply {
            every { allAccounts } returns flowOf(accounts)
        }
    val categoryRepo =
        (categoryRepository ?: mockk<CategoryRepository>(relaxed = true)).apply {
            every { allCategories } returns flowOf(categories)
            coEvery { getAllCategoriesSnapshot() } returns categories
        }
    val tagRepo =
        mockk<TagRepository>(relaxed = true).apply {
            every { allTags } returns flowOf(tags)
        }
    val settingsRepo =
        mockk<SettingsRepository>(relaxed = true).apply {
            every { getHasSeenOnboarding() } returns flowOf(true)
            every { getGoalIncomeThreshold() } returns flowOf(5000)
            every { getTravelModeSettings() } returns flowOf(null)
            every { getPrivacyModeEnabled() } returns flowOf(false)
            every { getOverallBudgetForMonth(any(), any()) } returns flowOf(0f)
        }
    val merchantRenameRepo =
        mockk<MerchantRenameRuleRepository>(relaxed = true).apply {
            every { getAliasesAsMap() } returns flowOf(emptyMap())
            every { getAllRules() } returns flowOf(emptyList())
        }
    val merchantCatRepo =
        mockk<MerchantCategoryMappingRepository>(relaxed = true).apply {
            every { getAllMappings() } returns flowOf(emptyList())
        }
    val merchantMapRepo =
        mockk<MerchantMappingRepository>(relaxed = true).apply {
            every { allMappings } returns flowOf(emptyList())
        }
    return TransactionViewModel(
        application = application,
        transactionRepository = transactionRepo,
        accountRepository = accountRepo,
        categoryRepository = categoryRepo,
        tagRepository = tagRepo,
        settingsRepository = settingsRepo,
        smsRepository = mockk(relaxed = true),
        merchantRenameRuleRepository = merchantRenameRepo,
        merchantCategoryMappingRepository = merchantCatRepo,
        merchantMappingRepository = merchantMapRepo,
        splitTransactionRepository = mockk(relaxed = true),
        resolveTravelModeTagUseCase = mockk(relaxed = true),
        mergeTransactionsUseCase = mockk(relaxed = true),
        dispatcherProvider = DefaultDispatcherProvider(),
        manageReimbursementUseCase = mockk(relaxed = true),
        autoSaveSmsTransactionUseCase = mockk(relaxed = true),
        customSmsRuleRepository = mockk(relaxed = true),
        ignoreRuleRepository = mockk(relaxed = true),
        smsParseTemplateRepository = mockk(relaxed = true),
        resolveCatchupTravelSettingsUseCase = mockk(relaxed = true),
        savedStateHandle = SavedStateHandle(),
    )
}

/** Hosts the real [AddTransactionBottomSheet] with inert defaults for every sheet except the merchant one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MerchantComposerSheetHost(
    viewModel: TransactionViewModel,
    activeSheet: ComposerSheet?,
    onDismissSheet: () -> Unit,
    merchantDescription: String,
    accounts: List<Account> = emptyList(),
    categories: List<Category> = emptyList(),
    selectedCategory: Category? = null,
    allTags: List<Tag> = emptyList(),
) {
    AddTransactionBottomSheet(
        activeSheet = activeSheet,
        onDismissSheet = onDismissSheet,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.White,
        accounts = accounts,
        categories = categories,
        selectedCategory = selectedCategory,
        allTags = allTags,
        selectedTags = emptySet(),
        notes = "",
        historyTransactions = emptyList(),
        merchantDescription = merchantDescription,
        viewModel = viewModel,
        isCategoryNudgeActive = false,
        onCategoryNudgeSave = {},
        onNotesConfirmed = {},
        onQuickFillSelected = {},
        onOpenCreateAccount = {},
        onOpenCreateCategory = {},
    )
}
