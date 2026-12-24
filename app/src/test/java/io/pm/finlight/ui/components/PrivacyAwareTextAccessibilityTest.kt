package io.pm.finlight.ui.components

import android.os.Build
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.assertNoContentDescriptionMatches
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class PrivacyAwareTextAccessibilityTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun renderMasked(
        isCurrency: Boolean = true,
        prefix: String = "",
        suffix: String = "",
    ) {
        composeTestRule.setContent {
            PrivacyAwareText(
                amount = 2500,
                isPrivacyMode = true,
                isCurrency = isCurrency,
                prefix = prefix,
                suffix = suffix,
            )
        }
    }

    @Test
    fun maskedCurrencyAmount_setsHiddenBalanceContentDescription() {
        renderMasked()

        composeTestRule.onNodeWithContentDescription("Hidden balance").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹ ****").assertIsDisplayed()
    }

    @Test
    fun maskedNonCurrencyAmount_setsHiddenBalanceContentDescription() {
        renderMasked(isCurrency = false)

        composeTestRule.onNodeWithContentDescription("Hidden balance").assertIsDisplayed()
        composeTestRule.onNodeWithText("****").assertIsDisplayed()
    }

    @Test
    fun maskedAmountWithWhitespaceOnlyPrefixAndSuffix_keepsBareHiddenBalanceDescription() {
        renderMasked(prefix = " ", suffix = " ")

        composeTestRule.onNodeWithContentDescription("Hidden balance").assertIsDisplayed()
        composeTestRule.onNodeWithText(" ₹ **** ").assertIsDisplayed()
    }

    @Test
    fun maskedAmountWithPrefix_announcesPrefixAroundHiddenBalance() {
        renderMasked(prefix = "Balance: ")

        composeTestRule.onNodeWithContentDescription("Balance: hidden balance").assertIsDisplayed()
        composeTestRule.onNodeWithText("Balance: ₹ ****").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Hidden balance").assertDoesNotExist()
    }

    @Test
    fun maskedAmountWithSuffixOnly_announcesHiddenBalanceAndSuffix() {
        renderMasked(suffix = " left")

        composeTestRule.onNodeWithContentDescription("hidden balance left").assertIsDisplayed()
    }

    @Test
    fun maskedNonCurrencyAmountWithPrefix_replacesNumberMask() {
        renderMasked(isCurrency = false, prefix = "$")

        composeTestRule.onNodeWithContentDescription("\$hidden balance").assertIsDisplayed()
        composeTestRule.onNodeWithText("\$****").assertIsDisplayed()
        composeTestRule.assertNoContentDescriptionMatches(Regex(Regex.escape(MASKED_NUMBER_TEXT)))
    }

    @Test
    fun privacyAmountSemantics_replacesNumberMaskInCompoundText() {
        composeTestRule.setContent {
            val text = "Result: Shop ($MASKED_NUMBER_TEXT)"
            Text(text = text, modifier = Modifier.privacyAmountSemantics(isPrivacyMode = true, text = text))
        }

        composeTestRule.onNodeWithContentDescription("Result: Shop (hidden balance)").assertIsDisplayed()
        composeTestRule.assertNoContentDescriptionMatches(Regex(Regex.escape(MASKED_NUMBER_TEXT)))
    }

    @Test
    fun privacyAmountSemantics_replacesCurrencyMaskBeforeNumberMask() {
        composeTestRule.setContent {
            val text = "Paid $MASKED_CURRENCY_TEXT of $MASKED_NUMBER_TEXT items"
            Text(text = text, modifier = Modifier.privacyAmountSemantics(isPrivacyMode = true, text = text))
        }

        composeTestRule.onNodeWithContentDescription("Paid hidden balance of hidden balance items").assertIsDisplayed()
        composeTestRule.assertNoContentDescriptionMatches(Regex("₹"))
    }

    @Test
    fun unmaskedAmount_doesNotSetHiddenBalanceContentDescription() {
        composeTestRule.setContent {
            PrivacyAwareText(
                amount = 500,
                isPrivacyMode = false,
                isCurrency = true,
                prefix = "Limit: ",
            )
        }

        composeTestRule.onNodeWithContentDescription("Hidden balance").assertDoesNotExist()
        composeTestRule
            .onNodeWithText("Limit: ", substring = true)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
    }

    @Test
    fun maskedAmountViaLocalPrivacyMode_withPrefixAndSuffix_announcesPrefixAndSuffix() {
        composeTestRule.setContent {
            PersonalFinanceAppTheme(isPrivacyModeEnabled = true) {
                PrivacyAwareText(
                    amount = 9000,
                    prefix = "Unbilled: ",
                    suffix = " • 7d left",
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("Unbilled: hidden balance • 7d left").assertIsDisplayed()
        composeTestRule.onNodeWithText("Unbilled: ₹ **** • 7d left").assertIsDisplayed()
    }
}
