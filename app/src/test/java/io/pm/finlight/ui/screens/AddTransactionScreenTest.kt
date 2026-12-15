package io.pm.finlight.ui.screens

import android.app.Application
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.pm.finlight.Account
import io.pm.finlight.AccountRepository
import io.pm.finlight.Category
import io.pm.finlight.CategoryRepository
import io.pm.finlight.MerchantCategoryMappingRepository
import io.pm.finlight.MerchantMappingRepository
import io.pm.finlight.MerchantRenameRuleRepository
import io.pm.finlight.SettingsRepository
import io.pm.finlight.Tag
import io.pm.finlight.TagRepository
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionRepository
import io.pm.finlight.TransactionType
import io.pm.finlight.TransactionViewModel
import io.pm.finlight.TravelModeSettings
import io.pm.finlight.TripType
import io.pm.finlight.data.model.MerchantPrediction
import io.pm.finlight.ui.components.MerchantPredictionSheet
import io.pm.finlight.ui.MASKED_CURRENCY
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.screens.addtransaction.AddTransactionBottomSheet
import io.pm.finlight.ui.setThemedContent
import io.pm.finlight.ui.screens.addtransaction.AddTransactionDialogs
import io.pm.finlight.ui.screens.addtransaction.AmountComposer
import io.pm.finlight.ui.screens.addtransaction.ComposerSheet
import io.pm.finlight.ui.screens.addtransaction.OrbitalChipsSection
import io.pm.finlight.ui.screens.addtransaction.PredictionCarousel
import io.pm.finlight.ui.screens.addtransaction.QuickFillCarousel
import io.pm.finlight.ui.screens.addtransaction.TransactionHistorySheet
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import io.pm.finlight.utils.DefaultDispatcherProvider
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.Date
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class AddTransactionScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val defaultDate = Date(1700000000000L)
    private val sampleAccount = Account(id = 10, name = "HDFC Salary", type = "SAVINGS")
    private val sampleCategory = Category(id = 20, name = "Groceries", iconKey = "shopping_cart", colorKey = "green")
    private val sampleTag = Tag(id = 1, name = "Weekly")

    private fun sampleTransaction(
        id: Int = 101,
        description: String = "Whole Foods",
        amount: Double = 1250.0,
    ) = Transaction(
        id = id,
        description = description,
        amount = amount,
        isSplit = false,
        date = defaultDate.time,
        accountId = 10,
        categoryId = 20,
        notes = null,
        transactionType = TransactionType.EXPENSE,
    )

    private fun sampleDetails(
        id: Int = 101,
        description: String = "Whole Foods",
        amount: Double = 1250.0,
    ) = TransactionDetails(
        transaction = sampleTransaction(id, description, amount),
        images = emptyList(),
        accountName = "HDFC Salary",
        categoryName = "Groceries",
        categoryIconKey = "shopping_cart",
        categoryColorKey = "green",
        tagNames = "Weekly",
    )

    private fun samplePrediction(
        description: String = "Starbucks",
        categoryId: Int = 20,
        accountId: Int = 10,
    ) = MerchantPrediction(
        description = description,
        categoryId = categoryId,
        categoryName = "Dining",
        categoryIconKey = "restaurant",
        categoryColorKey = "orange",
        accountId = accountId,
        accountName = "HDFC Salary",
    )

    @Test
    fun amountComposer_updatesAmountAndDescriptionOnInput() {
        var updatedAmount = ""
        var updatedDescription = ""
        var searchClicked = false

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                AmountComposer(
                    amount = "",
                    onAmountChange = { updatedAmount = it },
                    focusRequester = FocusRequester(),
                    description = "",
                    onDescriptionChange = { updatedDescription = it },
                    onDescriptionClick = { searchClicked = true },
                    isTravelMode = false,
                    travelModeSettings = null,
                    highlightDescription = false,
                    isDescriptionEntered = false,
                    hasInteractedWithNumpad = false,
                )
            }
        }

        composeTestRule.onNodeWithTag("description_text_field").performTextInput("Coffee")
        assertEquals("Coffee", updatedDescription)

        composeTestRule.onNodeWithTag("amount_text_field").performTextInput("250")
        assertEquals("250", updatedAmount)

        composeTestRule.onNodeWithContentDescription("Search Predictions").performClick()
        assertTrue(searchClicked)
    }

    @Test
    fun amountComposer_displaysInternationalTravelConversion() {
        val travelSettings =
            TravelModeSettings(
                isEnabled = true,
                tripName = "US Vacation",
                tripType = TripType.INTERNATIONAL,
                currencyCode = "USD",
                conversionRate = 83.5f,
                startDate = 0L,
                endDate = Long.MAX_VALUE,
            )

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                AmountComposer(
                    amount = "10",
                    onAmountChange = {},
                    focusRequester = FocusRequester(),
                    description = "Subway",
                    onDescriptionChange = {},
                    onDescriptionClick = {},
                    isTravelMode = true,
                    travelModeSettings = travelSettings,
                    highlightDescription = false,
                    isDescriptionEntered = true,
                    hasInteractedWithNumpad = true,
                )
            }
        }

        composeTestRule.onNodeWithText("$").assertIsDisplayed()
        composeTestRule.onNodeWithText("≈ ₹835").assertIsDisplayed()
    }

    @Test
    fun orbitalChipsSection_triggersCallbacksOnChipClicks() {
        var categoryClicked = false
        var accountClicked = false
        var dateClicked = false
        var notesClicked = false
        var tagsClicked = false
        var attachClicked = false

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                OrbitalChipsSection(
                    selectedCategory = sampleCategory,
                    selectedAccount = sampleAccount,
                    selectedDateTime = defaultDate,
                    notes = "Lunch with team",
                    tags = setOf(sampleTag),
                    imageCount = 2,
                    onCategoryClick = { categoryClicked = true },
                    onAccountClick = { accountClicked = true },
                    onDateClick = { dateClicked = true },
                    onNotesClick = { notesClicked = true },
                    onTagsClick = { tagsClicked = true },
                    onAttachmentClick = { attachClicked = true },
                )
            }
        }

        composeTestRule.onNodeWithTag("category_select_chip").assertIsDisplayed().performClick()
        assertTrue(categoryClicked)

        composeTestRule.onNodeWithTag("account_select_chip").assertIsDisplayed().performClick()
        assertTrue(accountClicked)

        composeTestRule.onNodeWithTag("date_select_chip").assertIsDisplayed().performClick()
        assertTrue(dateClicked)

        composeTestRule.onNodeWithText("Notes").assertIsDisplayed().performClick()
        assertTrue(notesClicked)

        composeTestRule.onNodeWithText("Tags").assertIsDisplayed().performClick()
        assertTrue(tagsClicked)

        composeTestRule.onNodeWithText("Attach").assertIsDisplayed().performClick()
        assertTrue(attachClicked)
    }

    private fun renderQuickFill(
        isPrivacyModeEnabled: Boolean = false,
        onQuickFillSelected: (TransactionDetails) -> Unit = {},
        onViewAllClick: () -> Unit = {},
    ) {
        val details = sampleDetails(id = 201, description = "Weekly Grocery", amount = 1450.0)
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            QuickFillCarousel(
                recentTransactions = listOf(details),
                onQuickFillSelected = onQuickFillSelected,
                onViewAllClick = onViewAllClick,
            )
        }
    }

    @Test
    fun quickFillCarousel_privacyModeEnabled_masksRecentAmounts() {
        renderQuickFill(isPrivacyModeEnabled = true)

        composeTestRule.onNodeWithText("Weekly Grocery").assertIsDisplayed()
        composeTestRule.assertTextsAbsent("1,450.00")
        composeTestRule.onNodeWithText(MASKED_CURRENCY).assertIsDisplayed()
    }

    @Test
    fun quickFillCarousel_rendersItemsAndHandlesSelection() {
        var selectedItem: TransactionDetails? = null
        var viewAllClicked = false

        renderQuickFill(onQuickFillSelected = { selectedItem = it }, onViewAllClick = { viewAllClicked = true })

        composeTestRule.onNodeWithText("Quick Fill from Recent").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹1,450.00").assertIsDisplayed()
        composeTestRule.onNodeWithText("Weekly Grocery").assertIsDisplayed().performClick()
        assertNotNull(selectedItem)
        assertEquals(201, selectedItem?.transaction?.id)

        composeTestRule.onNodeWithText("View All").assertIsDisplayed().performClick()
        assertTrue(viewAllClicked)
    }

    @Test
    fun predictionCarousel_rendersItemsAndHandlesSelection() {
        val prediction = samplePrediction(description = "Blue Tokai Coffee")
        var selectedPrediction: MerchantPrediction? = null

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                PredictionCarousel(
                    predictions = listOf(prediction),
                    onPredictionSelected = { selectedPrediction = it },
                )
            }
        }

        composeTestRule.onNodeWithText("Past Merchants").assertIsDisplayed()
        composeTestRule.onNodeWithText("Blue Tokai Coffee").assertIsDisplayed().performClick()
        assertNotNull(selectedPrediction)
        assertEquals("Blue Tokai Coffee", selectedPrediction?.description)
    }

    @Test
    fun transactionHistorySheet_filtersTransactionsAndSelectsItem() {
        val txn1 = sampleDetails(id = 301, description = "Trader Joes", amount = 42.0)
        val txn2 = sampleDetails(id = 302, description = "Pharmacy Express", amount = 15.0)
        var selectedDetails: TransactionDetails? = null

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                TransactionHistorySheet(
                    transactions = listOf(txn1, txn2),
                    onTransactionSelected = { selectedDetails = it },
                )
            }
        }

        composeTestRule.onNodeWithText("Transaction History").assertIsDisplayed()
        composeTestRule.onNodeWithText("Trader Joes").assertIsDisplayed()
        composeTestRule.onNodeWithText("Pharmacy Express").assertIsDisplayed()

        composeTestRule.onNodeWithText("Search History").performTextInput("Pharm")
        composeTestRule.onNodeWithText("Pharmacy Express").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Trader Joes").assertDoesNotExist()

        assertNotNull(selectedDetails)
        assertEquals(302, selectedDetails?.transaction?.id)
    }

    @Test
    fun addTransactionDialogs_confirmingTimePicker_emitsClonedCalendarWithoutMutatingInput() {
        val initialCalendar =
            Calendar.getInstance().apply {
                set(2026, Calendar.NOVEMBER, 10, 14, 30, 0)
                set(Calendar.MILLISECOND, 0)
            }
        val initialTimeInMillis = initialCalendar.timeInMillis
        var emittedCalendar: Calendar? = null
        var dismissed = false

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                AddTransactionDialogs(
                    showDatePicker = false,
                    onDismissDatePicker = {},
                    showTimePicker = true,
                    onDismissTimePicker = { dismissed = true },
                    showCreateAccountDialog = false,
                    onDismissCreateAccount = {},
                    showCreateCategoryDialog = false,
                    onDismissCreateCategory = {},
                    showGoalAllocationDialog = null,
                    onDismissGoalAllocation = {},
                    selectedDateTime = initialCalendar,
                    onDateTimeChanged = { emittedCalendar = it },
                    amount = 100.0,
                    popupContainerColor = androidx.compose.ui.graphics.Color.White,
                    activeGoals = emptyList(),
                    isCategoryNudgeActive = false,
                    viewModel = mockk(relaxed = true),
                    goalViewModel = mockk(relaxed = true),
                    navController = mockk(relaxed = true),
                    onOpenTimePicker = {},
                )
            }
        }

        composeTestRule.onNodeWithText("OK").performClick()

        assertTrue(dismissed)
        assertNotNull(emittedCalendar)
        assertTrue(emittedCalendar !== initialCalendar)
        assertEquals(initialTimeInMillis, initialCalendar.timeInMillis)
    }

    private fun createTestTransactionViewModel(predictions: List<MerchantPrediction>): TransactionViewModel {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val transactionRepo =
            mockk<TransactionRepository>(relaxed = true).apply {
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
                every { allAccounts } returns flowOf(listOf(sampleAccount))
            }
        val categoryRepo =
            mockk<CategoryRepository>(relaxed = true).apply {
                every { allCategories } returns flowOf(listOf(sampleCategory))
                coEvery { getAllCategoriesSnapshot() } returns listOf(sampleCategory)
            }
        val tagRepo =
            mockk<TagRepository>(relaxed = true).apply {
                every { allTags } returns flowOf(listOf(sampleTag))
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
            savedStateHandle = SavedStateHandle(),
        )
    }

    private fun waitForPredictionText(text: String) {
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
            composeTestRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun renderMerchantPredictionSheet(
        viewModel: TransactionViewModel,
        queryChanges: MutableList<String>,
        onPredictionSelected: (MerchantPrediction) -> Unit = {},
        onManualSave: (String) -> Unit = {},
    ) {
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                MerchantPredictionSheet(
                    viewModel = viewModel,
                    initialDescription = "",
                    onQueryChanged = { queryChanges.add(it) },
                    onPredictionSelected = onPredictionSelected,
                    onManualSave = onManualSave,
                    onDismiss = {},
                )
            }
        }
    }

    @Test
    fun merchantPredictionSheet_imeComposingFinishAfterPredictionClick_doesNotRevertQuery() {
        val milkPrediction = samplePrediction(description = "Milk", categoryId = sampleCategory.id, accountId = sampleAccount.id)
        val viewModel = createTestTransactionViewModel(predictions = listOf(milkPrediction))
        val queryChanges = mutableListOf<String>()
        var selectedPrediction: MerchantPrediction? = null

        renderMerchantPredictionSheet(
            viewModel = viewModel,
            queryChanges = queryChanges,
            onPredictionSelected = { selectedPrediction = it },
        )

        val inputNode = composeTestRule.onNodeWithTag("description_text_field")
        inputNode.performTextInput("Mi")
        waitForPredictionText("Milk")

        // Selection-only TextFieldValue emission (same text) must not re-fire onQueryChanged
        queryChanges.clear()
        inputNode.performTextInputSelection(TextRange(0, 1))
        composeTestRule.waitForIdle()
        assertTrue("Selection-only update must not emit onQueryChanged, got: $queryChanges", queryChanges.isEmpty())

        // Click prediction and verify post-selection IME finish/selection events do not emit onQueryChanged("Mi")
        composeTestRule.onNodeWithText("Milk").performClick()
        composeTestRule.waitForIdle()
        assertEquals("Milk", selectedPrediction?.description)

        queryChanges.clear()
        inputNode.performTextInputSelection(TextRange(0, 2))
        composeTestRule.waitForIdle()
        assertTrue("Post-selection TextFieldValue update must not emit onQueryChanged, got: $queryChanges", queryChanges.isEmpty())
    }

    @Test
    fun merchantPredictionSheet_manualSaveCommitsAndIgnoresTrailingSelectionUpdates() {
        val viewModel = createTestTransactionViewModel(predictions = emptyList())
        val queryChanges = mutableListOf<String>()
        var manualSaved: String? = null

        renderMerchantPredictionSheet(
            viewModel = viewModel,
            queryChanges = queryChanges,
            onManualSave = { manualSaved = it },
        )

        val inputNode = composeTestRule.onNodeWithTag("description_text_field")
        inputNode.performTextInput("Bakery")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("merchant_save_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals("Bakery", manualSaved)

        queryChanges.clear()
        inputNode.performTextInputSelection(TextRange(0, 3))
        composeTestRule.waitForIdle()
        assertTrue("Post-save TextFieldValue update must not emit onQueryChanged, got: $queryChanges", queryChanges.isEmpty())
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun addTransactionBottomSheet_merchantPredictionSelected_updatesDescriptionAndSurvivesDismiss() {
        val milkPrediction = samplePrediction(description = "Milk", categoryId = sampleCategory.id, accountId = sampleAccount.id)
        val viewModel = createTestTransactionViewModel(predictions = listOf(milkPrediction))
        var activeSheet by mutableStateOf<ComposerSheet?>(ComposerSheet.Merchant)

        composeTestRule.setContent {
            val merchantDescription by viewModel.addTransactionDescription.collectAsState()
            val selectedCategory by viewModel.addTransactionCategory.collectAsState()
            PersonalFinanceAppTheme {
                AddTransactionBottomSheet(
                    activeSheet = activeSheet,
                    onDismissSheet = { activeSheet = null },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    containerColor = Color.White,
                    accounts = listOf(sampleAccount),
                    categories = listOf(sampleCategory),
                    selectedCategory = selectedCategory,
                    allTags = listOf(sampleTag),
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
        }

        composeTestRule.onNodeWithTag("description_text_field").performTextInput("Mi")
        waitForPredictionText("Milk")

        composeTestRule.onNodeWithText("Milk").performClick()
        composeTestRule.waitForIdle()

        assertEquals("Milk", viewModel.addTransactionDescription.value)
        assertEquals(sampleCategory.id, viewModel.addTransactionCategory.value?.id)
        assertEquals(sampleAccount.id, viewModel.addTransactionAccount.value?.id)

        // Re-open ComposerSheet.Merchant, type a different query, and Cancel — prior description must remain "Milk"
        activeSheet = ComposerSheet.Merchant
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("description_text_field").performTextInput("Coffee")
        composeTestRule.onNodeWithText("Cancel").performClick()
        composeTestRule.waitForIdle()

        assertEquals("Milk", viewModel.addTransactionDescription.value)
    }

    @Test
    fun amountComposer_externalPredictionUpdate_updatesTextAndMovesCursorToEnd() {
        val milkPrediction = samplePrediction(description = "Milk", categoryId = sampleCategory.id, accountId = sampleAccount.id)
        var description by mutableStateOf("")

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                Column {
                    AmountComposer(
                        amount = "",
                        onAmountChange = {},
                        focusRequester = FocusRequester(),
                        description = description,
                        onDescriptionChange = { description = it },
                        onDescriptionClick = {},
                        isTravelMode = false,
                        travelModeSettings = null,
                        highlightDescription = false,
                        isDescriptionEntered = description.isNotBlank(),
                        hasInteractedWithNumpad = false,
                    )
                    PredictionCarousel(
                        predictions = listOf(milkPrediction),
                        onPredictionSelected = { description = it.description },
                    )
                }
            }
        }

        val descriptionField = composeTestRule.onNodeWithTag("description_text_field")
        descriptionField.performTextInput("Mi")
        assertEquals("Mi", description)

        // Selection-only update on AmountComposer must not drop or alter description
        descriptionField.performTextInputSelection(TextRange(0, 2))
        composeTestRule.waitForIdle()
        assertEquals("Mi", description)

        composeTestRule.onNodeWithText("Milk").performClick()
        composeTestRule.waitForIdle()

        assertEquals("Milk", description)
        descriptionField.assertTextEquals("Milk")

        // Subsequent input must append at the end ("Milk!") rather than mid-word ("Mi!lk")
        descriptionField.performTextInput("!")
        assertEquals("Milk!", description)
    }
}
