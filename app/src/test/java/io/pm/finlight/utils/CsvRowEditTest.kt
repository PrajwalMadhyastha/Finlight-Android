package io.pm.finlight.utils

import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import io.pm.finlight.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import java.util.Locale

class CsvRowEditTest {
    private val sampleRow =
        listOf(
            "7",
            "2",
            "2025-10-09 10:00:00",
            "Coffee",
            "150.0",
            "expense",
            "Food",
            "Savings",
            "Morning latte",
            "true",
            "Work|Personal",
        )

    @Test
    fun parseDate_handlesNullBlankUnreadableAndValidInput() {
        assertNull(CsvRowEdit.parseDate(null))
        assertNull(CsvRowEdit.parseDate(""))
        assertNull(CsvRowEdit.parseDate("   "))
        assertNull(CsvRowEdit.parseDate("31/12/2025"))

        val parsed = CsvRowEdit.parseDate("2025-10-09 10:15:30")
        assertNotNull(parsed)
        assertEquals("2025-10-09 10:15:30", FormatUtils.timestampFormatter.format(Date(parsed!!)))
    }

    private fun <T> withDefaultLocale(
        locale: Locale,
        block: () -> T,
    ): T {
        val original = Locale.getDefault()
        return try {
            Locale.setDefault(locale)
            block()
        } finally {
            Locale.setDefault(original)
        }
    }

