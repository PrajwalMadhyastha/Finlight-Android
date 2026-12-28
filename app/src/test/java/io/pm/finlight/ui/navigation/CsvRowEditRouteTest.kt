package io.pm.finlight.ui.navigation

import android.os.Build
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import io.pm.finlight.CsvRowStatus
import io.pm.finlight.CsvValidationReport
import io.pm.finlight.ReviewableRow
import io.pm.finlight.TestApplication
import io.pm.finlight.TransactionViewModel
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.ui.createTestTransactionViewModel
import io.pm.finlight.ui.goalViewModelStub
import io.pm.finlight.ui.setThemedContent
import io.pm.finlight.ui.viewmodel.SettingsViewModel
import io.pm.finlight.utils.CsvRowEdit
import io.pm.finlight.utils.FINLIGHT_CSV_HEADER
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Regression tests for #551: editing a CSV import review row must return the edited fields to
 * `CsvValidationScreen` via `SavedStateHandle` without saving a transaction directly to the DB.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class CsvRowEditRouteTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val initialRow =
        ReviewableRow(
            lineNumber = 3,
            rowData =
                listOf(
                    "7",
                    "",
                    "2025-10-09 10:00:00",
                    "Coffee",
                    "150.0",
                    "expense",
                    "UnknownCat",
                    "UnknownAcc",
                    "Morning latte",
                    "true",
                    "Work",
                ),
            status = CsvRowStatus.NEEDS_BOTH_CREATION,
            statusMessage = "New Account & Category will be created.",
        )

    private lateinit var settingsViewModel: SettingsViewModel
    private lateinit var transactionViewModel: TransactionViewModel
    private lateinit var navController: NavHostController

    @After
    fun tearDown() {
        ServiceLocator.reset()
    }

    private fun openCsvValidationRoute(row: ReviewableRow = initialRow) {
        val reportFlow =
            MutableStateFlow<CsvValidationReport?>(
                CsvValidationReport(
                    header = FINLIGHT_CSV_HEADER,
                    reviewableRows = listOf(row),
                    totalRowCount = 1,
                ),
            )
        settingsViewModel =
            mockk<SettingsViewModel>(relaxed = true) {
                every { csvValidationReport } returns reportFlow
            }
        transactionViewModel = spyk(createTestTransactionViewModel(predictions = emptyList()))

        ServiceLocator.setSettingsViewModel(settingsViewModel)
        ServiceLocator.setTransactionViewModel(transactionViewModel)
        ServiceLocator.setGoalViewModel(goalViewModelStub())

        composeTestRule.setThemedContent {
            navController = rememberNavController()
            NavHost(navController = navController, startDestination = "csv_validation_screen") {
                settingsNavGraph(navController)
                transactionsNavGraph(navController)
            }
        }
        composeTestRule.waitForIdle()
    }

    private fun openRowAndSave() {
        composeTestRule.onNodeWithText("Line 3: ", substring = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("add_transaction_save_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun editingARow_returnsItToReviewWithoutSavingATransaction() {
        openCsvValidationRoute()

        openRowAndSave()

        verify(exactly = 0) {
            transactionViewModel.onSaveTapped(
                description = any(),
                amountStr = any(),
                accountId = any(),
                categoryId = any(),
                notes = any(),
                date = any(),
                transactionType = any<io.pm.finlight.TransactionType>(),
                imageUris = any(),
                onSaveComplete = any(),
            )
        }
        verify(exactly = 1) {
            settingsViewModel.applyCsvRowEdit(
                3,
                mapOf(
                    "Description" to "Coffee",
                    "Amount" to "150",
                    "Type" to "expense",
                    "Notes" to "Morning latte",
                ),
            )
        }
        composeTestRule.onNodeWithText("Review CSV Import").assertExists()
    }

    @Test
    fun secondEditOfSameRow_isAlsoDelivered() {
        openCsvValidationRoute()

        openRowAndSave()
        openRowAndSave()

        verify(exactly = 2) { settingsViewModel.applyCsvRowEdit(3, any()) }
    }

    @Test
    fun cancellingAfterEdit_clearsReportAndNeverCommitsImport() {
        openCsvValidationRoute()

        openRowAndSave()
        composeTestRule.onNodeWithText("Cancel").performClick()
        composeTestRule.waitForIdle()

        verify(exactly = 1) { settingsViewModel.clearCsvValidationReport() }
        verify(exactly = 0) { settingsViewModel.commitCsvImport(any()) }
    }

    @Test
    fun fieldsKeyWithoutLineKey_doesNotApplyEdit() {
        openCsvValidationRoute()

        composeTestRule.runOnIdle {
            navController.currentBackStackEntry?.savedStateHandle?.set(
                CsvRowEdit.RESULT_FIELDS_KEY,
                CsvRowEdit.encode(mapOf("Description" to "Tea")),
            )
        }
        composeTestRule.waitForIdle()

        verify(exactly = 0) { settingsViewModel.applyCsvRowEdit(any(), any()) }
    }

    @Test
    fun lineKeyAlone_isIdempotentAndSubsequentRealEditAppliesWithItsOwnLine() {
        openCsvValidationRoute()

        composeTestRule.runOnIdle {
            navController.currentBackStackEntry?.savedStateHandle?.set(CsvRowEdit.RESULT_LINE_KEY, 99)
        }
        composeTestRule.waitForIdle()
        verify(exactly = 0) { settingsViewModel.applyCsvRowEdit(any(), any()) }

        openRowAndSave()
        verify(exactly = 1) { settingsViewModel.applyCsvRowEdit(3, any()) }
        verify(exactly = 0) { settingsViewModel.applyCsvRowEdit(99, any()) }
    }
}
