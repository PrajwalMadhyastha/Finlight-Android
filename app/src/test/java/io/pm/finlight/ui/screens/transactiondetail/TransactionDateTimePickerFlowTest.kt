package io.pm.finlight.ui.screens.transactiondetail

import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.pm.finlight.TestApplication
import io.pm.finlight.TransactionViewModel
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.ui.assertCalendarMatches
import io.pm.finlight.ui.buildLocalTestCalendar
import io.pm.finlight.ui.clearDatePickerTextInputAndConfirmOk
import io.pm.finlight.ui.datePickerDayNode
import io.pm.finlight.ui.formatDatePickerDayLabel
import io.pm.finlight.ui.privacyTestDetails
import io.pm.finlight.ui.privacyTestTransaction
import io.pm.finlight.ui.screens.TransactionDetailScreen
import io.pm.finlight.ui.stubTransactionScreenFlows
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import io.pm.finlight.ui.viewmodel.SettingsViewModel
import io.pm.finlight.utils.FormatUtils
import io.pm.finlight.utils.withDefaultTimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.Date

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class TransactionDateTimePickerFlowTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var vm: TransactionViewModel
    private lateinit var navController: NavController

    @Before
    fun setUp() {
        vm = mockk(relaxed = true)
        navController =
            mockk(relaxed = true) {
                every { currentBackStackEntry } returns null
            }
        ServiceLocator.setSettingsViewModel(mockk<SettingsViewModel>(relaxed = true))
    }

    @After
    fun tearDown() {
        ServiceLocator.reset()
    }

    private fun renderDatePickerFlow(
        initialDateTime: Calendar,
        showDatePicker: Boolean = true,
        showTimePicker: Boolean = false,
        onDateSelected: (Calendar) -> Unit = {},
        onTimeSelected: (Calendar) -> Unit = {},
        onDismissDatePicker: () -> Unit = {},
    ) {
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                TransactionDateTimePickerFlow(
                    showDatePicker = showDatePicker,
                    showTimePicker = showTimePicker,
                    initialDateTime = initialDateTime,
                    popupContainerColor = Color.White,
                    onDateSelected = onDateSelected,
                    onTimeSelected = onTimeSelected,
                    onDismissDatePicker = onDismissDatePicker,
                    onDismissTimePicker = {},
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    private fun assertDateConfirmResult(
        zoneId: String,
        hour: Int,
        minute: Int,
        pickDay: Int?,
        expectedDay: Int,
    ) {
        withDefaultTimeZone(zoneId) {
            val initial = buildLocalTestCalendar(hour = hour, minute = minute)
            val originalMillis = initial.timeInMillis
            var emitted: Calendar? = null

            renderDatePickerFlow(
                initialDateTime = initial,
                onDateSelected = { emitted = it },
            )

            composeTestRule.datePickerDayNode("November 12, 2026").assertIsSelected()
            if (pickDay != null) {
                composeTestRule.datePickerDayNode("November $pickDay, 2026").performClick()
                composeTestRule.waitForIdle()
            }
            composeTestRule.onNodeWithText("OK").performClick()
            composeTestRule.waitForIdle()

            assertCalendarMatches(
                actual = emitted,
                expectedZoneId = zoneId,
                day = expectedDay,
                hour = hour,
                minute = minute,
            )
            assertEquals("initialDateTime must not be mutated", originalMillis, initial.timeInMillis)
        }
    }

    private fun renderDetailScreenWithDate(millis: Long) {
        stubTransactionScreenFlows(
            vm,
            details = privacyTestDetails(privacyTestTransaction(id = 1, date = millis)),
        )
        composeTestRule.setContent {
            TransactionDetailScreen(
                navController = navController,
                transactionId = 1,
                viewModel = vm,
                accountViewModel = mockk(relaxed = true),
            )
        }
        composeTestRule.waitForIdle()
    }

    private fun assertScreenDateTimeConfirmResult(
        zoneId: String,
        year: Int = 2026,
        month: Int = Calendar.NOVEMBER,
        day: Int = 12,
        hour: Int,
        minute: Int,
        pickDay: Int?,
        expectedDay: Int,
    ) {
        withDefaultTimeZone(zoneId, FormatUtils.fullDateTimeFormatter) {
            val initial = buildLocalTestCalendar(year = year, month = month, day = day, hour = hour, minute = minute)
            val expected = buildLocalTestCalendar(year = year, month = month, day = expectedDay, hour = hour, minute = minute)
            val headerText = FormatUtils.fullDateTimeFormatter.format(Date(initial.timeInMillis))

            renderDetailScreenWithDate(initial.timeInMillis)

            composeTestRule.onNodeWithText(headerText).performClick()
            composeTestRule.waitForIdle()
            composeTestRule.datePickerDayNode(formatDatePickerDayLabel(year, month, day)).assertIsSelected()

            if (pickDay != null) {
                composeTestRule.datePickerDayNode(formatDatePickerDayLabel(year, month, pickDay)).performClick()
                composeTestRule.waitForIdle()
            }
            composeTestRule.onNodeWithText("OK").performClick()
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithText("Select Time").assertIsDisplayed()
            composeTestRule.onNodeWithText("OK").performClick()
            composeTestRule.waitForIdle()

            verify(exactly = 1) { vm.updateTransactionDate(1, expected.timeInMillis) }
        }
    }

    // --- Flow-level date confirmation tests ---

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_dateOkUnchanged_0000_inAsiaKolkata() =
        assertDateConfirmResult("Asia/Kolkata", hour = 0, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_dateOkUnchanged_0100_inAsiaKolkata() =
        assertDateConfirmResult("Asia/Kolkata", hour = 1, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_dateOkUnchanged_0200_inAsiaKolkata() =
        assertDateConfirmResult("Asia/Kolkata", hour = 2, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_dateOkUnchanged_0529_inAsiaKolkata() =
        assertDateConfirmResult("Asia/Kolkata", hour = 5, minute = 29, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_dateOkUnchanged_1400_inAsiaKolkata() =
        assertDateConfirmResult("Asia/Kolkata", hour = 14, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_dateOkUnchanged_1845_inAsiaKolkata() =
        assertDateConfirmResult("Asia/Kolkata", hour = 18, minute = 45, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_datePick15_1400_inAsiaKolkata() =
        assertDateConfirmResult("Asia/Kolkata", hour = 14, minute = 0, pickDay = 15, expectedDay = 15)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_datePick15_1845_inAsiaKolkata() =
        assertDateConfirmResult("Asia/Kolkata", hour = 18, minute = 45, pickDay = 15, expectedDay = 15)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_dateOkUnchanged_1000_inAmericaNewYork() =
        assertDateConfirmResult("America/New_York", hour = 10, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_dateOkUnchanged_2200_inAmericaNewYork() =
        assertDateConfirmResult("America/New_York", hour = 22, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_datePick15_1000_inAmericaNewYork() =
        assertDateConfirmResult("America/New_York", hour = 10, minute = 0, pickDay = 15, expectedDay = 15)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_datePick15_1000_inUtc() =
        assertDateConfirmResult("UTC", hour = 10, minute = 0, pickDay = 15, expectedDay = 15)

    // --- Flow-level edge cases ---

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_timeOnlyConfirm_keepsOriginalDayAndDoesNotMutateInput() {
        withDefaultTimeZone("Asia/Kolkata") {
            val initial = buildLocalTestCalendar(hour = 0, minute = 30)
            val originalMillis = initial.timeInMillis
            var emitted: Calendar? = null

            renderDatePickerFlow(
                initialDateTime = initial,
                showDatePicker = false,
                showTimePicker = true,
                onTimeSelected = { emitted = it },
            )
            composeTestRule.onNodeWithText("OK").performClick()
            composeTestRule.waitForIdle()

            assertCalendarMatches(
                actual = emitted,
                expectedZoneId = "Asia/Kolkata",
                day = 12,
                hour = 0,
                minute = 30,
            )
            assertNotSame(initial, emitted)
            assertEquals(originalMillis, emitted!!.timeInMillis)
            assertEquals(originalMillis, initial.timeInMillis)
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_dateTextInputCleared_doesNotCallOnDateSelected() {
        withDefaultTimeZone("Asia/Kolkata") {
            var emitted: Calendar? = null
            renderDatePickerFlow(
                initialDateTime = buildLocalTestCalendar(hour = 10, minute = 0),
                onDateSelected = { emitted = it },
            )
            composeTestRule.clearDatePickerTextInputAndConfirmOk()

            assertNull(emitted)
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun flow_dateCancel_callsDismissAndDoesNotEmit() {
        withDefaultTimeZone("Asia/Kolkata") {
            var dismissed = false
            var selected = false
            renderDatePickerFlow(
                initialDateTime = buildLocalTestCalendar(hour = 10, minute = 0),
                onDateSelected = { selected = true },
                onDismissDatePicker = { dismissed = true },
            )
            composeTestRule.onNodeWithText("Cancel").performClick()
            composeTestRule.waitForIdle()

            assertTrue(dismissed)
            assertFalse(selected)
        }
    }

    // --- Screen-level tests ---

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun transactionDetail_dateAndTimeOkWithoutChange_0000_inAsiaKolkata() =
        assertScreenDateTimeConfirmResult("Asia/Kolkata", hour = 0, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun transactionDetail_dateAndTimeOkWithoutChange_0100_inAsiaKolkata() =
        assertScreenDateTimeConfirmResult("Asia/Kolkata", hour = 1, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun transactionDetail_dateAndTimeOkWithoutChange_0200_inAsiaKolkata() =
        assertScreenDateTimeConfirmResult("Asia/Kolkata", hour = 2, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun transactionDetail_dateAndTimeOkWithoutChange_0529_inAsiaKolkata() =
        assertScreenDateTimeConfirmResult("Asia/Kolkata", hour = 5, minute = 29, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun transactionDetail_dateAndTimeOkWithoutChange_1400_inAsiaKolkata() =
        assertScreenDateTimeConfirmResult("Asia/Kolkata", hour = 14, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun transactionDetail_dateAndTimeOkWithoutChange_1000_inAmericaNewYork() =
        assertScreenDateTimeConfirmResult("America/New_York", hour = 10, minute = 0, pickDay = null, expectedDay = 12)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun transactionDetail_pickOtherDay_savesPickedDayAt1845_inAsiaKolkata() =
        assertScreenDateTimeConfirmResult("Asia/Kolkata", hour = 18, minute = 45, pickDay = 15, expectedDay = 15)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun transactionDetail_pickOtherDay_savesPickedDayAt1400_inAsiaKolkata() =
        assertScreenDateTimeConfirmResult("Asia/Kolkata", hour = 14, minute = 0, pickDay = 15, expectedDay = 15)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun transactionDetail_newYork_pickOtherDay_savesPickedDay() =
        assertScreenDateTimeConfirmResult("America/New_York", hour = 10, minute = 0, pickDay = 15, expectedDay = 15)

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun transactionDetail_monthBoundary_keepsFirstOfMonth_inAsiaKolkata() =
        assertScreenDateTimeConfirmResult(
            zoneId = "Asia/Kolkata",
            month = Calendar.NOVEMBER,
            day = 1,
            hour = 0,
            minute = 30,
            pickDay = null,
            expectedDay = 1,
        )

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h915dp")
    fun transactionDetail_dateOkThenTimeCancel_savesNothingAndHeaderKeepsStoredValue() {
        withDefaultTimeZone("Asia/Kolkata", FormatUtils.fullDateTimeFormatter) {
            val initial = buildLocalTestCalendar(day = 12, hour = 1, minute = 0)
            val headerText = FormatUtils.fullDateTimeFormatter.format(Date(initial.timeInMillis))

            renderDetailScreenWithDate(initial.timeInMillis)

            composeTestRule.onNodeWithText(headerText).performClick()
            composeTestRule.waitForIdle()
            composeTestRule.datePickerDayNode("November 12, 2026").assertIsSelected()
            composeTestRule.datePickerDayNode("November 15, 2026").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("OK").performClick()
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithText("Select Time").assertIsDisplayed()
            composeTestRule.onNodeWithText("Cancel").performClick()
            composeTestRule.waitForIdle()

            verify(exactly = 0) { vm.updateTransactionDate(any(), any()) }
            composeTestRule.onNodeWithText(headerText).assertIsDisplayed()

            // Reopen the flow and confirm pendingDateTime was cleared (12 Nov highlighted, not 15 Nov).
            composeTestRule.onNodeWithText(headerText).performClick()
            composeTestRule.waitForIdle()
            composeTestRule.datePickerDayNode("November 12, 2026").assertIsSelected()
        }
    }
}
