package io.pm.finlight.ui.screens.transactiondetail

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.privacyTestDetails
import io.pm.finlight.ui.privacyTestTransaction
import io.pm.finlight.ui.renderSpotlightHeader
import io.pm.finlight.ui.setThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

/**
 * Regression tests for #523: the spotlight header must show the exact stored `Double` amount,
 * not its `Float` approximation, on first display and after an animated change settles.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class TransactionSpotlightHeaderAmountTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun spotlightHeader_showsExactSubPaisaAmountAboveFloatPrecision() = assertHeaderShowsExact(150000.01)

    @Test
    fun spotlightHeader_showsExactAmountWhenFloatRoundsHalfEven() = assertHeaderShowsExact(1234567.89)

    @Test
    fun spotlightHeader_showsExactOddRupeeAmountAboveFloatIntegerRange() = assertHeaderShowsExact(20000001.0)

    @Test
    fun spotlightHeader_animatedAmountChange_settlesOnExactDouble() {
        var amount by mutableStateOf(100.0)
        composeTestRule.setThemedContent { AmountHeader(amount) }
        composeTestRule.onNodeWithText(expected(100.0)).assertExists()

        amount = 1234567.89
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(expected(1234567.89)).assertExists()
        composeTestRule.onNodeWithText(expected(1234567.88)).assertDoesNotExist()
    }

    private fun assertHeaderShowsExact(amount: Double) {
        composeTestRule.renderSpotlightHeader(details = privacyTestDetails(transaction = privacyTestTransaction(amount = amount)))
        composeTestRule.onNodeWithText(expected(amount)).assertExists()
    }

    /** Formats [value] the way `PrivacyAwareText` does, so the expectation holds under JVM and ICU grouping. */
    private fun expected(value: Double): String =
        NumberFormat
            .getCurrencyInstance(Locale.forLanguageTag("en-IN"))
            .apply {
                maximumFractionDigits = 2
                minimumFractionDigits = 2
            }.format(value)

    @Composable
    private fun AmountHeader(amount: Double) {
        val d = privacyTestDetails(transaction = privacyTestTransaction(amount = amount))
        TransactionSpotlightHeader(d, Date(d.transaction.date), 1, false, onDescriptionClick = {}, onAmountClick = {}, onCategoryClick = {}, onDateTimeClick = {}, onSplitClick = {}, onVisitCountClick = {})
    }
}
