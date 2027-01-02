package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.Gson
import io.mockk.Runs
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.spyk
import io.mockk.verify
import io.pm.finlight.Account
import io.pm.finlight.Category
import io.pm.finlight.CategoryRepository
import io.pm.finlight.Goal
import io.pm.finlight.Tag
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
import io.pm.finlight.utils.CsvRowEdit
import io.pm.finlight.utils.FormatUtils
import io.pm.finlight.utils.withDefaultTimeZone
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone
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
        showDatePicker: Boolean = false,
        onDismissDatePicker: () -> Unit = {},
        showTimePicker: Boolean = false,
        onDismissTimePicker: () -> Unit = {},
        showCreateCategoryDialog: Boolean = false,
        onDismissCreateCategory: () -> Unit = {},
        selectedDateTime: Calendar = Calendar.getInstance(),
        onDateTimeChanged: (Calendar) -> Unit = {},
        onOpenTimePicker: () -> Unit = {},
        onDateConfirmed: () -> Unit = {},
        isCategoryNudgeActive: Boolean = false,
        onCategoryNudgeSave: (Long?) -> Unit = {},
    ) {
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                AddTransactionDialogs(
                    showDatePicker = showDatePicker,
                    onDismissDatePicker = onDismissDatePicker,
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
                    onCategoryNudgeSave = onCategoryNudgeSave,
                    viewModel = viewModel,
                    goalViewModel = mockk(relaxed = true),
                    onOpenTimePicker = onOpenTimePicker,
                    onDateConfirmed = onDateConfirmed,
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

    private fun setupAddTransactionScreenWithForm(
        vm: TransactionViewModel,
        navController: NavController = mockk(relaxed = true),
        activeGoals: List<Goal> = emptyList(),
        initialTransactionType: String? = null,
        amount: String = "100",
    ) {
        val goalVm =
            mockk<GoalViewModel>(relaxed = true) {
                every { this@mockk.activeGoals } returns MutableStateFlow(activeGoals)
            }
        composeTestRule.setThemedContent {
            AddTransactionScreen(
                navController = navController,
                viewModel = vm,
                goalViewModel = goalVm,
                initialTransactionType = initialTransactionType,
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle {
            vm.onAddTransactionDescriptionChanged("Coffee")
            vm.onAddTransactionAmountChanged(amount)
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
        val saveCompleteCallback = slot<(Long?) -> Unit>()
        val savedIds = mutableListOf<Long?>()
        every { vm.createCategoryAndSaveNudge("Snacks", any(), any(), capture(saveCompleteCallback)) } just Runs

        renderAddTransactionDialogs(
            viewModel = vm,
            showCreateCategoryDialog = true,
            isCategoryNudgeActive = true,
            onCategoryNudgeSave = { savedIds += it },
        )

        typeCategoryNameAndConfirm("Snacks")

        verify { vm.createCategoryAndSaveNudge("Snacks", any(), any(), any()) }
        verify(exactly = 0) { vm.createCategory(any(), any(), any(), any()) }
        verify(exactly = 0) { vm.cancelCategoryNudge() }

        saveCompleteCallback.captured(1L)
        assertEquals(listOf<Long?>(1L), savedIds)
    }

    @Test
    fun addTransactionDialogs_doubleTapCreateDuringNudge_dispatchesOneCreate() {
        val vm = mockk<TransactionViewModel>(relaxed = true)
        var dismissCount = 0
        every { vm.createCategoryAndSaveNudge(any(), any(), any(), any()) } just Runs

        renderAddTransactionDialogs(
            viewModel = vm,
            showCreateCategoryDialog = true,
            isCategoryNudgeActive = true,
            onDismissCreateCategory = { dismissCount++ },
        )

        composeTestRule.onNodeWithText("Category Name").performTextInput("Snacks")
        composeTestRule.onNodeWithText("Create").performClick()
        composeTestRule.onNodeWithText("Create").performClick()
        composeTestRule.waitForIdle()

        verify(exactly = 1) { vm.createCategoryAndSaveNudge("Snacks", any(), any(), any()) }
        assertEquals(1, dismissCount)
    }

    @Test
    fun addTransactionDialogs_confirmingCreateCategoryWithoutNudge_onlySelectsCategory() {
        val vm = mockk<TransactionViewModel>(relaxed = true)
        val createdCallback = slot<(Category) -> Unit>()
        every { vm.createCategory("Snacks", any(), any(), capture(createdCallback)) } just Runs

        renderAddTransactionDialogs(
            viewModel = vm,
            showCreateCategoryDialog = true,
            isCategoryNudgeActive = false,
        )

        typeCategoryNameAndConfirm("Snacks")

        verify(exactly = 0) { vm.createCategoryAndSaveNudge(any(), any(), any(), any()) }
        createdCallback.captured(sampleCategory)
        verify { vm.onAddTransactionCategoryChanged(sampleCategory) }
    }

    @Test
    fun addTransactionDialogs_dismissAfterConfirmDuringNudge_doesNotCancelPendingSave() {
        val vm = mockk<TransactionViewModel>(relaxed = true)
        var dismissed = false
        every { vm.createCategoryAndSaveNudge(any(), any(), any(), any()) } just Runs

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
        every { vm.createCategoryAndSaveNudge(any(), any(), any(), any()) } just Runs
        setupAddTransactionScreenWithForm(vm)
        openCreateCategoryFromNudge()

        typeCategoryNameAndConfirm("Snacks")

        composeTestRule.onNodeWithText("Create New Category").assertDoesNotExist()
        assertNotNull(vm.showCategoryNudge.value)
        verify(exactly = 0) { vm.cancelCategoryNudge() }
    }

    private data class FailedNudgeCreate(
        val vm: TransactionViewModel,
        val categoryRepository: CategoryRepository,
        val transactionRepository: TransactionRepository,
        val navController: NavController,
    )

    private fun failCreateCategoryFromNudge(): FailedNudgeCreate {
        val categoryRepository =
            mockk<CategoryRepository>(relaxed = true) {
                coEvery { findByName("groceries") } returns sampleCategory
            }
        val transactionRepository = mockk<TransactionRepository>(relaxed = true)
        val navController = mockk<NavController>(relaxed = true)
        val vm =
            spyk(
                createTestTransactionViewModel(
                    predictions = emptyList(),
                    categoryRepository = categoryRepository,
                    transactionRepository = transactionRepository,
                ),
            )
        setupAddTransactionScreenWithForm(vm, navController = navController)
        openCreateCategoryFromNudge()
        typeCategoryNameAndConfirm("groceries")
        shadowOf(android.os.Looper.getMainLooper()).idle()
        composeTestRule.waitForIdle()
        return FailedNudgeCreate(vm, categoryRepository, transactionRepository, navController)
    }

    private fun createSnacksRepositoryStub(): Pair<CategoryRepository, TransactionRepository> {
        val snacksCategory = Category(id = 21, name = "Snacks", iconKey = "letter_default", colorKey = "blue_light")
        val categoryRepository =
            mockk<CategoryRepository>(relaxed = true) {
                coEvery { findByName("Snacks") } returns null
                coEvery { insert(any()) } returns 21L
                coEvery { getCategoryById(21) } returns snacksCategory
            }
        val transactionRepository =
            mockk<TransactionRepository>(relaxed = true) {
                coEvery { insertTransactionWithTagsAndImages(any(), any(), any()) } returns 7L
            }
        return categoryRepository to transactionRepository
    }

    @Test
    // Tall 320dp viewport: see addTransactionScreen_cancelCreateCategoryFromNudge_clearsNudgeAndSaveReopensCategorySheet.
    @Config(qualifiers = "w320dp-h1000dp")
    fun addTransactionScreen_duplicateCategoryNameFromNudge_endsNudgeAndSaveReopensCategorySheet() {
        val failed = failCreateCategoryFromNudge()

        composeTestRule.onNodeWithText("Create New Category").assertDoesNotExist()
        composeTestRule.onNodeWithText("Select Category").assertDoesNotExist()
        assertNull(failed.vm.showCategoryNudge.value)
        coVerify(exactly = 0) { failed.categoryRepository.insert(any()) }
        coVerify(exactly = 0) { failed.transactionRepository.insertTransactionWithTagsAndImages(any(), any(), any()) }

        composeTestRule.onNodeWithText("Save Transaction").performScrollTo().performClick()
        waitForPredictionText("Select Category")
        composeTestRule.onNodeWithText("Select Category").assertIsDisplayed()

        composeTestRule.onNodeWithText("Groceries").performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        composeTestRule.waitForIdle()

        coVerify(exactly = 1) {
            failed.transactionRepository.insertTransactionWithTagsAndImages(
                match { it.amount == 100.0 && it.categoryId == sampleCategory.id },
                any(),
                any(),
            )
        }
    }

    @Test
    // Tall 320dp viewport: see addTransactionScreen_cancelCreateCategoryFromNudge_clearsNudgeAndSaveReopensCategorySheet.
    @Config(qualifiers = "w320dp-h1000dp")
    fun addTransactionScreen_afterFailedCreateFromNudge_chipPickWithChangedAmountSavesNothing() {
        val failed = failCreateCategoryFromNudge()

        composeTestRule.runOnIdle {
            failed.vm.onAddTransactionAmountChanged("200")
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("category_select_chip").performScrollTo().performClick()
        waitForPredictionText("Select Category")
        composeTestRule.onNodeWithText("Groceries").performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        composeTestRule.waitForIdle()

        coVerify(exactly = 0) { failed.transactionRepository.insertTransactionWithTagsAndImages(any(), any(), any()) }
        assertEquals(sampleCategory.id, failed.vm.addTransactionCategory.value?.id)
        assertEquals("200", failed.vm.addTransactionAmount.value)
        assertNull(failed.vm.showCategoryNudge.value)
        verify(exactly = 0) { failed.navController.popBackStack() }
    }

    @Test
    // Tall 320dp viewport: see addTransactionScreen_cancelCreateCategoryFromNudge_clearsNudgeAndSaveReopensCategorySheet.
    @Config(qualifiers = "w320dp-h1000dp")
    fun addTransactionScreen_createCategoryFromNudge_savesOnceAndClearsFormThroughSharedCompletion() {
        val (categoryRepository, transactionRepository) = createSnacksRepositoryStub()
        val navController = mockk<NavController>(relaxed = true)
        val vm =
            spyk(
                createTestTransactionViewModel(
                    predictions = emptyList(),
                    categoryRepository = categoryRepository,
                    transactionRepository = transactionRepository,
                ),
            )
        setupAddTransactionScreenWithForm(vm, navController = navController)
        clearMocks(vm, answers = false, recordedCalls = true, verificationMarks = true)
        composeTestRule.runOnIdle { vm.onTagSelected(sampleTag) }
        composeTestRule.waitForIdle()

        openCreateCategoryFromNudge()
        typeCategoryNameAndConfirm("Snacks")
        shadowOf(android.os.Looper.getMainLooper()).idle()
        composeTestRule.waitForIdle()

        coVerify(exactly = 1) {
            transactionRepository.insertTransactionWithTagsAndImages(
                match { it.categoryId == 21 && it.amount == 100.0 },
                any(),
                any(),
            )
        }
        verify(exactly = 1) { vm.clearAddTransactionState() }
        assertEquals("", vm.addTransactionDescription.value)
        assertEquals("", vm.addTransactionAmount.value)
        assertNull(vm.addTransactionCategory.value)
        assertTrue(vm.selectedTags.value.isEmpty())
        assertFalse(vm.hasRestoredManualTransactionState())
        assertNull(vm.showCategoryNudge.value)
        verify(exactly = 1) { navController.popBackStack() }
    }

    @Test
    // Tall 320dp viewport: see addTransactionScreen_cancelCreateCategoryFromNudge_clearsNudgeAndSaveReopensCategorySheet.
    @Config(qualifiers = "w320dp-h1000dp")
    fun addTransactionScreen_createCategoryFromNudgeForIncomeAboveThreshold_showsGoalAllocationThenClearsOnce() {
        val (categoryRepository, transactionRepository) = createSnacksRepositoryStub()
        val navController = mockk<NavController>(relaxed = true)
        val goal = Goal(id = 1, name = "Emergency Fund", targetAmount = 10000.0, targetDate = null, accountId = sampleAccount.id)
        val vm =
            spyk(
                createTestTransactionViewModel(
                    predictions = emptyList(),
                    categoryRepository = categoryRepository,
                    transactionRepository = transactionRepository,
                ),
            )
        setupAddTransactionScreenWithForm(
            vm = vm,
            navController = navController,
            activeGoals = listOf(goal),
            initialTransactionType = "INCOME",
            amount = "6000",
        )
        clearMocks(vm, answers = false, recordedCalls = true, verificationMarks = true)

        openCreateCategoryFromNudge()
        typeCategoryNameAndConfirm("Snacks")
        shadowOf(android.os.Looper.getMainLooper()).idle()
        composeTestRule.waitForIdle()

        waitForPredictionText("Smart Allocation")
        composeTestRule.onNodeWithText("Smart Allocation").assertIsDisplayed()
        verify(exactly = 0) { navController.popBackStack() }
        verify(exactly = 0) { vm.clearAddTransactionState() }

        composeTestRule.onNodeWithText("Not Now").performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Smart Allocation").assertDoesNotExist()
        verify(exactly = 1) { vm.clearAddTransactionState() }
        assertFalse(vm.hasRestoredManualTransactionState())
        verify(exactly = 1) { navController.popBackStack() }
    }

    private fun createTestTransactionViewModel(
        predictions: List<MerchantPrediction>,
        categoryRepository: CategoryRepository? = null,
        transactionRepository: TransactionRepository? = null,
    ): TransactionViewModel =
        createTestTransactionViewModel(
            predictions = predictions,
            accounts = listOf(sampleAccount),
            categories = listOf(sampleCategory),
            tags = listOf(sampleTag),
            categoryRepository = categoryRepository,
            transactionRepository = transactionRepository,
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

    private data class CsvEditHarness(
        val vm: TransactionViewModel,
        val navController: NavController,
        val savedStateHandle: SavedStateHandle,
    )

    private fun renderCsvEditScreen(
        fields: Map<String, String>,
        lineNumber: Int = 5,
        accounts: List<Account> = listOf(sampleAccount),
        categories: List<Category> = listOf(sampleCategory),
        viewModel: TransactionViewModel? = null,
        hasPreviousEntry: Boolean = true,
    ): CsvEditHarness {
        val vm = viewModel ?: createTestTransactionViewModel(predictions = emptyList(), accounts = accounts, categories = categories)
        val savedStateHandle = SavedStateHandle()
        val prevEntry =
            if (hasPreviousEntry) {
                mockk<NavBackStackEntry>(relaxed = true) {
                    every { this@mockk.savedStateHandle } returns savedStateHandle
                }
            } else {
                null
            }
        val navController =
            mockk<NavController>(relaxed = true) {
                every { previousBackStackEntry } returns prevEntry
            }
        val json = Gson().toJson(fields)

        composeTestRule.setThemedContent {
            AddTransactionScreen(
                navController = navController,
                viewModel = vm,
                goalViewModel = goalViewModelStub(),
                isCsvEdit = true,
                csvLineNumber = lineNumber,
                initialDataJson = json,
            )
        }
        composeTestRule.waitForIdle()
        return CsvEditHarness(vm, navController, savedStateHandle)
    }

    private fun switchDatePickerToTextInputClearAndConfirm() {
        composeTestRule.onNodeWithContentDescription("Switch to text input mode").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextClearance()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("OK").performClick()
        composeTestRule.waitForIdle()
    }

    private fun clearDatePickerInputAndConfirmOk() {
        composeTestRule.onNodeWithTag("date_select_chip").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        switchDatePickerToTextInputClearAndConfirm()
    }

    private fun tapUpdateRowAndDecode(harness: CsvEditHarness): Map<String, String> {
        composeTestRule.onNodeWithTag("add_transaction_save_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        val encoded = harness.savedStateHandle.get<String>(CsvRowEdit.RESULT_FIELDS_KEY)
        assertNotNull(encoded)
        return CsvRowEdit.decode(encoded!!)
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun csvEdit_prefillsAmountWithoutDroppingInnerZeros() {
        val harness =
            renderCsvEditScreen(
                fields =
                    mapOf(
                        "Description" to "Coffee",
                        "Amount" to "100.05",
                        "Account" to sampleAccount.name,
                        "Category" to sampleCategory.name,
                    ),
            )

        assertEquals("100.05", harness.vm.addTransactionAmount.value)
        composeTestRule.onNodeWithTag("add_transaction_save_button").assertTextEquals("Update Row")
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun csvEdit_unreadableDateShowsPlaceholderAndOmitsDateOnSave() {
        val harness = renderCsvEditScreen(fields = mapOf("Date" to "31/12/2025", "Description" to "Coffee", "Amount" to "150"))

        composeTestRule.onNodeWithTag("date_select_chip").assertTextContains("Date")
        val result = tapUpdateRowAndDecode(harness)
        assertFalse(result.containsKey("Date"))
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun csvEdit_missingDateShowsPlaceholderAndOmitsDateOnSave() {
        val harness = renderCsvEditScreen(fields = mapOf("Description" to "Coffee", "Amount" to "150"))

        composeTestRule.onNodeWithTag("date_select_chip").assertTextContains("Date")
        val result = tapUpdateRowAndDecode(harness)
        assertFalse(result.containsKey("Date"))
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun csvEdit_readableDateShowsFormattedValueAndOmitsDateWhenNotPicked() {
        val rawDate = "2025-10-09 10:15:00"
        val expectedChip = FormatUtils.getFormatter("dd MMM", Locale.getDefault()).format(Date(CsvRowEdit.parseDate(rawDate)!!))
        val harness = renderCsvEditScreen(fields = mapOf("Date" to rawDate, "Description" to "Coffee", "Amount" to "150"))

        composeTestRule.onNodeWithTag("date_select_chip").assertTextContains(expectedChip)
        val result = tapUpdateRowAndDecode(harness)
        assertFalse(result.containsKey("Date"))
    }

    private fun confirmDatePicker(
        pickDay: Int? = null,
        confirmTime: Boolean = true,
    ) {
        composeTestRule.onNodeWithTag("date_select_chip").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        if (pickDay != null) {
            composeTestRule
                .onNode(hasText("November $pickDay, 2026", substring = true) and hasClickAction())
                .performClick()
            composeTestRule.waitForIdle()
        }
        composeTestRule.onNodeWithText("OK").performClick()
        composeTestRule.waitForIdle()
        if (confirmTime) {
            composeTestRule.onNodeWithText("Select Time").assertIsDisplayed()
            composeTestRule.onNodeWithText("OK").performClick()
        } else {
            composeTestRule.onNodeWithText("Cancel").performClick()
        }
        composeTestRule.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun csvEdit_confirmingDatePickerReturnsDateAndUpdatesUnreadableChip() {
        val harness = renderCsvEditScreen(fields = mapOf("Date" to "31/12/2025", "Description" to "Coffee", "Amount" to "150"))

        confirmDatePicker(confirmTime = false)

        val result = tapUpdateRowAndDecode(harness)
        val returnedDate = result["Date"]
        assertNotNull(returnedDate)
        val formattedChip = FormatUtils.getFormatter("dd MMM", Locale.getDefault()).format(Date(CsvRowEdit.parseDate(returnedDate)!!))
        composeTestRule.onNodeWithTag("date_select_chip").assertTextContains(formattedChip)
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun csvEdit_outOfRangeYearOpensPickerAndReturnsPickedDate() {
        val expectedYear = GregorianCalendar(TimeZone.getDefault()).get(Calendar.YEAR)
        val harness = renderCsvEditScreen(fields = mapOf("Date" to "09-10-2025 00:00:00", "Description" to "Coffee", "Amount" to "150"))

        composeTestRule.onNodeWithTag("date_select_chip").assertTextContains("Date")
        confirmDatePicker()

        val returnedDate = tapUpdateRowAndDecode(harness)["Date"]
        assertNotNull(returnedDate)
        assertTrue("Expected yyyy-MM-dd HH:mm:ss but got $returnedDate", returnedDate!!.matches(Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}""")))
        val parsed = CsvRowEdit.parseDate(returnedDate)
        assertNotNull(parsed)
        val pickedYear = GregorianCalendar(TimeZone.getDefault()).apply { timeInMillis = parsed!! }.get(Calendar.YEAR)
        assertEquals(expectedYear, pickedYear)
        assertTrue("Expected year $pickedYear in ${CsvRowEdit.PICKER_YEAR_RANGE}", pickedYear in CsvRowEdit.PICKER_YEAR_RANGE)
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun csvEdit_dateOkWithNoSelection_ignoresUnreadableRow() {
        val unreadableHarness =
            renderCsvEditScreen(fields = mapOf("Date" to "31/12/2025", "Description" to "Coffee", "Amount" to "150"))
        clearDatePickerInputAndConfirmOk()
        composeTestRule.onNodeWithText("Select Time").assertIsDisplayed()
        composeTestRule.onNodeWithText("OK").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("date_select_chip").assertTextContains("Date")
        assertFalse(tapUpdateRowAndDecode(unreadableHarness).containsKey("Date"))
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun csvEdit_dateOkWithNoSelection_keepsReadableRowDate() {
        val rawDate = "2025-10-09 10:15:00"
        val readableHarness = renderCsvEditScreen(fields = mapOf("Date" to rawDate, "Description" to "Coffee", "Amount" to "150"))
        clearDatePickerInputAndConfirmOk()
        composeTestRule.onNodeWithText("Select Time").assertIsDisplayed()
        composeTestRule.onNodeWithText("OK").performClick()
        composeTestRule.waitForIdle()
        val returnedDate = tapUpdateRowAndDecode(readableHarness)["Date"]
        assertEquals(rawDate, returnedDate)
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun csvEdit_omitsUnknownCategoryAndAccountWithoutDefaultFallback() {
        val vmWithDefault =
            spyk(
                createTestTransactionViewModel(
                    predictions = emptyList(),
                    accounts = listOf(sampleAccount),
                    categories = listOf(sampleCategory),
                ),
            ) {
                every { defaultAccount } returns MutableStateFlow(sampleAccount)
            }
        val unknownHarness =
            renderCsvEditScreen(
                fields = mapOf("Description" to "Coffee", "Amount" to "150", "Category" to "MissingCat", "Account" to "MissingAcc"),
                viewModel = vmWithDefault,
            )
        assertNull(unknownHarness.vm.addTransactionAccount.value)
        val unknownResult = tapUpdateRowAndDecode(unknownHarness)
        assertFalse(unknownResult.containsKey("Category"))
        assertFalse(unknownResult.containsKey("Account"))
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun csvEdit_returnsPickedCategoryAndAccount() {
        val pickedHarness =
            renderCsvEditScreen(
                fields = mapOf("Description" to "Coffee", "Amount" to "150", "Category" to "MissingCat", "Account" to "MissingAcc"),
            )
        composeTestRule.runOnIdle {
            pickedHarness.vm.onAddTransactionCategoryChanged(sampleCategory)
            pickedHarness.vm.onAddTransactionAccountChanged(sampleAccount)
        }
        composeTestRule.waitForIdle()
        val pickedResult = tapUpdateRowAndDecode(pickedHarness)
        assertEquals(sampleCategory.name, pickedResult["Category"])
        assertEquals(sampleAccount.name, pickedResult["Account"])
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun csvEdit_doesNotApplyHeuristicSuggestedCategory() {
        val csvHarness =
            renderCsvEditScreen(
                fields = mapOf("Description" to "Milk", "Amount" to "60", "Category" to "Unmatched"),
                categories = listOf(sampleCategory),
            )
        shadowOf(android.os.Looper.getMainLooper()).idleFor(600, TimeUnit.MILLISECONDS)
        composeTestRule.waitForIdle()
        assertNull(csvHarness.vm.addTransactionCategory.value)
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun normalMode_appliesHeuristicSuggestedCategory() {
        val normalVm =
            createTestTransactionViewModel(
                predictions = emptyList(),
                accounts = listOf(sampleAccount),
                categories = listOf(sampleCategory),
            )
        setupAddTransactionScreenWithForm(normalVm)
        composeTestRule.runOnIdle { normalVm.onAddTransactionDescriptionChanged("Milk") }
        shadowOf(android.os.Looper.getMainLooper()).idleFor(600, TimeUnit.MILLISECONDS)
        composeTestRule.waitForIdle()
        assertEquals(sampleCategory, normalVm.addTransactionCategory.value)
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun csvEdit_disablesSaveForNonPositiveOrNonNumericAmountsAndEnablesForPositive() {
        val cases = listOf("-50" to false, "0" to false, "abc" to false, "150" to true)
        var currentIndex by mutableStateOf(0)
        composeTestRule.setThemedContent {
            val (amount, _) = cases[currentIndex]
            key(currentIndex) {
                val vm =
                    remember {
                        createTestTransactionViewModel(
                            predictions = emptyList(),
                            accounts = listOf(sampleAccount),
                            categories = listOf(sampleCategory),
                        )
                    }
                val json = Gson().toJson(mapOf("Description" to "Coffee", "Amount" to amount))
                AddTransactionScreen(
                    navController = mockk(relaxed = true),
                    viewModel = vm,
                    goalViewModel = goalViewModelStub(),
                    isCsvEdit = true,
                    csvLineNumber = 5,
                    initialDataJson = json,
                )
            }
        }
        cases.forEachIndexed { index, (_, shouldBeEnabled) ->
            composeTestRule.runOnIdle { currentIndex = index }
            composeTestRule.waitForIdle()
            val button = composeTestRule.onNodeWithTag("add_transaction_save_button")
            if (shouldBeEnabled) button.assertIsEnabled() else button.assertIsNotEnabled()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun csvEdit_withDefaultLineAndNoPreviousBackStackEntry_popsWithoutSaving() {
        val vm = spyk(createTestTransactionViewModel(predictions = emptyList()))
        val harness =
            renderCsvEditScreen(
                fields = mapOf("Description" to "Coffee", "Amount" to "150"),
                lineNumber = -1,
                viewModel = vm,
                hasPreviousEntry = false,
            )

        composeTestRule.onNodeWithTag("add_transaction_save_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        verify(exactly = 0) {
            vm.onSaveTapped(any(), any(), any(), any(), any(), any(), any<TransactionType>(), any(), any())
        }
        verify(exactly = 1) { harness.navController.popBackStack() }
    }

    @Test
    fun orbitalChipsSection_withNullDateShowsDatePlaceholder() {
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                OrbitalChipsSection(
                    selectedCategory = null,
                    selectedAccount = null,
                    selectedDateTime = null,
                    notes = "",
                    tags = emptySet(),
                    imageCount = 0,
                    onCategoryClick = {},
                    onAccountClick = {},
                    onDateClick = {},
                    onNotesClick = {},
                    onTagsClick = {},
                    onAttachmentClick = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("date_select_chip").assertTextContains("Date")
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun addTransactionDialogs_datePickerOkCallsOnDateConfirmedWhenDateSelected() {
        var confirmedCount = 0
        var timePickerOpened = 0
        renderAddTransactionDialogs(
            showDatePicker = true,
            onOpenTimePicker = { timePickerOpened++ },
            onDateConfirmed = { confirmedCount++ },
        )

        composeTestRule.onNodeWithText("OK").performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, confirmedCount)
        assertEquals(1, timePickerOpened)
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun addTransactionDialogs_datePickerOkWithoutSelectionDoesNotCallOnDateConfirmed() {
        var confirmedCount = 0
        var timePickerOpened = 0
        renderAddTransactionDialogs(
            showDatePicker = true,
            onOpenTimePicker = { timePickerOpened++ },
            onDateConfirmed = { confirmedCount++ },
        )
        switchDatePickerToTextInputClearAndConfirm()
        assertEquals(0, confirmedCount)
        assertEquals(1, timePickerOpened)
    }

    private fun assertDatePickerResult(
        zoneId: String,
        hour: Int,
        minute: Int,
        pickDay: Int?,
        expectedDay: Int,
    ) {
        withDefaultTimeZone(zoneId) {
            val initial =
                Calendar.getInstance().apply {
                    clear()
                    set(2026, Calendar.NOVEMBER, 12, hour, minute, 7)
                    set(Calendar.MILLISECOND, 123)
                }
            var emitted: Calendar? = null

            renderAddTransactionDialogs(
                showDatePicker = true,
                selectedDateTime = initial,
                onDateTimeChanged = { emitted = it },
            )

            composeTestRule
                .onNode(hasText("November 12, 2026", substring = true) and hasClickAction())
                .assertIsSelected()
            if (pickDay != null) {
                composeTestRule
                    .onNode(hasText("November $pickDay, 2026", substring = true) and hasClickAction())
                    .performClick()
                composeTestRule.waitForIdle()
            }
            composeTestRule.onNodeWithText("OK").performClick()
            composeTestRule.waitForIdle()

            val result = emitted
            assertNotNull(result)
            assertEquals(2026, result!!.get(Calendar.YEAR))
            assertEquals(Calendar.NOVEMBER, result.get(Calendar.MONTH))
            assertEquals(expectedDay, result.get(Calendar.DAY_OF_MONTH))
            assertEquals(hour, result.get(Calendar.HOUR_OF_DAY))
            assertEquals(minute, result.get(Calendar.MINUTE))
            assertEquals(7, result.get(Calendar.SECOND))
            assertEquals(123, result.get(Calendar.MILLISECOND))
            assertEquals(zoneId, result.timeZone.id)
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun addTransactionDialogs_datePickerOk_keepsDayAt0000_inAsiaKolkata() =
        assertDatePickerResult("Asia/Kolkata", hour = 0, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun addTransactionDialogs_datePickerOk_keepsDayAt0529_inAsiaKolkata() =
        assertDatePickerResult("Asia/Kolkata", hour = 5, minute = 29, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun addTransactionDialogs_datePickerOk_keepsDayAt1000_inAmericaNewYork() =
        assertDatePickerResult("America/New_York", hour = 10, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun addTransactionDialogs_datePickerOk_keepsDayAt2200_inAmericaNewYork() =
        assertDatePickerResult("America/New_York", hour = 22, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun addTransactionDialogs_datePickerPick15_savesPickedDay_inAmericaNewYork() =
        assertDatePickerResult("America/New_York", hour = 10, minute = 0, pickDay = 15, expectedDay = 15)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun addTransactionDialogs_datePickerPick15_savesPickedDay_inUtc() =
        assertDatePickerResult("UTC", hour = 10, minute = 0, pickDay = 15, expectedDay = 15)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun addTransactionDialogs_datePickerPick15_savesPickedDay_inAsiaKolkata() =
        assertDatePickerResult("Asia/Kolkata", hour = 10, minute = 0, pickDay = 15, expectedDay = 15)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun addTransactionDialogs_datePickerOk_keepsDaytimeValue_inAsiaKolkata() =
        assertDatePickerResult("Asia/Kolkata", hour = 14, minute = 0, pickDay = null, expectedDay = 12)

    private fun assertCsvDatePickerReturns(
        zoneId: String,
        rawDate: String,
        pickDay: Int?,
        expectedDate: String,
    ) {
        withDefaultTimeZone(
            zoneId,
            FormatUtils.timestampFormatter,
            FormatUtils.getFormatter("dd MMM", Locale.getDefault()),
        ) {
            val harness =
                renderCsvEditScreen(
                    fields = mapOf("Date" to rawDate, "Description" to "Coffee", "Amount" to "150"),
                )

            confirmDatePicker(pickDay = pickDay, confirmTime = true)

            assertEquals(expectedDate, tapUpdateRowAndDecode(harness)["Date"])
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun csvEdit_dateOkWithoutChange_keepsMidnightRowDate_inAsiaKolkata() =
        assertCsvDatePickerReturns(
            zoneId = "Asia/Kolkata",
            rawDate = "2026-11-12 00:00:00",
            pickDay = null,
            expectedDate = "2026-11-12 00:00:00",
        )

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun csvEdit_datePick15_returnsPickedDay_inAmericaNewYork() =
        assertCsvDatePickerReturns(
            zoneId = "America/New_York",
            rawDate = "2026-11-12 00:00:00",
            pickDay = 15,
            expectedDate = "2026-11-15 00:00:00",
        )

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun csvEdit_datePick15_returnsPickedDay_inAsiaKolkata() =
        assertCsvDatePickerReturns(
            zoneId = "Asia/Kolkata",
            rawDate = "2026-11-12 00:00:00",
            pickDay = 15,
            expectedDate = "2026-11-15 00:00:00",
        )

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun csvEdit_dateOkWithoutChange_keepsLowerBoundaryYear_inAsiaKolkata() =
        assertCsvDatePickerReturns(
            zoneId = "Asia/Kolkata",
            rawDate = "1900-01-01 00:00:00",
            pickDay = null,
            expectedDate = "1900-01-01 00:00:00",
        )

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun csvEdit_dateOkWithoutChange_keepsUpperBoundaryYear_inAsiaKolkata() =
        assertCsvDatePickerReturns(
            zoneId = "Asia/Kolkata",
            rawDate = "2100-12-31 00:00:00",
            pickDay = null,
            expectedDate = "2100-12-31 00:00:00",
        )
}
