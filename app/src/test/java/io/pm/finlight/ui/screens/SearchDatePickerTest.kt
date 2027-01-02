package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.pm.finlight.TestApplication
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.ui.datePickerDayNode
import io.pm.finlight.ui.formatDatePickerDayLabel
import io.pm.finlight.ui.searchViewModelStub
import io.pm.finlight.ui.setThemedContent
import io.pm.finlight.ui.viewmodel.SearchUiState
import io.pm.finlight.ui.viewmodel.SearchViewModel
import io.pm.finlight.utils.withDefaultTimeZone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.util.Calendar

/**
 * Regression tests for #584: the Search Start/End Date pickers must open on the local day stored in the filter and
 * hand back that day's local start (00:00:00.000) / end (23:59:59.999), whatever the device zone's UTC offset.
 */
@RunWith(AndroidJUnit4::class)
@Config(
    sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE],
    application = TestApplication::class,
    qualifiers = "en-rUS-w420dp-h2400dp",
)
class SearchDatePickerTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @After
    fun tearDown() {
        ServiceLocator.reset()
    }

    @Test
    fun startDatePicker_okWithoutChange_keepsDay_inAsiaKolkata() = assertPickerConfirms(KOLKATA, Picker.START, seededDay = 12, expectedDay = 12)

    @Test
    fun endDatePicker_okWithoutChange_keepsDay_inAsiaKolkata() = assertPickerConfirms(KOLKATA, Picker.END, seededDay = 12, expectedDay = 12)

    @Test
    fun endDatePicker_okWithoutChange_keepsDay_inAmericaNewYork() = assertPickerConfirms(NEW_YORK, Picker.END, seededDay = 12, expectedDay = 12)

    @Test
    fun startDatePicker_pick15_storesStartOfLocalDay_inAmericaNewYork() =
        assertPickerConfirms(NEW_YORK, Picker.START, seededDay = 12, pickDay = 15, expectedDay = 15)

    @Test
    fun endDatePicker_pick15_storesEndOfLocalDay_inAsiaKolkata() =
        assertPickerConfirms(KOLKATA, Picker.END, seededDay = 12, pickDay = 15, expectedDay = 15)

    @Test
    fun startDatePicker_withNoDate_okPassesNull() = assertPickerConfirms(KOLKATA, Picker.START, seededDay = null, expectedDay = null)

    @Test
    fun endDatePicker_withNoDate_okPassesNull() = assertPickerConfirms(KOLKATA, Picker.END, seededDay = null, expectedDay = null)

    @Test
    fun startDatePicker_afterDrilldown_highlightsDrilledDay_inAsiaKolkata() {
        withDefaultTimeZone(KOLKATA) {
            // Mirrors what SearchViewModel.init stores for a calendar drill-down on 12 Nov.
            val state =
                SearchUiState(
                    startDate = dayBoundary(KOLKATA, Picker.START, 12),
                    endDate = dayBoundary(KOLKATA, Picker.END, 12),
                    displayDate = "November 12, 2026",
                    isDrilldown = true,
                    showStartDatePicker = true,
                )
            render(MutableStateFlow(state))

            composeTestRule.datePickerDayNode(dayLabel(12)).assertIsSelected()
        }
    }

    @Test
    fun startDatePicker_reopenAndOkTwice_keepsDay_inAsiaKolkata() = assertReopenKeepsDay(Picker.START)

    @Test
    fun endDatePicker_reopenAndOkTwice_keepsDay_inAsiaKolkata() = assertReopenKeepsDay(Picker.END)

    private enum class Picker { START, END }

    private fun render(uiState: MutableStateFlow<SearchUiState>): SearchViewModel {
        val vm = searchViewModelStub(uiState)
        composeTestRule.setThemedContent {
            SearchScreen(
                navController = mockk(relaxed = true),
                searchViewModel = vm,
                transactionViewModel = mockk(relaxed = true),
                focusSearch = false,
                expandFilters = false,
                safeToSpend = null,
            )
        }
        return vm
    }

    private fun seededState(
        zoneId: String,
        picker: Picker,
        day: Int?,
    ): SearchUiState {
        val millis = day?.let { dayBoundary(zoneId, picker, it) }
        return when (picker) {
            Picker.START -> SearchUiState(startDate = millis, showStartDatePicker = true)
            Picker.END -> SearchUiState(endDate = millis, showEndDatePicker = true)
        }
    }

    /** Opens [picker] seeded on [seededDay], optionally taps [pickDay], presses OK and checks what the VM got. */
    private fun assertPickerConfirms(
        zoneId: String,
        picker: Picker,
        seededDay: Int?,
        expectedDay: Int?,
        pickDay: Int? = null,
    ) = withDefaultTimeZone(zoneId) {
        val vm = render(MutableStateFlow(seededState(zoneId, picker, seededDay)))

        seededDay?.let { composeTestRule.datePickerDayNode(dayLabel(it)).assertIsSelected() }
        pickDay?.let { composeTestRule.datePickerDayNode(dayLabel(it)).performClick() }
        pressOk()

        val expected = expectedDay?.let { dayBoundary(zoneId, picker, it) }
        when (picker) {
            Picker.START -> verify { vm.onStartDateSelected(expected) }
            Picker.END -> verify { vm.onEndDateSelected(expected) }
        }
    }

    /**
     * Stateful stub: OK writes the picked value back into the UI state, the picker is reopened from that state and OK
     * is pressed again. The filter must still sit on 12 Nov after both round trips.
     */
    private fun assertReopenKeepsDay(picker: Picker) =
        withDefaultTimeZone(KOLKATA) {
            val uiState = MutableStateFlow(seededState(KOLKATA, picker, 12))
            val vm = render(uiState)
            every { vm.onStartDateSelected(any()) } answers { uiState.update { it.copy(startDate = firstArg()) } }
            every { vm.onEndDateSelected(any()) } answers { uiState.update { it.copy(endDate = firstArg()) } }
            every { vm.onShowStartDatePicker(any()) } answers { uiState.update { it.copy(showStartDatePicker = firstArg()) } }
            every { vm.onShowEndDatePicker(any()) } answers { uiState.update { it.copy(showEndDatePicker = firstArg()) } }
            val expected = dayBoundary(KOLKATA, picker, 12)

            repeat(2) { round ->
                if (round > 0) {
                    when (picker) {
                        Picker.START -> vm.onShowStartDatePicker(true)
                        Picker.END -> vm.onShowEndDatePicker(true)
                    }
                    composeTestRule.waitForIdle()
                }
                composeTestRule.datePickerDayNode(dayLabel(12)).assertIsSelected()
                pressOk()
                val stored =
                    when (picker) {
                        Picker.START -> uiState.value.startDate
                        Picker.END -> uiState.value.endDate
                    }
                assertEquals("round ${round + 1}", expected, stored)
            }
        }

    private fun pressOk() {
        composeTestRule.onNodeWithText("OK").performClick()
        composeTestRule.waitForIdle()
    }

    private fun dayLabel(day: Int): String = formatDatePickerDayLabel(2026, Calendar.NOVEMBER, day)

    private fun dayBoundary(
        zoneId: String,
        picker: Picker,
        day: Int,
    ): Long {
        val date = LocalDate.of(2026, 11, day)
        val zone = ZoneId.of(zoneId)
        val dateTime =
            when (picker) {
                Picker.START -> date.atStartOfDay(zone)
                Picker.END -> date.atTime(23, 59, 59, 999_000_000).atZone(zone)
            }
        return dateTime.toInstant().toEpochMilli()
    }

    private companion object {
        const val KOLKATA = "Asia/Kolkata"
        const val NEW_YORK = "America/New_York"
    }
}
