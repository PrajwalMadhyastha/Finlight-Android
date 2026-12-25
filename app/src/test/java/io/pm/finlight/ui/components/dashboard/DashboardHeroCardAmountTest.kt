package io.pm.finlight.ui.components.dashboard

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.mockk
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.MASKED_CURRENCY
import io.pm.finlight.ui.assertTextCount
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.setThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.text.NumberFormat
import java.util.Locale

/**
 * Regression tests for #541: the Income, Budget and Safe to Spend figures on the dashboard hero card
 * must show the exact `Long` amount, not its `Float`/`Int` approximation, on first display and after
 * an animated change settles.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class DashboardHeroCardAmountTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val navController: NavController = mockk(relaxed = true)

    @Test
    fun dashboardHeroCard_showsExactStatAmountsAboveFloatAndIntRange() {
        renderLargeHeroCard()

        composeTestRule.assertTextCount(expected(LARGE_INCOME), 1)
        composeTestRule.assertTextCount(expected(LARGE_BUDGET), 1)
        composeTestRule.assertTextCount("Total: " + expected(LARGE_BUDGET), 1)
        composeTestRule.assertTextCount(expected(LARGE_SAFE_TO_SPEND), 1)
        wrongValues().forEach { composeTestRule.assertTextCount(it, 0) }
    }

    @Test
    fun dashboardHeroCard_animatedStatChange_settlesOnExactLong() {
        var income by mutableStateOf(100L)
        composeTestRule.setThemedContent {
            HeroCardHost(income = income, totalBudget = 1_000L, safeToSpend = 10L)
        }
        composeTestRule.assertTextCount(expected(100L), 1)

        income = LARGE_INCOME
        composeTestRule.waitForIdle()

        composeTestRule.assertTextCount(expected(LARGE_INCOME), 1)
        composeTestRule.assertTextCount(expected(16_777_216L), 0)
    }

    @Test
    fun dashboardHeroCard_privacyMode_masksLargeStatAmounts() {
        renderLargeHeroCard(isPrivacyModeEnabled = true)

        // Exact-match masked nodes: Spent, Income, Budget and Safe to Spend (Remaining/Total carry prefixes).
        composeTestRule.assertTextCount(MASKED_CURRENCY, 4)
        composeTestRule.assertTextCount("Total: $MASKED_CURRENCY", 1)
        composeTestRule.assertTextsAbsent(
            expected(LARGE_INCOME),
            expected(LARGE_BUDGET),
            expected(LARGE_SAFE_TO_SPEND),
            *wrongValues(),
        )
    }

    private fun renderLargeHeroCard(isPrivacyModeEnabled: Boolean = false) {
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            HeroCardHost(
                income = LARGE_INCOME,
                totalBudget = LARGE_BUDGET,
                safeToSpend = LARGE_SAFE_TO_SPEND,
                isPrivacyModeEnabled = isPrivacyModeEnabled,
            )
        }
    }

    /** The values the old `Float`/`roundToInt()` path rendered for the large inputs. */
    private fun wrongValues(): Array<String> = arrayOf(expected(16_777_216L), expected(2_147_483_647L), expected(-2_147_483_648L))

    /** Formats [value] the way `PrivacyAwareText` does, so the expectation holds under JVM and ICU grouping. */
    private fun expected(value: Long): String =
        NumberFormat
            .getCurrencyInstance(Locale.forLanguageTag("en-IN"))
            .apply {
                maximumFractionDigits = 0
                minimumFractionDigits = 0
            }.format(value)

    /** The single `DashboardHeroCard` call site; reads its inputs from state so it recomposes on change. */
    @Composable
    private fun HeroCardHost(
        income: Long,
        totalBudget: Long,
        safeToSpend: Long,
        isPrivacyModeEnabled: Boolean = false,
    ) {
        DashboardHeroCard(
            totalBudget = totalBudget,
            amountSpent = 1L,
            amountRemaining = 2L,
            income = income,
            safeToSpend = safeToSpend,
            navController = navController,
            monthYear = "December",
            budgetHealthSummary = "On track",
            isPrivacyModeEnabled = isPrivacyModeEnabled,
        )
    }

    private companion object {
        const val LARGE_INCOME = 16_777_217L
        const val LARGE_BUDGET = 2_147_483_649L
        const val LARGE_SAFE_TO_SPEND = -3_000_000_001L
    }
}
