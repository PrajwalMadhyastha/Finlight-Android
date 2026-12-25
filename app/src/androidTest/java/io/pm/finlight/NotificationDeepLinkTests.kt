package io.pm.finlight

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.utils.PotentialTransactionNavArg
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotificationDeepLinkTests {
    private val baseIntent =
        Intent(
            ApplicationProvider.getApplicationContext(),
            MainActivity::class.java
        ).apply {
            action = Intent.ACTION_VIEW
        }

    // Use createEmptyComposeRule so we can launch the Activity with a custom Intent
    // inside the test methods.
    @get:Rule
    val composeTestRule = androidx.compose.ui.test.junit4.createEmptyComposeRule()

    @get:Rule
    val ruleChain: RuleChain =
        RuleChain
            .outerRule(DisableOnboardingRule())
            .around(DisableAppLockRule())
            .around(SeedDatabaseRule())
            .around(
                GrantPermissionRule.grant(
                    Manifest.permission.READ_SMS,
                    Manifest.permission.RECEIVE_SMS,
                    Manifest.permission.POST_NOTIFICATIONS,
                )
            )

    @Test
    fun test_deepLinkToReportsScreen() {
        val intent =
            Intent(baseIntent).apply {
                data = Uri.parse("app://finlight.pm.io/reports")
            }

        val scenario = ActivityScenario.launch<MainActivity>(intent)

        try {
            // Wait for splash screen to clear and the destination to load
            composeTestRule.waitUntil(timeoutMillis = 15000) {
                composeTestRule.onAllNodesWithText("Reports").fetchSemanticsNodes().isNotEmpty() ||
                    composeTestRule.onAllNodesWithText("Spending Consistency").fetchSemanticsNodes().isNotEmpty()
            }

            // Check that we are on the Reports screen (Spending Consistency is a key card on Reports)
            composeTestRule.onNodeWithText("Spending Consistency", substring = true).assertIsDisplayed()
        } finally {
            scenario.close()
        }
    }

    @Test
    fun test_deepLinkToReportScreen() {
        // Deep link to a specific report (e.g. monthly for a specific date)
        // Uses the registered deep link: app://finlight.pm.io/report/{timePeriod}?date={date}&showPreviousMonth={showPreviousMonth}
        val intent =
            Intent(baseIntent).apply {
                data = Uri.parse("app://finlight.pm.io/report/MONTHLY?date=1704067200000&showPreviousMonth=false")
            }

        val scenario = ActivityScenario.launch<MainActivity>(intent)

        try {
            // Wait for the TimePeriodReportScreen to load (it will have the Spending Summary card)
            composeTestRule.waitUntil(timeoutMillis = 15000) {
                composeTestRule.onAllNodesWithText("Total Spent").fetchSemanticsNodes().isNotEmpty()
            }

            // Verify the screen actually loaded
            composeTestRule.onNodeWithText("Total Spent", substring = true).assertIsDisplayed()
        } finally {
            scenario.close()
        }
    }

    @Test
    fun test_deepLinkToTransactionDetailScreen() {
        // Deep link to transaction detail (transaction ID 1 is seeded by SeedDatabaseRule)
        val intent =
            Intent(baseIntent).apply {
                data = Uri.parse("app://finlight.pm.io/transaction_detail/${TestDataSeeder.TXN_COFFEE_ID}")
            }

        val scenario = ActivityScenario.launch<MainActivity>(intent)

        try {
            // Wait for the TransactionDetailScreen to load
            composeTestRule.waitUntil(timeoutMillis = 15000) {
                composeTestRule.onAllNodesWithTag("transaction_detail_lazy_column").fetchSemanticsNodes().isNotEmpty()
            }

            // Verify the screen actually loaded
            composeTestRule.onNodeWithTag("transaction_detail_lazy_column").assertIsDisplayed()
        } finally {
            scenario.close()
        }
    }

    /** Launches MainActivity with [uri], waits for [readyCondition], runs [assertions] and closes the scenario. */
    private fun launchDeepLink(
        uri: String,
        readyCondition: () -> Boolean,
        assertions: () -> Unit = {},
    ) {
        // Privacy Mode masks digits in SMS text; keep it off so the % / + assertions see the real text.
        runBlocking { ServiceLocator.provideSettingsRepository(ApplicationProvider.getApplicationContext()).savePrivacyModeEnabled(false) }
        val scenario = ActivityScenario.launch<MainActivity>(Intent(baseIntent).apply { data = Uri.parse(uri) })
        try {
            composeTestRule.waitUntil(timeoutMillis = 15000) { readyCondition() }
            assertions()
        } finally {
            scenario.close()
        }
    }

    private fun hasNodesWithText(text: String): Boolean =
        composeTestRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun hasTaggedNodeWithText(
        tag: String,
        text: String,
    ): Boolean = composeTestRule.onAllNodes(hasTestTag(tag) and hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun isOnDashboardWithout(screenTitle: String): Boolean =
        composeTestRule.onAllNodesWithTag("nav_item_Dashboard").fetchSemanticsNodes().isNotEmpty() &&
            !hasNodesWithText(screenTitle)

    private fun assertMalformedLinksReturnToDashboard(
        uris: List<String>,
        screenTitle: String,
    ) {
        uris.forEach { uri ->
            launchDeepLink(uri, readyCondition = { isOnDashboardWithout(screenTitle) }) {
                composeTestRule.onAllNodesWithText(screenTitle).assertCountEquals(0)
            }
        }
    }

    private fun encodedPercentPlusTxn(): String =
        PotentialTransactionNavArg.encode(
            PotentialTransaction(789L, "TravelSender", 50.0, "expense", PERCENT_PLUS_MERCHANT, PERCENT_PLUS_MESSAGE, date = 1_797_968_285_254L),
        )

    @Test
    fun test_malformedApproveDeepLink_doesNotCrash_andReturnsToDashboard() {
        assertMalformedLinksReturnToDashboard(
            listOf("x", "%25", "%7B%7D", "", "null").map { "app://finlight.pm.io/approve_transaction_screen?potentialTxnJson=$it" },
            screenTitle = "Approve Transaction",
        )
    }

    @Test
    fun test_malformedLinkRecurringDeepLink_doesNotCrash() {
        assertMalformedLinksReturnToDashboard(
            listOf("x", "%25", "%7B%7D", "null", "").map { "app://finlight.pm.io/link_recurring/$it" },
            screenTitle = "Confirm Recurring Payment",
        )
    }

    @Test
    fun test_validApproveDeepLink_withPercentAndPlus_opensScreenUnchanged() {
        val uri = "app://finlight.pm.io/approve_transaction_screen?potentialTxnJson=${encodedPercentPlusTxn()}"
        launchDeepLink(uri, readyCondition = { hasNodesWithText("Approve Transaction") && hasNodesWithText(PERCENT_PLUS_MERCHANT) })
    }

    @Test
    fun test_validLinkRecurringDeepLink_withPercentAndPlus_opensScreenUnchanged() {
        val uri = "app://finlight.pm.io/link_recurring/${encodedPercentPlusTxn()}"
        launchDeepLink(uri, readyCondition = { hasNodesWithText("Confirm Recurring Payment") && hasNodesWithText(PERCENT_PLUS_MERCHANT) })
    }

    @Test
    fun test_linkTransactionRoute_withPercentAndPlus_opensScreenUnchanged() {
        val uri = "android-app://androidx.navigation/link_transaction_screen/${encodedPercentPlusTxn()}"
        launchDeepLink(uri, readyCondition = { hasNodesWithText(PERCENT_PLUS_MESSAGE) })
    }

    @Test
    fun test_ruleCreationRoute_withPercentAndPlus_opensScreenUnchanged() {
        val uri = "android-app://androidx.navigation/rule_creation_screen?potentialTransactionJson=${encodedPercentPlusTxn()}"
        launchDeepLink(uri, readyCondition = { hasTaggedNodeWithText("sms_input_field", PERCENT_PLUS_MESSAGE) })
    }

    @Test
    fun test_csvEditRoute_withPercentAndPlus_prefillsUnchanged() {
        val csvJson = Uri.encode("{\"Description\":\"$PERCENT_PLUS_MERCHANT\",\"Amount\":\"5\"}")
        val uri = "android-app://androidx.navigation/add_transaction?isCsvEdit=true&csvLineNumber=2&initialDataJson=$csvJson"
        launchDeepLink(uri, readyCondition = { hasTaggedNodeWithText("description_text_field", PERCENT_PLUS_MERCHANT) })
    }

    private companion object {
        const val PERCENT_PLUS_MERCHANT = "A+B 5% Store"
        const val PERCENT_PLUS_MESSAGE = "Get 5% cashback a+b 100%"
    }
}
