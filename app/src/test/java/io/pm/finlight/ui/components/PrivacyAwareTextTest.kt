package io.pm.finlight.ui.components

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.style.TextOverflow
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import java.text.NumberFormat
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class PrivacyAwareTextTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun unmaskedCurrencyAmount_displaysFormattedCurrencyString() {
        val testAmount = 15000
        val expected =
            NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN")).apply {
                maximumFractionDigits = 0
            }.format(testAmount)

        composeTestRule.setContent {
            PrivacyAwareText(
                amount = testAmount,
                isPrivacyMode = false,
                isCurrency = true,
            )
        }

        composeTestRule.onNodeWithText(expected).assertIsDisplayed()
    }

    @Test
    fun unmaskedNonCurrencyAmount_displaysFormattedNumberString() {
        val testAmount = 9999
        val expected =
            NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN")).apply {
                maximumFractionDigits = 0
            }.format(testAmount)

        composeTestRule.setContent {
            PrivacyAwareText(
                amount = testAmount,
                isPrivacyMode = false,
                isCurrency = false,
            )
        }

        composeTestRule.onNodeWithText(expected).assertIsDisplayed()
    }

    @Test
    fun unmaskedAmountWithPrefix_displaysPrefixWithFormattedAmount() {
        val testAmount = 750
        val prefix = "Total: "
        val formatted =
            NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN")).apply {
                maximumFractionDigits = 0
            }.format(testAmount)

        composeTestRule.setContent {
            PrivacyAwareText(
                amount = testAmount,
                isPrivacyMode = false,
                prefix = prefix,
            )
        }

        composeTestRule.onNodeWithText(prefix + formatted).assertIsDisplayed()
    }

    @Test
    fun unmaskedAmountWithSuffixAndDecimals_preservesTrailingZeroes() {
        composeTestRule.setContent {
            PrivacyAwareText(
                amount = 1500.0,
                isPrivacyMode = false,
                prefix = "Total: ",
                suffix = " left",
                maximumFractionDigits = 2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        composeTestRule.onNodeWithText("Total: ₹1,500.00 left").assertIsDisplayed()
    }

    @Test
    fun variableFractionDigits_omitsUnnecessaryTrailingZeroesWhenMinimumZero() {
        composeTestRule.setContent {
            PrivacyAwareText(
                amount = 1500.0,
                isPrivacyMode = false,
                maximumFractionDigits = 2,
                minimumFractionDigits = 0,
            )
        }

        composeTestRule.onNodeWithText("₹1,500").assertIsDisplayed()
    }

    @Test
    fun privacyAwareText_readsLocalPrivacyModeByDefault() {
        composeTestRule.setContent {
            PersonalFinanceAppTheme(isPrivacyModeEnabled = true) {
                PrivacyAwareText(
                    amount = 6500,
                    suffix = " left",
                )
            }
        }

        composeTestRule.onNodeWithText("₹ **** left").assertIsDisplayed()
    }

    @Test
    fun maskSmsBodyForPrivacy_privacyModeOn_replacesEveryNumericRun() {
        val masked = maskSmsBodyForPrivacy("Rs.2,345.50 spent on card XX9876. Avl bal 10000", isPrivacyMode = true)

        assertEquals("Rs.**** spent on card XX****. Avl bal ****", masked)
    }

    @Test
    fun maskSmsBodyForPrivacy_privacyModeOn_masksNativeDigits() {
        assertEquals("₹****", maskSmsBodyForPrivacy("₹३५०.००", isPrivacyMode = true))
        assertEquals("৳****", maskSmsBodyForPrivacy("৳৩৫০", isPrivacyMode = true))

        val arabic = maskSmsBodyForPrivacy("المبلغ ٣٥٠٫٠٠ ريال", isPrivacyMode = true)
        assertFalse("No decimal digit may remain: $arabic", Regex("""\p{Nd}""").containsMatchIn(arabic))
    }

    @Test
    fun maskSmsBodyForPrivacy_privacyModeOff_returnsBodyUnchanged() {
        val body = "Rs.2,345.50 spent on card XX9876"

        assertEquals(body, maskSmsBodyForPrivacy(body, isPrivacyMode = false))
    }

    @Test
    fun formatPrivacyAwareCurrency_switchesBetweenMaskAndFormattedAmount() {
        val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN"))

        assertEquals(MASKED_CURRENCY_TEXT, formatPrivacyAwareCurrency(1200.0, isPrivacyMode = true, format = format))
        assertEquals(format.format(1200.0), formatPrivacyAwareCurrency(1200.0, isPrivacyMode = false, format = format))
    }
}