    private fun assertPickerYearRangeBoundaries() {
        assertNull(CsvRowEdit.parseDate("09-10-2025 00:00:00"))
        assertNull(CsvRowEdit.parseDate("1899-12-31 23:59:59"))
        assertNull(CsvRowEdit.parseDate("2101-01-01 00:00:00"))
        assertNull(CsvRowEdit.parseDate("-2019-01-01 00:00:00"))
        assertNotNull(CsvRowEdit.parseDate("1900-01-01 00:00:00"))
        assertNotNull(CsvRowEdit.parseDate("2100-12-31 23:59:59"))
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun pickerYearRange_matchesMaterialDatePickerDefaults() {
        assertEquals(DatePickerDefaults.YearRange, CsvRowEdit.PICKER_YEAR_RANGE)
    }

    @Test
    fun parseDate_ignoresNonUsDefaultLocale() {
        withDefaultLocale(Locale.FRANCE) {
            val parsed = CsvRowEdit.parseDate("2025-10-09 10:15:30")
            assertNotNull(parsed)
            assertEquals("2025-10-09 10:15:30", FormatUtils.timestampFormatter.format(Date(parsed!!)))
        }
    }

    @Test
    fun parseDate_treatsYearsOutsidePickerRangeAsUnreadable() {
        listOf("UTC", "Asia/Kolkata", "America/New_York").forEach { zoneId ->
            withDefaultTimeZone(zoneId, FormatUtils.timestampFormatter) {
                assertPickerYearRangeBoundaries()
            }
        }
    }

    @Test
    fun parseDate_usesGregorianYearUnderNonGregorianLocale() {
        withDefaultLocale(Locale.forLanguageTag("th-TH-u-ca-buddhist")) {
            val parsed = CsvRowEdit.parseDate("2025-10-09 10:15:30")
            assertNotNull(parsed)
            assertEquals("2025-10-09 10:15:30", FormatUtils.timestampFormatter.format(Date(parsed!!)))
        }
    }

    @Test
    fun editedFields_includesOptionalColumnsOnlyWhenPresentAndUsesDbType() {
        val millis = CsvRowEdit.parseDate("2025-10-09 12:30:00")!!

        val minimal =
            CsvRowEdit.editedFields(
                pickedDateMillis = null,
                description = "Tea",
                amount = "25",
                transactionType = TransactionType.EXPENSE,
                categoryName = null,
                accountName = null,
                notes = "",
            )
        assertEquals(
            mapOf("Description" to "Tea", "Amount" to "25", "Type" to "expense", "Notes" to ""),
            minimal,
        )

        val fullIncome =
            CsvRowEdit.editedFields(
                pickedDateMillis = millis,
                description = "Salary",
                amount = "5000",
                transactionType = TransactionType.INCOME,
                categoryName = "Income",
                accountName = "Savings",
                notes = "Bonus",
            )
        assertEquals(
            mapOf(
                "Date" to "2025-10-09 12:30:00",
                "Description" to "Salary",
                "Amount" to "5000",
                "Type" to "income",
                "Category" to "Income",
                "Account" to "Savings",
                "Notes" to "Bonus",
            ),
            fullIncome,
        )

        val transfer =
            CsvRowEdit.editedFields(
                pickedDateMillis = null,
                description = "Move",
                amount = "100",
                transactionType = TransactionType.TRANSFER,
                categoryName = null,
                accountName = null,
                notes = "",
            )
        assertEquals("transfer", transfer["Type"])
    }

    @Test
    fun encodeAndDecode_roundTripsSpecialCharacters() {
        val fields =
            mapOf(
                "Description" to """He said "hi" 100% + tax""",
                "Amount" to "150.05",
                "Notes" to "a+b%c",
            )
        assertEquals(fields, CsvRowEdit.decode(CsvRowEdit.encode(fields)))
    }

    @Test
    fun decode_returnsEmptyMapForNullEmptyOrMalformedPayloads() {
        listOf("null", "", "   ", "{bad", "[1,2]", """{"a":{"b":1}}""").forEach { payload ->
            assertEquals("Expected empty map for payload: <$payload>", emptyMap<String, String>(), CsvRowEdit.decode(payload))
        }
    }

    @Test
    fun decode_dropsNullValuesAndCoercesNumericValues() {
        assertEquals(mapOf("Amount" to "5"), CsvRowEdit.decode("""{"Description":null,"Amount":"5"}"""))
        assertEquals(mapOf("Amount" to "5"), CsvRowEdit.decode("""{"Amount":5}"""))
    }

    @Test
    fun mergeIntoRow_preservesUntouchedColumnsTrailingTokensAndIgnoresUnknownKeys() {
        val original = sampleRow + "extra-token"
        val merged =
            CsvRowEdit.mergeIntoRow(
                header = FINLIGHT_CSV_HEADER,
                originalRow = original,
                editedFields = mapOf("Description" to "Espresso", "Unknown" to "ignored"),
            )

        assertEquals(original.size, merged.size)
        assertEquals("7", merged[0])
        assertEquals("2", merged[1])
        assertEquals("2025-10-09 10:00:00", merged[2])
        assertEquals("Espresso", merged[3])
        assertEquals("150.0", merged[4])
        assertEquals("true", merged[9])
        assertEquals("Work|Personal", merged[10])
        assertEquals("extra-token", merged[11])
    }

    @Test
    fun mergeIntoRow_withEmptyEditsPadsShortRowToHeaderSize() {
        val shortRow = listOf("7", "", "2025-10-09 10:00:00", "Coffee", "150.0")
        val merged = CsvRowEdit.mergeIntoRow(FINLIGHT_CSV_HEADER, shortRow, emptyMap())

        assertEquals(FINLIGHT_CSV_HEADER.size, merged.size)
        assertEquals(shortRow, merged.take(shortRow.size))
        assertTrue(merged.drop(shortRow.size).all { it.isEmpty() })
        assertTrue(CsvRowEdit.isMissingRequiredPick(FINLIGHT_CSV_HEADER, merged))
    }

    @Test
    fun isMissingRequiredPick_checksCategoryAndAccountPresence() {
        assertFalse(CsvRowEdit.isMissingRequiredPick(FINLIGHT_CSV_HEADER, sampleRow))
        assertTrue(CsvRowEdit.isMissingRequiredPick(FINLIGHT_CSV_HEADER, sampleRow.toMutableList().apply { set(6, "  ") }))
        assertTrue(CsvRowEdit.isMissingRequiredPick(FINLIGHT_CSV_HEADER, sampleRow.toMutableList().apply { set(7, "") }))
        assertTrue(CsvRowEdit.isMissingRequiredPick(FINLIGHT_CSV_HEADER, sampleRow.take(6)))
        assertFalse(CsvRowEdit.isMissingRequiredPick(listOf("Date", "Amount"), listOf("2025-10-09", "10")))
    }
}
