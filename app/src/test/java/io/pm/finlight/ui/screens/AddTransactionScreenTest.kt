package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.Gson
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.spyk
import io.mockk.verify
import io.pm.finlight.Account
import io.pm.finlight.Category
import io.pm.finlight.Tag
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionType
import io.pm.finlight.TransactionViewModel
import io.pm.finlight.TravelModeSettings
import io.pm.finlight.TripType
import io.pm.finlight.data.model.MerchantPrediction
import io.pm.finlight.ui.components.MerchantPredictionSheet
import io.pm.finlight.ui.MASKED_CURRENCY
import io.pm.finlight.ui.MerchantComposerSheetHost
import io.pm.finlight.ui.createTestTransactionViewModel
import io.pm.finlight.ui.goalViewModelStub
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.setThemedContent
import io.pm.finlight.ui.screens.addtransaction.AddTransactionDialogs
import io.pm.finlight.ui.screens.addtransaction.AmountComposer
import io.pm.finlight.ui.screens.addtransaction.ComposerSheet
import io.pm.finlight.ui.screens.addtransaction.OrbitalChipsSection
import io.pm.finlight.ui.screens.addtransaction.PredictionCarousel
import io.pm.finlight.ui.screens.addtransaction.QuickFillCarousel
import io.pm.finlight.ui.screens.addtransaction.TransactionHistorySheet
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import io.pm.finlight.ui.viewmodel.GoalViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    private fun renderAddTransactionDialogs(
        viewModel: TransactionViewModel = mockk(relaxed = true),
        navController: NavController = mockk(relaxed = true),
        showTimePicker: Boolean = false,
        onDismissTimePicker: () -> Unit = {},
        showCreateCategoryDialog: Boolean = false,
        onDismissCreateCategory: () -> Unit = {},
        selectedDateTime: Calendar = Calendar.getInstance(),
        onDateTimeChanged: (Calendar) -> Unit = {},
        isCategoryNudgeActive: Boolean = false,
    ) {
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                AddTransactionDialogs(
                    showDatePicker = false,
                    onDismissDatePicker = {},
                    showTimePicker = showTimePicker,
                    onDismissTimePicker = onDismissTimePicker,
                    showCreateAccountDialog = false,
                    onDismissCreateAccount = {},
                    showCreateCategoryDialog = showCreateCategoryDialog,
                    onDismissCreateCategory = onDismissCreateCategory,
                    showGoalAllocationDialog = null,
                    onDismissGoalAllocation = {},
                    selectedDateTime = selectedDateTime,
                    onDateTimeChanged = onDateTimeChanged,
                    amount = 100.0,
                    popupContainerColor = androidx.compose.ui.graphics.Color.White,
                    activeGoals = emptyList(),
                    isCategoryNudgeActive = isCategoryNudgeActive,
                    viewModel = viewModel,
                    goalViewModel = mockk(relaxed = true),
                    navController = navController,
                    onOpenTimePicker = {},
                )
            }
        }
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

        renderAddTransactionDialogs(
            showTimePicker = true,
            onDismissTimePicker = { dismissed = true },
            selectedDateTime = initialCalendar,
            onDateTimeChanged = { emittedCalendar = it },
        )

        composeTestRule.onNodeWithText("OK").performClick()

        assertTrue(dismissed)
        assertNotNull(emittedCalendar)
        assertTrue(emittedCalendar !== initialCalendar)
        assertEquals(initialTimeInMillis, initialCalendar.timeInMillis)
    }

    @Test
    fun addTransactionDialogs_cancellingCreateCategoryDuringNudge_endsPendingSave() {
        val vm = createTestTransactionViewModel(predictions = emptyList())
        var dismissed = false
        composeTestRule.runOnIdle {
            vm.onSaveTapped(
                description = "Coffee",
                amountStr = "100",
                accountId = sampleAccount.id,
                categoryId = null,
                notes = null,
                date = 0L,
                transactionType = TransactionType.EXPENSE,
                imageUris = emptyList(),
            ) {}
        }
        composeTestRule.waitForIdle()
        assertNotNull(vm.showCategoryNudge.value)

        renderAddTransactionDialogs(
            viewModel = vm,
            showCreateCategoryDialog = true,
            isCategoryNudgeActive = true,
            onDismissCreateCategory = { dismissed = true },
        )

        composeTestRule.onNodeWithText("Cancel").performClick()
        composeTestRule.waitForIdle()

        assertTrue(dismissed)
        assertNull(vm.showCategoryNudge.value)
    }

    private fun typeCategoryNameAndConfirm(name: String = "Snacks") {
        composeTestRule.onNodeWithText("Category Name").performTextInput(name)
        composeTestRule.onNodeWithText("Create").performClick()
        composeTestRule.waitForIdle()
    }

    private fun setupAddTransactionScreenWithForm(vm: TransactionViewModel) {
        val goalVm =
            mockk<GoalViewModel>(relaxed = true) {
                every { activeGoals } returns MutableStateFlow(emptyList())
            }
        composeTestRule.setThemedContent {
            AddTransactionScreen(
                navController = mockk(relaxed = true),
                viewModel = vm,
                goalViewModel = goalVm,
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle {
            vm.onAddTransactionDescriptionChanged("Coffee")
            vm.onAddTransactionAmountChanged("100")
            vm.onAddTransactionAccountChanged(sampleAccount)
        }
        composeTestRule.waitForIdle()
    }

    private fun openCreateCategoryFromNudge() {
        composeTestRule.onNodeWithText("Save Transaction").performScrollTo().performClick()
        waitForPredictionText("Select Category")
        composeTestRule.onNodeWithContentDescription("Create New").performClick()
        waitForPredictionText("Create New Category")
    }

    @Test
    fun addTransactionDialogs_cancellingCreateCategoryWithoutNudge_keepsNudgeUntouched() {
        val vm = mockk<TransactionViewModel>(relaxed = true)
        var dismissed = false

        renderAddTransactionDialogs(
            viewModel = vm,
            showCreateCategoryDialog = true,
            isCategoryNudgeActive = false,
            onDismissCreateCategory = { dismissed = true },
        )

        composeTestRule.onNodeWithText("Cancel").performClick()
        composeTestRule.waitForIdle()

        assertTrue(dismissed)
        verify(exactly = 0) { vm.cancelCategoryNudge() }
    }

    @Test
    fun addTransactionDialogs_confirmingCreateCategoryDuringNudge_savesThroughNudge() {
        val vm = mockk<TransactionViewModel>(relaxed = true)
        val navController = mockk<NavController>(relaxed = true)
        val createdCallback = slot<(Category) -> Unit>()
        val saveCompleteCallback = slot<(Long?) -> Unit>()
        every { vm.createCategory(any(), any(), any(), capture(createdCallback)) } just Runs
        every { vm.saveWithSelectedCategory(sampleCategory.id, capture(saveCompleteCallback)) } just Runs

        renderAddTransactionDialogs(
            viewModel = vm,
            navController = navController,
            showCreateCategoryDialog = true,
            isCategoryNudgeActive = true,
        )

        typeCategoryNameAndConfirm("Snacks")

        verify { vm.createCategory("Snacks", any(), any(), any()) }
        verify(exactly = 0) { vm.cancelCategoryNudge() }

        createdCallback.captured(sampleCategory)
        verify { vm.onAddTransactionCategoryChanged(sampleCategory) }
        verify { vm.saveWithSelectedCategory(sampleCategory.id, any()) }

        saveCompleteCallback.captured(1L)
        verify { navController.popBackStack() }
    }

    @Test
    fun addTransactionDialogs_dismissAfterConfirmDuringNudge_doesNotCancelPendingSave() {
        val vm = mockk<TransactionViewModel>(relaxed = true)
        var dismissed = false
        every { vm.createCategory(any(), any(), any(), any()) } just Runs

        renderAddTransactionDialogs(
            viewModel = vm,
            showCreateCategoryDialog = true,
            isCategoryNudgeActive = true,
            onDismissCreateCategory = { dismissed = true },
        )

        typeCategoryNameAndConfirm("Snacks")
        assertTrue(dismissed)

        composeTestRule.onNodeWithText("Cancel").performClick()
        composeTestRule.waitForIdle()

        verify(exactly = 0) { vm.cancelCategoryNudge() }
    }

    @Test
    // Tall 320dp viewport: Save Transaction sits above the fold without triggering AlertDialog+LazyVerticalGrid remeasure loops at >=360dp in Robolectric.
    @Config(qualifiers = "w320dp-h1000dp")
    fun addTransactionScreen_cancelCreateCategoryFromNudge_clearsNudgeAndSaveReopensCategorySheet() {
        val vm = spyk(createTestTransactionViewModel(predictions = emptyList()))
        setupAddTransactionScreenWithForm(vm)
        openCreateCategoryFromNudge()

        composeTestRule.onNodeWithText("Cancel").performClick()
        composeTestRule.waitForIdle()

        assertNull(vm.showCategoryNudge.value)
        composeTestRule.onNodeWithText("Select Category").assertDoesNotExist()

        composeTestRule.onNodeWithText("Save Transaction").performScrollTo().performClick()
        waitForPredictionText("Select Category")
        composeTestRule.onNodeWithText("Select Category").assertIsDisplayed()
    }

    @Test
    // Tall 320dp viewport: see addTransactionScreen_cancelCreateCategoryFromNudge_clearsNudgeAndSaveReopensCategorySheet.
    @Config(qualifiers = "w320dp-h1000dp")
    fun addTransactionScreen_confirmCreateCategoryFromNudge_keepsNudgePending() {
        val vm = spyk(createTestTransactionViewModel(predictions = emptyList()))
        every { vm.createCategory(any(), any(), any(), any()) } just Runs
        setupAddTransactionScreenWithForm(vm)
        openCreateCategoryFromNudge()

        typeCategoryNameAndConfirm("Snacks")

        composeTestRule.onNodeWithText("Create New Category").assertDoesNotExist()
        assertNotNull(vm.showCategoryNudge.value)
        verify(exactly = 0) { vm.cancelCategoryNudge() }
    }

    private fun createTestTransactionViewModel(predictions: List<MerchantPrediction>): TransactionViewModel =
        createTestTransactionViewModel(
            predictions = predictions,
            accounts = listOf(sampleAccount),
            categories = listOf(sampleCategory),
            tags = listOf(sampleTag),
        )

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
                var query by remember { mutableStateOf(TextFieldValue("")) }
                MerchantPredictionSheet(
                    viewModel = viewModel,
                    query = query,
                    onQueryValueChange = { query = it },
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
                MerchantComposerSheetHost(
                    viewModel = viewModel,
                    activeSheet = activeSheet,
                    onDismissSheet = { activeSheet = null },
                    merchantDescription = merchantDescription,
                    accounts = listOf(sampleAccount),
                    categories = listOf(sampleCategory),
                    selectedCategory = selectedCategory,
                    allTags = listOf(sampleTag),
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

    @Test
    fun csvEdit_prefillsAmountWithoutDroppingInnerZeros() {
        val vm = createTestTransactionViewModel(predictions = emptyList())
        val json =
            Gson().toJson(
                mapOf(
                    "Description" to "Coffee",
                    "Amount" to "100.05",
                    "Account" to sampleAccount.name,
                    "Category" to sampleCategory.name,
                ),
            )

        composeTestRule.setThemedContent {
            AddTransactionScreen(
                navController = mockk(relaxed = true),
                viewModel = vm,
                goalViewModel = goalViewModelStub(),
                isCsvEdit = true,
                initialDataJson = json,
            )
        }
        composeTestRule.waitForIdle()

        assertEquals("100.05", vm.addTransactionAmount.value)
    }
}
