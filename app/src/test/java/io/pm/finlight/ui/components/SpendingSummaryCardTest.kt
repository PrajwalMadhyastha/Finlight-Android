package io.pm.finlight.ui.components

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.MASKED_CURRENCY
import io.pm.finlight.ui.assertTextCount
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.setThemedContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class SpendingSummaryCardTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun renderCard(
        isPrivacyModeEnabled: Boolean,
        totalSpent: Long = 25000L,
        totalIncome: Long = 60000L,
        averageSpent: Double? = 20000.0,
        averageIncome: Double? = 50000.0,
    ) {
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            SpendingSummaryCard(
                totalSpent = totalSpent,
                totalIncome = totalIncome,
                averageSpent = averageSpent,
                averageIncome = averageIncome,
            )
        }
    }

    @Test
    fun spendingSummaryCard_privacyModeDisabled_rendersTotalsAndAverages() {
        renderCard(isPrivacyModeEnabled = false)

        composeTestRule.onNodeWithText("₹60,000").assertIsDisplayed()
        composeTestRule.onNodeWithText("Avg: ₹50,000/mo").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹25,000").assertIsDisplayed()
        composeTestRule.onNodeWithText("Avg: ₹20,000/mo").assertIsDisplayed()
        composeTestRule.onNodeWithText("Totals & Averages exclude selected outliers").assertIsDisplayed()
    }

    @Test
    fun spendingSummaryCard_privacyModeEnabled_masksTotalsAndAverages() {
        renderCard(isPrivacyModeEnabled = true)

        composeTestRule.assertTextsAbsent("60,000", "50,000", "25,000", "20,000")
        composeTestRule.assertTextCount(MASKED_CURRENCY, 2)
        composeTestRule.assertTextCount("Avg: $MASKED_CURRENCY/mo", 2)
        assertEquals(
            4,
            composeTestRule.onAllNodesWithContentDescription("Hidden balance").fetchSemanticsNodes().size,
        )
        composeTestRule.onNodeWithText("Totals & Averages exclude selected outliers").assertIsDisplayed()
    }

    @Test
    fun spendingSummaryCard_nullAverages_omitsAverageRowsAndMaskingWorks() {
        renderCard(isPrivacyModeEnabled = true, averageSpent = null, averageIncome = null)

        composeTestRule.assertTextsAbsent("60,000", "25,000", "Avg:")
        composeTestRule.assertTextCount(MASKED_CURRENCY, 2)
        composeTestRule.onNodeWithText("Totals & Averages exclude selected outliers").assertDoesNotExist()
    }
}
