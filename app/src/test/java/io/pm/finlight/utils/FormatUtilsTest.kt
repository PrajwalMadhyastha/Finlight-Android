package io.pm.finlight.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.util.Calendar
import java.util.Locale

class FormatUtilsTest {
    @Test
    fun `getFormatter returns correct SimpleDateFormat`() {
        val formatter = FormatUtils.getFormatter("yyyy-MM-dd", Locale.US)
        assertNotNull(formatter)
        val cal =
            Calendar.getInstance().apply {
                set(2023, Calendar.JANUARY, 15)
            }
        assertEquals("2023-01-15", formatter.format(cal.time))
    }

    @Test
    fun `defaultDateFormatter returns correct format`() {
        val formatter = FormatUtils.defaultDateFormatter
        val cal =
            Calendar.getInstance().apply {
                set(2023, Calendar.JANUARY, 15)
            }
        assertEquals("2023-01-15", formatter.format(cal.time))
    }

    @Test
    fun `monthYearFormatter returns correct format`() {
        val formatter = FormatUtils.monthYearFormatter
        val cal =
            Calendar.getInstance().apply {
                set(2023, Calendar.JANUARY, 15)
            }
        assertEquals("2023-01", formatter.format(cal.time))
    }

    @Test
    fun `shortMonthFormatter returns correct format`() {
        val formatter = FormatUtils.shortMonthFormatter
        val cal =
            Calendar.getInstance().apply {
                set(2023, Calendar.JANUARY, 15)
            }
        assertEquals("Jan", formatter.format(cal.time))
    }

    @Test
    fun `monthYearDisplayFormatter returns correct format`() {
        val formatter = FormatUtils.monthYearDisplayFormatter
        val cal =
            Calendar.getInstance().apply {
                set(2023, Calendar.JANUARY, 15)
            }
        assertEquals("January 2023", formatter.format(cal.time))
    }

    @Test
    fun `fullDateTimeFormatter returns correct format`() {
        val formatter = FormatUtils.fullDateTimeFormatter
        val cal =
            Calendar.getInstance().apply {
                set(2023, Calendar.JANUARY, 15, 14, 30) // Jan 15 2023, Sun, 14:30
            }
        assertEquals("Sun, 15 January 23, 2:30 PM", formatter.format(cal.time))
    }

    @Test
    fun `shortYearDateFormatter returns correct format`() {
        val formatter = FormatUtils.shortYearDateFormatter
        val cal =
            Calendar.getInstance().apply {
                set(2023, Calendar.JANUARY, 15)
            }
        assertEquals("15 Jan, 23", formatter.format(cal.time))
    }

    @Test
    fun `isoDateFormatter returns correct format`() {
        val formatter = FormatUtils.isoDateFormatter
        val cal =
            Calendar.getInstance().apply {
                set(2023, Calendar.JANUARY, 15)
            }
        assertEquals("2023-01-15", formatter.format(cal.time))
    }

    @Test
    fun `dateTimeFormatter returns correct format`() {
        val formatter = FormatUtils.dateTimeFormatter
        val cal =
            Calendar.getInstance().apply {
                set(2023, Calendar.JANUARY, 15, 14, 30)
            }
        assertEquals("15 Jan 2023, 02:30 PM", formatter.format(cal.time))
    }

    @Test
    fun `longDateFormatter returns correct format`() {
        val formatter = FormatUtils.longDateFormatter
        val cal =
            Calendar.getInstance().apply {
                set(2023, Calendar.JANUARY, 15)
            }
        assertEquals("15 January, 2023", formatter.format(cal.time))
    }

    @Test
    fun `dayOfWeekFormatter returns correct format`() {
        val formatter = FormatUtils.dayOfWeekFormatter
        val cal =
            Calendar.getInstance().apply {
                set(2023, Calendar.JANUARY, 15) // Sunday
            }
        assertEquals("Sunday", formatter.format(cal.time))
    }

    @Test
    fun `displayDateFormatter returns correct format`() {
        val formatter = FormatUtils.displayDateFormatter
        val cal =
            Calendar.getInstance().apply {
                set(2023, Calendar.JANUARY, 15)
            }
        assertEquals("15 Jan, 2023", formatter.format(cal.time))
    }

    @Test
    fun `timestampFormatter returns correct format`() {
        val formatter = FormatUtils.timestampFormatter
        val cal =
            Calendar.getInstance().apply {
                set(2023, Calendar.JANUARY, 15, 14, 30, 45)
            }
        assertEquals("2023-01-15 14:30:45", formatter.format(cal.time))
    }

    @Test
    fun `currencyFormatter returns correct format for India locale`() {
        val formatter = FormatUtils.currencyFormatter
        val formatted = formatter.format(1234.56)
        assertNotNull(formatted)
        assertTrue(formatted.contains("1,234.56") || formatted.contains("1234.56") || formatted.contains("1,234.56"))
    }

    @Test
    fun `csvAmountForEditing preserves value and drops only trailing fractional zeros`() {
        val cases =
            listOf(
                "100.05" to "100.05",
                "12.01" to "12.01",
                "0.05" to "0.05",
                "5.00" to "5",
                "250.0" to "250",
                "99.5" to "99.5",
                "100.0" to "100",
                "100.00" to "100",
                "10.05" to "10.05",
                "250.50" to "250.5",
                "250.05" to "250.05",
                " 100.05 " to "100.05",
                " 100.00 " to "100",
            )
        cases.forEach { (raw, expected) ->
            val actual = FormatUtils.csvAmountForEditing(raw)
            assertEquals("input=$raw", expected, actual)
            assertEquals("value mismatch for input=$raw", 0, BigDecimal(actual).compareTo(BigDecimal(raw.trim())))
        }
    }

    @Test
    fun `csvAmountForEditing normalises integers zero and moderate exponents`() {
        val cases =
            listOf(
                "100" to "100",
                "250" to "250",
                "0.00" to "0",
                "-5.00" to "-5",
                "-0.00" to "0",
                "1.0E7" to "10000000",
                "1.0E20" to "100000000000000000000",
                "1e30" to "1" + "0".repeat(30),
                "1e-35" to "0." + "0".repeat(34) + "1",
            )
        cases.forEach { (raw, expected) ->
            val actual = FormatUtils.csvAmountForEditing(raw)
            assertEquals("input=$raw", expected, actual)
            assertEquals("value mismatch for input=$raw", 0, BigDecimal(actual).compareTo(BigDecimal(raw.trim())))
        }
    }

    @Test
    fun `csvAmountForEditing returns raw input for non-numbers and extreme exponents`() {
        val unchanged =
            listOf(
                "",
                "abc",
                "1,234.50",
                "1e999999999",
                "1e308",
                "1e31",
                "1e-1000000",
                "1e-36",
                "1e9999999999",
            )
        unchanged.forEach { raw ->
            assertEquals("input=$raw", raw, FormatUtils.csvAmountForEditing(raw))
        }
    }
}
