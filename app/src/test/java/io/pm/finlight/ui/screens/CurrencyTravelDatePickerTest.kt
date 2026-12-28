package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.pm.finlight.TestApplication
import io.pm.finlight.TravelModeSettings
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.ui.currencyViewModelStub
import io.pm.finlight.ui.sampleTripWithStats
import io.pm.finlight.ui.setThemedContent
import io.pm.finlight.utils.FormatUtils
import io.pm.finlight.utils.withDefaultTimeZone
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@RunWith(AndroidJUnit4::class)
@Config(
    sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE],
    application = TestApplication::class,
    qualifiers = "en-rUS-w420dp-h2400dp",
)
class CurrencyTravelDatePickerTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @After
    fun tearDown() {
        ServiceLocator.reset()
    }

    @Test
    fun tripDates_keepPickedDay_inAmericaNewYork() = assertPickedDatesKept("America/New_York")

    @Test
    fun tripDates_keepPickedDay_inUtc() = assertPickedDatesKept("UTC")

    @Test
    fun tripDates_keepPickedDay_inAsiaKolkata() = assertPickedDatesKept("Asia/Kolkata")

    private fun assertPickedDatesKept(zoneId: String) {
        val zone = ZoneId.of(zoneId)
        val labelFormatter = FormatUtils.getFormatter("dd MMM, yyyy", Locale.US)

        withDefaultTimeZone(zoneId, labelFormatter) {
            val initialStart = LocalDate.of(2026, 11, 10).atStartOfDay(zone).toInstant().toEpochMilli()
            val initialEnd = LocalDate.of(2026, 11, 20).atTime(23, 59, 59, 999_000_000).atZone(zone).toInstant().toEpochMilli()
            val trip = sampleTripWithStats().copy(startDate = initialStart, endDate = initialEnd)
            val vm = currencyViewModelStub(tripToEdit = MutableStateFlow(trip))

            composeTestRule.setThemedContent {
                CurrencyTravelScreen(
                    navController = mockk(relaxed = true),
                    tripId = trip.tripId,
                    viewModel = vm,
                )
            }

            // Open -> OK without changing start date keeps 10 Nov, 2026.
            composeTestRule.onNodeWithTag("start_date_button").performClick()
            composeTestRule.onNodeWithText("OK").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("start_date_button").assertIsDisplayed()
            composeTestRule.onNode(hasText("10 Nov, 2026")).assertIsDisplayed()

            // Pick 12 November 2026 as start date -> shows 12 Nov, 2026.
            composeTestRule.onNodeWithTag("start_date_button").performClick()
            composeTestRule.onNode(hasText("November 12, 2026", substring = true) and hasClickAction()).performClick()
            composeTestRule.onNodeWithText("OK").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("12 Nov, 2026").assertIsDisplayed()

            // Open -> OK without changing end date keeps 20 Nov, 2026.
            composeTestRule.onNodeWithTag("end_date_button").performClick()
            composeTestRule.onNodeWithText("OK").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("20 Nov, 2026").assertIsDisplayed()

            // Pick 12 November 2026 as end date -> both start and end labels read 12 Nov, 2026.
            composeTestRule.onNodeWithTag("end_date_button").performClick()
            composeTestRule.onNode(hasText("November 12, 2026", substring = true) and hasClickAction()).performClick()
            composeTestRule.onNodeWithText("OK").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onAllNodesWithText("12 Nov, 2026").assertCountEquals(2)

            // Save and verify exact start-of-day / end-of-day boundaries in zoneId.
            composeTestRule.onNodeWithText("Update Trip Details").performScrollTo().performClick()
            composeTestRule.waitForIdle()

            val settingsSlot = slot<TravelModeSettings>()
            verify { vm.updateHistoricTrip(capture(settingsSlot)) }

            val expectedStart = LocalDate.of(2026, 11, 12).atStartOfDay(zone).toInstant().toEpochMilli()
            val expectedEnd = LocalDate.of(2026, 11, 12).atTime(23, 59, 59, 999_000_000).atZone(zone).toInstant().toEpochMilli()
            assertEquals(expectedStart, settingsSlot.captured.startDate)
            assertEquals(expectedEnd, settingsSlot.captured.endDate)
        }
    }
}
