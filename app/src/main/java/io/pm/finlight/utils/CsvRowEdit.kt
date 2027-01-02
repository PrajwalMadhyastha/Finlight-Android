package io.pm.finlight.utils

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.pm.finlight.TransactionType
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.TimeZone

object CsvRowEdit {
    const val RESULT_FIELDS_KEY: String = "corrected_row"
    const val RESULT_LINE_KEY: String = "corrected_row_line"
    const val MISSING_PICK_MESSAGE: String = "Pick a category and an account to import this row."

    /** Years the Material 3 date picker accepts (DatePickerDefaults.YearRange); a CSV date outside it is unreadable. */
    internal val PICKER_YEAR_RANGE: IntRange = 1900..2100

    private val gson = Gson()
    private val mapType = object : TypeToken<Map<String?, String?>?>() {}.type
    private val requiredPickColumns = listOf("Category", "Account")

    /**
     * The CSV date in millis, or null when [raw] is null, cannot be read with [FormatUtils.timestampFormatter], or
     * falls outside [PICKER_YEAR_RANGE] (or era AD) in the device default time zone.
     * Deliberately keeps that formatter's default leniency (same acceptance as `createReviewableRow`'s formatter) and
     * must never set `isLenient` on it: the formatter is a shared thread-local, so mutating it would change every
     * caller on that thread. Rejecting out-of-range years makes the editor deliberately stricter than
     * `createReviewableRow` so the Material 3 date picker never receives a year it cannot represent.
     */
    fun parseDate(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val millis = runCatching { FormatUtils.timestampFormatter.parse(raw)?.time }.getOrNull() ?: return null
        return millis.takeIf { isPickerYear(it) }
    }

    private fun isPickerYear(millis: Long): Boolean {
        val calendar = GregorianCalendar(TimeZone.getDefault()).apply { timeInMillis = millis }
        return calendar.get(Calendar.ERA) == GregorianCalendar.AD && calendar.get(Calendar.YEAR) in PICKER_YEAR_RANGE
    }

    /**
     * Column name -> value for what the editor can vouch for. [pickedDateMillis], [categoryName] and [accountName]
     * omit their column when null. Date uses [FormatUtils.timestampFormatter]; Type is `transactionType.dbValue`.
     */
    fun editedFields(
        pickedDateMillis: Long?,
        description: String,
        amount: String,
        transactionType: TransactionType,
        categoryName: String?,
        accountName: String?,
        notes: String,
    ): Map<String, String> =
        buildMap {
            if (pickedDateMillis != null) {
                put("Date", FormatUtils.timestampFormatter.format(Date(pickedDateMillis)))
            }
            put("Description", description)
            put("Amount", amount)
            put("Type", transactionType.dbValue)
            if (categoryName != null) put("Category", categoryName)
            if (accountName != null) put("Account", accountName)
            put("Notes", notes)
        }

    fun encode(fields: Map<String, String>): String = gson.toJson(fields)

    /**
     * Inverse of [encode]. Decodes as `Map<String?, String?>?` (Gson ignores Kotlin nullability at runtime), then
     * drops entries whose key or value is null. Both a null return from Gson (`"null"`, `""`, whitespace) and a
     * `JsonSyntaxException` (malformed JSON or non-object payload) yield an empty map so a bad payload is a no-op.
     */
    fun decode(json: String): Map<String, String> {
        val raw = runCatching { gson.fromJson<Map<String?, String?>?>(json, mapType) }.getOrNull().orEmpty()
        return buildMap {
            for ((key, value) in raw) {
                if (key != null && value != null) put(key, value)
            }
        }
    }

    /**
     * [originalRow] padded with `""` to at least `header.size`, with each edited value written at `header.indexOf(key)`.
     * Keys absent from [header] are ignored; all other columns, and tokens beyond the header, are unchanged.
     */
    fun mergeIntoRow(
        header: List<String>,
        originalRow: List<String>,
        editedFields: Map<String, String>,
    ): List<String> {
        val merged = originalRow.toMutableList()
        while (merged.size < header.size) {
            merged.add("")
        }
        for ((key, value) in editedFields) {
            val index = header.indexOf(key)
            if (index >= 0) merged[index] = value
        }
        return merged
    }

    /** True when `"Category"` or `"Account"` is a column of [header] and its value in [mergedRow] is missing or blank. */
    fun isMissingRequiredPick(
        header: List<String>,
        mergedRow: List<String>,
    ): Boolean =
        requiredPickColumns.any { column ->
            val index = header.indexOf(column)
            index >= 0 && mergedRow.getOrNull(index).isNullOrBlank()
        }
}
