package io.pm.finlight.utils

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.BaseViewModelTest
import io.pm.finlight.TestApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class DateUtilsTest : BaseViewModelTest() {
    private val originalTimeZone: TimeZone = TimeZone.getDefault()
    private val testTimeZone: TimeZone = TimeZone.getTimeZone("Asia/Kolkata") // IST

    @Before
    override fun setup() {
        super.setup()
        // Force the timezone to IST for consistency in tests
        TimeZone.setDefault(testTimeZone)
    }

    @After
    override fun tearDown() {
        // Restore the original timezone after the test
        TimeZone.setDefault(originalTimeZone)
        super.tearDown()
    }

    private fun getTestTime(
        year: Int,
        month: Int,
        day: Int,
    ): Long {
        return Calendar.getInstance(testTimeZone).apply {
            set(year, month, day, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun `getPreviousMonthDateRange returns correct start and end for middle of month`() {
        // Arrange: Current date is October 15, 2025
        val currentTime = getTestTime(2025, Calendar.OCTOBER, 15)

        // Act
        val (start, end) = DateUtils.getPreviousMonthDateRange(currentTime)

        // Assert: Previous month is September 2025
        val expectedStart =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.SEPTEMBER, 1, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val expectedEnd =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.SEPTEMBER, 30, 23, 59, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis

        assertEquals(expectedStart, start)
        assertEquals(expectedEnd, end)
    }

    @Test
    fun `getPreviousMonthDateRange handles year change correctly`() {
        // Arrange: Current date is January 10, 2025
        val currentTime = getTestTime(2025, Calendar.JANUARY, 10)

        // Act
        val (start, end) = DateUtils.getPreviousMonthDateRange(currentTime)

        // Assert: Previous month is December 2024
        val expectedStart =
            Calendar.getInstance(testTimeZone).apply {
                set(2024, Calendar.DECEMBER, 1, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val expectedEnd =
            Calendar.getInstance(testTimeZone).apply {
                set(2024, Calendar.DECEMBER, 31, 23, 59, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis

        assertEquals(expectedStart, start)
        assertEquals(expectedEnd, end)
    }

    @Test
    fun `getPreviousMonthDateRange handles leap year correctly`() {
        // Arrange: Current date is March 20, 2024 (a leap year)
        val currentTime = getTestTime(2024, Calendar.MARCH, 20)

        // Act
        val (start, end) = DateUtils.getPreviousMonthDateRange(currentTime)

        // Assert: Previous month is February 2024, which has 29 days
        val expectedStart =
            Calendar.getInstance(testTimeZone).apply {
                set(2024, Calendar.FEBRUARY, 1, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val expectedEnd =
            Calendar.getInstance(testTimeZone).apply {
                set(2024, Calendar.FEBRUARY, 29, 23, 59, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis

        assertEquals(expectedStart, start)
        assertEquals(expectedEnd, end)
    }

    @Test
    fun `getPreviousMonthDateRange handles non-leap year correctly`() {
        // Arrange: Current date is March 10, 2025 (not a leap year)
        val currentTime = getTestTime(2025, Calendar.MARCH, 10)

        // Act
        val (start, end) = DateUtils.getPreviousMonthDateRange(currentTime)

        // Assert: Previous month is February 2025, which has 28 days
        val expectedStart =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.FEBRUARY, 1, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val expectedEnd =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.FEBRUARY, 28, 23, 59, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis

        assertEquals(expectedStart, start)
        assertEquals(expectedEnd, end)
    }

    @Test
    fun `getCurrentMonthDateRange returns correct start and end`() {
        // Arrange: Current date is October 15, 2025
        val calendar =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.OCTOBER, 15, 10, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }

        // Act
        val (start, end) = DateUtils.getCurrentMonthDateRange(calendar)

        // Assert: Current month is October 2025
        val expectedStart =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.OCTOBER, 1, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val expectedEnd =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.OCTOBER, 31, 23, 59, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis

        assertEquals(expectedStart, start)
        assertEquals(expectedEnd, end)
    }

    @Test
    fun `calculateNextDueDate calculates correctly for all intervals`() {
        val baseDate = getTestTime(2025, Calendar.JANUARY, 1)

        // Daily
        var nextDate = DateUtils.calculateNextDueDate(baseDate, "daily")
        var expected = getTestTime(2025, Calendar.JANUARY, 2)
        assertEquals(expected, nextDate)

        // Weekly
        nextDate = DateUtils.calculateNextDueDate(baseDate, "weekly")
        expected = getTestTime(2025, Calendar.JANUARY, 8)
        assertEquals(expected, nextDate)

        // Monthly
        nextDate = DateUtils.calculateNextDueDate(baseDate, "monthly")
        expected = getTestTime(2025, Calendar.FEBRUARY, 1)
        assertEquals(expected, nextDate)

        // Yearly
        nextDate = DateUtils.calculateNextDueDate(baseDate, "yearly")
        expected = getTestTime(2026, Calendar.JANUARY, 1)
        assertEquals(expected, nextDate)
    }

    @Test
    fun `getCreditCardBillingCycleRange returns correct range before billing day`() {
        // Today is Nov 10, 2025. Billing day is 24.
        // Active cycle started Oct 24, 2025 and ends Nov 23, 2025.
        val currentTime = getTestTime(2025, Calendar.NOVEMBER, 10)
        val (start, end) = DateUtils.getCreditCardBillingCycleRange(24, currentTime)

        val expectedStart =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.OCTOBER, 24, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val expectedEnd =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.NOVEMBER, 23, 23, 59, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis

        assertEquals(expectedStart, start)
        assertEquals(expectedEnd, end)
    }

    @Test
    fun `getCreditCardBillingCycleRange returns correct range on exact billing day`() {
        // Today is Nov 24, 2025. Billing day is 24.
        // Active cycle starts today Nov 24, 2025 and ends Dec 23, 2025.
        val currentTime = getTestTime(2025, Calendar.NOVEMBER, 24)
        val (start, end) = DateUtils.getCreditCardBillingCycleRange(24, currentTime)

        val expectedStart =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.NOVEMBER, 24, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val expectedEnd =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.DECEMBER, 23, 23, 59, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis

        assertEquals(expectedStart, start)
        assertEquals(expectedEnd, end)
    }

    @Test
    fun `getCreditCardBillingCycleRange returns correct range after billing day`() {
        // Today is Nov 25, 2025. Billing day is 24.
        // Active cycle started Nov 24, 2025 and ends Dec 23, 2025.
        val currentTime = getTestTime(2025, Calendar.NOVEMBER, 25)
        val (start, end) = DateUtils.getCreditCardBillingCycleRange(24, currentTime)

        val expectedStart =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.NOVEMBER, 24, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val expectedEnd =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.DECEMBER, 23, 23, 59, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis

        assertEquals(expectedStart, start)
        assertEquals(expectedEnd, end)
    }

    @Test
    fun `getCreditCardBillingCycleRange returns full calendar month when billing day is 1`() {
        // Today is Nov 15, 2025. Billing day is 1.
        val currentTime = getTestTime(2025, Calendar.NOVEMBER, 15)
        val (start, end) = DateUtils.getCreditCardBillingCycleRange(1, currentTime)

        val expectedStart =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.NOVEMBER, 1, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val expectedEnd =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.NOVEMBER, 30, 23, 59, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis

        assertEquals(expectedStart, start)
        assertEquals(expectedEnd, end)
    }

    @Test
    fun `getCreditCardBillingCycleRange handles February and leap year boundaries`() {
        // Leap year 2024: Today is Feb 15, 2024. Billing day is 31.
        // Cycle started Jan 31, 2024; next cycle starts Feb 29, so ends Feb 28, 2024.
        val leapYearTime = getTestTime(2024, Calendar.FEBRUARY, 15)
        val (leapStart, leapEnd) = DateUtils.getCreditCardBillingCycleRange(31, leapYearTime)

        val expectedLeapStart =
            Calendar.getInstance(testTimeZone).apply {
                set(2024, Calendar.JANUARY, 31, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val expectedLeapEnd =
            Calendar.getInstance(testTimeZone).apply {
                set(2024, Calendar.FEBRUARY, 28, 23, 59, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis

        assertEquals(expectedLeapStart, leapStart)
        assertEquals(expectedLeapEnd, leapEnd)

        // Non-leap year 2025: Today is Feb 15, 2025. Billing day is 31.
        // Cycle started Jan 31, 2025; next cycle starts Feb 28, so ends Feb 27, 2025.
        val nonLeapTime = getTestTime(2025, Calendar.FEBRUARY, 15)
        val (nonLeapStart, nonLeapEnd) = DateUtils.getCreditCardBillingCycleRange(31, nonLeapTime)

        val expectedNonLeapStart =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.JANUARY, 31, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val expectedNonLeapEnd =
            Calendar.getInstance(testTimeZone).apply {
                set(2025, Calendar.FEBRUARY, 27, 23, 59, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis

        assertEquals(expectedNonLeapStart, nonLeapStart)
        assertEquals(expectedNonLeapEnd, nonLeapEnd)
    }

    @Test
    fun `getCreditCardBillingCycleRange clamps out-of-range billing days`() {
        val currentTime = getTestTime(2025, Calendar.MAY, 10)
        // Day 0 clamped to 1
        val (start0, _) = DateUtils.getCreditCardBillingCycleRange(0, currentTime)
        val (start1, _) = DateUtils.getCreditCardBillingCycleRange(1, currentTime)
        assertEquals(start1, start0)

        // Day 50 clamped to 31
        val (_, end50) = DateUtils.getCreditCardBillingCycleRange(50, currentTime)
        val (_, end31) = DateUtils.getCreditCardBillingCycleRange(31, currentTime)
        assertEquals(end31, end50)
    }

    @Test
    fun `getCreditCardBillingCycleRange uses current time millis when not provided`() {
        val before = System.currentTimeMillis()
        val (start, end) = DateUtils.getCreditCardBillingCycleRange(15)
        val after = System.currentTimeMillis()

        assertTrue(start <= end)
        assertTrue(start <= after)
        assertTrue(before <= end)
    }

    private fun instantIn(
        zone: TimeZone,
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int,
        millisecond: Int,
    ): Long =
        Calendar.getInstance(zone).apply {
            clear()
            set(year, month, day, hour, minute, second)
            set(Calendar.MILLISECOND, millisecond)
        }.timeInMillis

    private fun assertPickerBoundaries(
        zoneId: String,
        year: Int,
        month: Int,
        day: Int,
        pickerHourUtc: Int = 0,
    ) {
        val zone = TimeZone.getTimeZone(zoneId)
        val utc = TimeZone.getTimeZone("UTC")
        val pickerMillis = instantIn(utc, year, month, day, pickerHourUtc, 0, 0, 0)
        val expectedStart = instantIn(zone, year, month, day, 0, 0, 0, 0)
        val expectedEnd = instantIn(zone, year, month, day, 23, 59, 59, 999)

        assertEquals(
            "start mismatch for $zoneId",
            expectedStart,
            DateUtils.pickerUtcMillisToStartOfLocalDay(pickerMillis, zone),
        )
        assertEquals(
            "end mismatch for $zoneId",
            expectedEnd,
            DateUtils.pickerUtcMillisToEndOfLocalDay(pickerMillis, zone),
        )
    }

    @Test
    fun `pickerUtcMillis conversions preserve calendar day across time zones`() {
        listOf(
            "America/New_York",
            "UTC",
            "Asia/Kolkata",
            "Pacific/Pago_Pago",
            "Pacific/Kiritimati",
        ).forEach { zoneId ->
            assertPickerBoundaries(zoneId, 2026, Calendar.NOVEMBER, 12)
        }
    }

    @Test
    fun `pickerUtcMillis conversions take calendar day in UTC for non-midnight input`() {
        assertPickerBoundaries("America/New_York", 2026, Calendar.NOVEMBER, 12, pickerHourUtc = 15)
        assertPickerBoundaries("Asia/Kolkata", 2026, Calendar.NOVEMBER, 12, pickerHourUtc = 22)
    }

    @Test
    fun `localMillisToPickerUtcMillis maps any local time on a day to UTC midnight of that day`() {
        val expectedUtcMidnight = 1794441600000L // 2026-11-12T00:00:00.000Z
        listOf("America/New_York", "Asia/Kolkata").forEach { zoneId ->
            val zone = TimeZone.getTimeZone(zoneId)
            listOf(
                Triple(0, 0, 0 to 0),
                Triple(12, 0, 0 to 0),
                Triple(23, 59, 59 to 999),
            ).forEach { (hour, minute, secMs) ->
                val localMillis =
                    instantIn(zone, 2026, Calendar.NOVEMBER, 12, hour, minute, secMs.first, secMs.second)
                assertEquals(
                    "picker UTC mismatch for $zoneId $hour:$minute",
                    expectedUtcMidnight,
                    DateUtils.localMillisToPickerUtcMillis(localMillis, zone),
                )
            }
        }
    }

    @Test
    fun `picker round trip keeps start and end of local day unchanged`() {
        val ny = TimeZone.getTimeZone("America/New_York")
        val originalStart = instantIn(ny, 2026, Calendar.NOVEMBER, 12, 0, 0, 0, 0)
        val originalEnd = instantIn(ny, 2026, Calendar.NOVEMBER, 12, 23, 59, 59, 999)

        assertEquals(
            originalStart,
            DateUtils.pickerUtcMillisToStartOfLocalDay(DateUtils.localMillisToPickerUtcMillis(originalStart, ny), ny),
        )
        assertEquals(
            originalEnd,
            DateUtils.pickerUtcMillisToEndOfLocalDay(DateUtils.localMillisToPickerUtcMillis(originalEnd, ny), ny),
        )
    }

    @Test
    fun `pickerUtcMillis conversions handle DST transition days`() {
        assertPickerBoundaries("America/New_York", 2026, Calendar.MARCH, 8)
        assertPickerBoundaries("America/New_York", 2026, Calendar.NOVEMBER, 1)

        // America/Santiago springs forward at local midnight on 2026-09-06;
        // assert only that the resolved instant falls on 2026-09-06 (independent of host tzdata hour).
        val santiago = TimeZone.getTimeZone("America/Santiago")
        val pickerUtc = instantIn(TimeZone.getTimeZone("UTC"), 2026, Calendar.SEPTEMBER, 6, 0, 0, 0, 0)
        val resolvedStart =
            Calendar.getInstance(santiago).apply {
                timeInMillis = DateUtils.pickerUtcMillisToStartOfLocalDay(pickerUtc, santiago)
            }
        assertEquals(2026, resolvedStart.get(Calendar.YEAR))
        assertEquals(Calendar.SEPTEMBER, resolvedStart.get(Calendar.MONTH))
        assertEquals(6, resolvedStart.get(Calendar.DAY_OF_MONTH))
    }
}
