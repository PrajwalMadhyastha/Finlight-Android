package io.pm.finlight.ui

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Builds a [Calendar] in the current default time zone without lenient month overflow
 * (calls [Calendar.clear] before setting date/time fields).
 */
internal fun buildLocalTestCalendar(
    year: Int = 2026,
    month: Int = Calendar.NOVEMBER,
    day: Int = 12,
    hour: Int,
    minute: Int,
    second: Int = 7,
    millisecond: Int = 123,
): Calendar =
    Calendar.getInstance().apply {
        clear()
        set(year, month, day, hour, minute, second)
        set(Calendar.MILLISECOND, millisecond)
    }

/** Formats a Material 3 DatePicker day node label in `en-US` (e.g., `"November 12, 2026"`). */
internal fun formatDatePickerDayLabel(
    year: Int,
    month: Int,
    day: Int,
): String {
    val calendar =
        Calendar.getInstance().apply {
            clear()
            set(year, month, day, 12, 0, 0)
        }
    return SimpleDateFormat("MMMM d, yyyy", Locale.US)
        .apply { timeZone = calendar.timeZone }
        .format(calendar.time)
}

/** Finds a clickable Material 3 DatePicker day node matching [dayLabel]. */
internal fun ComposeContentTestRule.datePickerDayNode(dayLabel: String): SemanticsNodeInteraction =
    onNode(hasText(dayLabel, substring = true) and hasClickAction())

/** Switches a Material 3 DatePicker dialog to text input mode, clears the field, and taps OK. */
internal fun ComposeContentTestRule.clearDatePickerTextInputAndConfirmOk() {
    onNodeWithContentDescription("Switch to text input mode").performClick()
    waitForIdle()
    onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextClearance()
    waitForIdle()
    onNodeWithText("OK").performClick()
    waitForIdle()
}

/** Asserts every calendar field and time zone ID on [actual] matches the expected values. */
internal fun assertCalendarMatches(
    actual: Calendar?,
    expectedZoneId: String,
    year: Int = 2026,
    month: Int = Calendar.NOVEMBER,
    day: Int,
    hour: Int,
    minute: Int,
    second: Int = 7,
    millisecond: Int = 123,
) {
    assertNotNull("Expected Calendar result to be non-null", actual)
    val result = actual!!
    assertEquals(year, result.get(Calendar.YEAR))
    assertEquals(month, result.get(Calendar.MONTH))
    assertEquals(day, result.get(Calendar.DAY_OF_MONTH))
    assertEquals(hour, result.get(Calendar.HOUR_OF_DAY))
    assertEquals(minute, result.get(Calendar.MINUTE))
    assertEquals(second, result.get(Calendar.SECOND))
    assertEquals(millisecond, result.get(Calendar.MILLISECOND))
    assertEquals(expectedZoneId, result.timeZone.id)
}
