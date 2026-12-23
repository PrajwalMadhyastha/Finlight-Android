package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.ui.components.HIDDEN_BALANCE_DESCRIPTION
import io.pm.finlight.ui.components.MASKED_CURRENCY_TEXT
import io.pm.finlight.ui.theme.LocalPrivacyMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class SplitTransactionScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun parentTxn(
        amount: Double = 240.0,
        originalAmount: Double? = null,
        currencyCode: String? = null,
    ) = Transaction(
        id = 1,
        description = "Dinner",
        amount = amount,
        originalAmount = originalAmount,
        currencyCode = currencyCode,
        isSplit = false,
        date = 1000L,
        accountId = 1,
        categoryId = 1,
        notes = null,
    )

    private fun foreignParentTxn() = parentTxn(amount = 8300.0, originalAmount = 100.0, currencyCode = "USD")

    private fun setHeader(
        parent: Transaction,
        remaining: Double,
        isPrivacyMode: Boolean = false,
    ) {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalPrivacyMode provides isPrivacyMode) {
                SplitHeader(parentTransaction = parent, remainingAmount = remaining)
            }
        }
    }

    private fun assertMaskedHeader(vararg hiddenFigures: String) {
        composeTestRule.onNodeWithText("Total Amount").assertIsDisplayed()
        composeTestRule.onNodeWithText(MASKED_CURRENCY_TEXT).assertIsDisplayed()
        composeTestRule.onNodeWithText("Remaining: $MASKED_CURRENCY_TEXT").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription(HIDDEN_BALANCE_DESCRIPTION).assertExists()
        composeTestRule.onNodeWithContentDescription("Remaining: hidden balance").assertExists()
        hiddenFigures.forEach { figure ->
            composeTestRule
                .onAllNodes(hasText(figure, substring = true) or hasContentDescription(figure, substring = true))
                .assertCountEquals(0)
        }
    }

    @Test
    fun `SplitHeader displays negative remaining amount with leading minus and currency symbol`() {
        setHeader(parentTxn(), remaining = -14.0)

        composeTestRule.onNodeWithText("Total Amount").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹240.00").assertIsDisplayed()
        composeTestRule.onNodeWithText("Remaining: -₹14.00").assertIsDisplayed()
        composeTestRule.onNodeWithText("Remaining: ₹₹14.00").assertDoesNotExist()
    }

    @Test
    fun `SplitHeader displays positive remaining amount correctly`() {
        setHeader(parentTxn(), remaining = 14.0)

        composeTestRule.onNodeWithText("Remaining: ₹14.00").assertIsDisplayed()
    }

    @Test
    fun `SplitHeader displays zero remaining amount correctly`() {
        setHeader(parentTxn(), remaining = 0.0)

        composeTestRule.onNodeWithText("Remaining: ₹0.00").assertIsDisplayed()
    }

    @Test
    fun `SplitHeader displays foreign currency with negative remaining amount correctly`() {
        setHeader(foreignParentTxn(), remaining = -15.0)

        composeTestRule.onNodeWithText("$100.00").assertIsDisplayed()
        composeTestRule.onNodeWithText("Remaining: -$15.00").assertIsDisplayed()
        composeTestRule.onNodeWithText("Remaining: $$15.00").assertDoesNotExist()
    }

    @Test
    fun `SplitHeader masks total and remaining in privacy mode for home currency`() {
        setHeader(parentTxn(), remaining = -14.0, isPrivacyMode = true)

        composeTestRule.onNodeWithText("₹240.00").assertDoesNotExist()
        composeTestRule.onNodeWithText("Remaining: -₹14.00").assertDoesNotExist()
        assertMaskedHeader("240", "14")
    }

    @Test
    fun `SplitHeader masks total and remaining in privacy mode for foreign currency`() {
        setHeader(foreignParentTxn(), remaining = -15.0, isPrivacyMode = true)

        composeTestRule.onNodeWithText("$100.00").assertDoesNotExist()
        composeTestRule.onNodeWithText("Remaining: -$15.00").assertDoesNotExist()
        assertMaskedHeader("100", "8300", "15")
    }

    @Test
    fun `SplitHeader masks balanced remaining in privacy mode`() {
        setHeader(parentTxn(), remaining = 0.0, isPrivacyMode = true)

        composeTestRule.onAllNodesWithText("Remaining: ₹0.00").assertCountEquals(0)
        assertMaskedHeader("240", "0.00")
    }
}
