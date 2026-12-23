package io.pm.finlight.utils

import android.net.Uri
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.PotentialAccount
import io.pm.finlight.PotentialTransaction
import io.pm.finlight.TestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class PotentialTransactionNavArgTest {
    private fun validTxn(potentialAccount: PotentialAccount? = null): PotentialTransaction =
        PotentialTransaction(
            sourceSmsId = 42L,
            smsSender = "VM-HDFCBK",
            amount = 125.5,
            transactionType = "expense",
            merchantName = "A+B 5% Store / \"Café\" ₹",
            originalMessage = "Get 5% cashback a+b 100% on café/\"quotes\" ₹",
            potentialAccount = potentialAccount,
            date = VALID_DATE,
        )

    /**
     * Builds a payload from raw JSON tokens so the exact token text (e.g. `1.0`, `1e9999999999`) is what gets parsed.
     * A `null` override removes the field; [extra] is appended verbatim (e.g. a duplicate key).
     */
    private fun payload(
        overrides: Map<String, String?> = emptyMap(),
        extra: String = "",
    ): String {
        val fields = BASE_FIELDS + overrides
        val body =
            fields.entries
                .filter { it.value != null }
                .joinToString(",") { "\"${it.key}\":${it.value}" }
        return "{$body$extra}"
    }

    private fun decodeWith(
        field: String,
        rawJsonValue: String?,
    ): PotentialTransaction? = PotentialTransactionNavArg.decode(payload(mapOf(field to rawJsonValue)))

    private fun assertRejected(
        field: String,
        vararg rawJsonValues: String?,
    ) {
        rawJsonValues.forEach { value ->
            assertNull("$field=$value must be rejected", decodeWith(field, value))
        }
    }

    @Test
    fun encode_percentEncodesPercentPlusAndSpace() {
        val encoded = PotentialTransactionNavArg.encode(validTxn())

        assertFalse(encoded.contains('+'))
        assertFalse(encoded.contains(' '))
        assertFalse(Regex("%(?![0-9A-Fa-f]{2})").containsMatchIn(encoded))
        assertTrue(encoded.contains("%25"))
        assertTrue(encoded.contains("%2B"))
        assertTrue(encoded.contains("%20"))
    }

    @Test
    fun decode_roundTripsEncodedPayload_withAndWithoutAccount() {
        listOf(validTxn(), validTxn(PotentialAccount("HDFC Bank - xx1234", "Savings"))).forEach { txn ->
            val decoded = PotentialTransactionNavArg.decode(Uri.decode(PotentialTransactionNavArg.encode(txn)))
            assertEquals(txn, decoded)
            assertEquals(txn.date, decoded!!.date)
        }
    }

    @Test
    fun decode_acceptsMinimalValidPayload() {
        val decoded = PotentialTransactionNavArg.decode(payload())

        assertNotNull(decoded)
        assertEquals(42L, decoded!!.sourceSmsId)
        assertEquals("VM-HDFCBK", decoded.smsSender)
        assertEquals("expense", decoded.transactionType)
        assertNull(decoded.potentialAccount)
    }

    @Test
    fun decode_rejectsNullOrBlank() {
        listOf(null, "", "   ").forEach { assertNull(PotentialTransactionNavArg.decode(it)) }
    }

    @Test
    fun decode_rejectsMalformedJson() {
        listOf("{", "{\"a\":", "x y", "{potentialTransactionJson}").forEach {
            assertNull("$it must be rejected", PotentialTransactionNavArg.decode(it))
        }
    }

    @Test
    fun decode_rejectsNonObjectJson() {
        listOf("x", "%", "[]", "\"s\"", "123", "null", "{}").forEach {
            assertNull("$it must be rejected", PotentialTransactionNavArg.decode(it))
        }
    }

    @Test
    fun decode_rejectsMissingOrMistypedRequiredStrings() {
        listOf("smsSender", "transactionType", "originalMessage").forEach { field ->
            assertRejected(field, null, "5", "null", "{}", "[]", "true")
        }
    }

    @Test
    fun decode_rejectsMissingOrMistypedRequiredNumbers() {
        listOf("amount", "sourceSmsId", "date").forEach { field ->
            assertRejected(field, null, "\"abc\"", "null", "{}", "[]", "true")
        }
    }

    @Test
    fun decode_acceptsDateOnlyAsPositivePlainWholeNumber() {
        assertRejected("date", "\"123\"", "1.0", "1e3", "1.5", "1e30", "1e9999999999", "9223372036854775808", "0", "-0", "-1")

        assertEquals(1L, decodeWith("date", "1")!!.date)
        assertEquals(Long.MAX_VALUE, decodeWith("date", "9223372036854775807")!!.date)
    }

    @Test
    fun decode_rejectsPayloadsThatFailInsideGson() {
        assertRejected("categoryId", "\"abc\"", "1e9999999999")
        assertRejected("detectedCurrencyCode", "{}")
        assertRejected("needsReview", "{}")
        assertRejected("isForeignCurrency", "5")
        assertRejected("sourceSmsId", "1e9999999999")
    }

    @Test
    fun decode_rejectsDuplicateDateKeyWhoseLastValueIsInvalid() {
        assertNull(PotentialTransactionNavArg.decode(payload(extra = ",\"date\":1e9999999999")))
    }

    @Test
    fun decode_hugeAmountDecodesToInfinityWithoutThrowing() {
        assertEquals(Double.POSITIVE_INFINITY, decodeWith("amount", "1e9999999999")!!.amount, 0.0)
    }

    @Test
    fun decode_validatesPotentialAccount() {
        assertNull(decodeWith("potentialAccount", "null")!!.potentialAccount)
        assertEquals(
            PotentialAccount("Card", "Credit"),
            decodeWith("potentialAccount", "{\"formattedName\":\"Card\",\"accountType\":\"Credit\"}")!!.potentialAccount,
        )
        assertRejected(
            "potentialAccount",
            "\"str\"",
            "[]",
            "{}",
            "{\"formattedName\":\"Card\"}",
            "{\"formattedName\":\"Card\",\"accountType\":5}",
            "{\"formattedName\":null,\"accountType\":\"Credit\"}",
        )
    }

    @Test
    fun decode_handlesDeeplyNestedPayloadsWithoutStackOverflow() {
        val nested = "[".repeat(NESTING_DEPTH) + "]".repeat(NESTING_DEPTH)

        assertNotNull(PotentialTransactionNavArg.decode(payload(mapOf("unknownField" to nested))))
        assertNull(decodeWith("merchantName", nested))
    }

    @Test
    fun decode_ignoresUnknownFields() {
        assertNotNull(decodeWith("somethingNew", "{\"a\":[1,2,3]}"))
    }

    @Test
    fun decode_doesNotLogRejectedPayloads() {
        ShadowLog.clear()

        listOf("x", "{}", payload(mapOf("date" to "0")), payload(mapOf("categoryId" to "\"abc\""))).forEach {
            assertNull(PotentialTransactionNavArg.decode(it))
        }

        assertTrue(ShadowLog.getLogs().isEmpty())
    }

    private companion object {
        const val VALID_DATE = 1_797_968_285_254L
        const val NESTING_DEPTH = 100_000
        val BASE_FIELDS: Map<String, String?> =
            linkedMapOf(
                "sourceSmsId" to "42",
                "smsSender" to "\"VM-HDFCBK\"",
                "amount" to "125.5",
                "transactionType" to "\"expense\"",
                "merchantName" to "\"Store\"",
                "originalMessage" to "\"Paid Rs 125.5\"",
                "date" to "$VALID_DATE",
            )
    }
}
