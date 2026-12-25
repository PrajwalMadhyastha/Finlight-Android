package io.pm.finlight.utils

import android.net.Uri
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import io.pm.finlight.PotentialTransaction

/**
 * Single encode/decode point for [PotentialTransaction] navigation arguments (route and deep link).
 *
 * Senders call [encode] once; Navigation percent-decodes the argument exactly once; receivers call
 * [decode] on the value Navigation hands them and never decode it a second time.
 */
object PotentialTransactionNavArg {
    private val REQUIRED_STRING_FIELDS = listOf("smsSender", "transactionType", "originalMessage")
    private val REQUIRED_NUMBER_FIELDS = listOf("amount", "sourceSmsId", "date")
    private val ACCOUNT_STRING_FIELDS = listOf("formattedName", "accountType")
    private const val FIELD_DATE = "date"
    private const val FIELD_POTENTIAL_ACCOUNT = "potentialAccount"

    /** RFC 3986 percent-encodes the Gson JSON ([Uri.encode]), so Navigation's single decode returns the exact JSON. */
    fun encode(potentialTxn: PotentialTransaction): String = Uri.encode(Gson().toJson(potentialTxn))

    /**
     * Parses an already-decoded navigation argument. Returns null (never throws, never logs) when the value is
     * null/blank, not a JSON object, or is missing a required field: `smsSender`, `transactionType`,
     * `originalMessage` must be JSON strings; `amount` and `sourceSmsId` must be JSON numbers; `date` must be a
     * JSON number written as a plain whole number in `1..Long.MAX_VALUE` (no fraction, no exponent: `1.0` and
     * `1e3` are rejected); and `potentialAccount`, if present and not JSON null, must be an object whose
     * `formattedName` and `accountType` are JSON strings.
     */
    fun decode(navArgument: String?): PotentialTransaction? {
        if (navArgument.isNullOrBlank()) return null
        return try {
            val root = JsonParser.parseString(navArgument)
            if (root.isJsonObject && isValid(root.asJsonObject)) {
                Gson().fromJson(root, PotentialTransaction::class.java)
            } else {
                null
            }
        } catch (e: JsonParseException) {
            null
        }
    }

    private fun isValid(json: JsonObject): Boolean =
        REQUIRED_STRING_FIELDS.all { json.get(it).isJsonString() } &&
            REQUIRED_NUMBER_FIELDS.all { json.get(it).isJsonNumber() } &&
            isPositiveWholeNumber(json.get(FIELD_DATE)) &&
            isValidAccount(json.get(FIELD_POTENTIAL_ACCOUNT))

    /** Only plain digits in `1..Long.MAX_VALUE`; `toLongOrNull` rejects fractions, exponents and overflow without throwing. */
    private fun isPositiveWholeNumber(element: JsonElement): Boolean {
        val value = element.asJsonPrimitive.asString.toLongOrNull()
        return value != null && value > 0L
    }

    private fun isValidAccount(element: JsonElement?): Boolean {
        if (element == null || element.isJsonNull) return true
        if (!element.isJsonObject) return false
        val account = element.asJsonObject
        return ACCOUNT_STRING_FIELDS.all { account.get(it).isJsonString() }
    }

    private fun JsonElement?.isJsonString(): Boolean = this != null && isJsonPrimitive && asJsonPrimitive.isString

    private fun JsonElement?.isJsonNumber(): Boolean = this != null && isJsonPrimitive && asJsonPrimitive.isNumber
}
