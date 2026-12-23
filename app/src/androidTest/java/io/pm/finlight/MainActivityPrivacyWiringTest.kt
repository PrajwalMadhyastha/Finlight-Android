package io.pm.finlight

import android.content.Intent
import android.view.WindowManager
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.pm.finlight.data.db.AppDatabase
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.ui.components.MASKED_CURRENCY_TEXT
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Covers the only place that connects the App Lock and Privacy Mode settings to the window
 * (`FLAG_SECURE`) and to `LocalPrivacyMode`: the real [MainActivity]. Each test fails if the matching
 * wiring in `MainActivity.setContent` is removed. Settings are restored in `finally`.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityPrivacyWiringTest {
    private companion object {
        const val GOAL_NAME = "PrivacyWiring Goal"
        const val GOAL_TARGET_AMOUNT = 12_345.0
        const val GOAL_TARGET_AMOUNT_TEXT = "12,345"
        const val SETTLE_TIMEOUT_MS = 10_000L
    }

    @get:Rule
    val composeTestRule = createEmptyComposeRule()

    @get:Rule
    val ruleChain: RuleChain = mainActivityTestRuleChain(clearDatabase = true)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val settingsRepository get() = ServiceLocator.provideSettingsRepository(context)
    private val appLockManager get() = ServiceLocator.provideAppLockManager(context)

    @Test
    fun flagSecure_followsAppLock_whilePrivacyModeOff() {
        withRestoredSettings {
            setPrivacyMode(false)
            // Keep the session unlocked so the test does not depend on a device credential.
            appLockManager.onUnlockSuccess()

            withMainActivity { activity ->
                composeTestRule.waitForIdle()
                assertFalse("App Lock off and Privacy Mode off must not secure the window", isSecure(activity))

                setAppLock(true)
                awaitSecure(activity, expected = true)

                setAppLock(false)
                awaitSecure(activity, expected = false)
            }

            // App Lock already on at launch: the first composition sees null -> true.
            setAppLock(true)
            withMainActivity { activity -> awaitSecure(activity, expected = true) }
        }
    }

    @Test
    fun flagSecure_followsPrivacyMode_whileAppLockOff() {
        withRestoredSettings {
            setAppLock(false)
            setPrivacyMode(false)

            withMainActivity { activity ->
                composeTestRule.waitForIdle()
                assertFalse("App Lock off and Privacy Mode off must not secure the window", isSecure(activity))

                setPrivacyMode(true)
                awaitSecure(activity, expected = true)

                setPrivacyMode(false)
                awaitSecure(activity, expected = false)
            }
        }
    }

    @Test
    fun privacyMode_reachesLocalPrivacyMode_throughMainActivity() {
        withRestoredSettings {
            setPrivacyMode(false)
            runBlocking {
                AppDatabase.getInstance(context).goalDao().insert(
                    Goal(
                        name = GOAL_NAME,
                        targetAmount = GOAL_TARGET_AMOUNT,
                        targetDate = null,
                        accountId = TestDataSeeder.ACCOUNT_BANK_ID,
                    ),
                )
            }

            withMainActivity {
                openGoalScreen()
                awaitTextPresence(GOAL_TARGET_AMOUNT_TEXT, present = true)
                awaitTextPresence(MASKED_CURRENCY_TEXT, present = false)

                setPrivacyMode(true)
                awaitTextPresence(MASKED_CURRENCY_TEXT, present = true)
                awaitTextPresence(GOAL_TARGET_AMOUNT_TEXT, present = false)

                setPrivacyMode(false)
                awaitTextPresence(GOAL_TARGET_AMOUNT_TEXT, present = true)
                awaitTextPresence(MASKED_CURRENCY_TEXT, present = false)
            }
        }
    }

    private fun withRestoredSettings(block: () -> Unit) {
        try {
            block()
        } finally {
            appLockManager.lock()
            setAppLock(false)
            setPrivacyMode(false)
        }
    }

    private fun withMainActivity(block: (MainActivity) -> Unit) {
        val launchIntent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(launchIntent) as MainActivity
        try {
            block(activity)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private fun setAppLock(enabled: Boolean) = runBlocking { settingsRepository.saveAppLockEnabled(enabled) }

    private fun setPrivacyMode(enabled: Boolean) = runBlocking { settingsRepository.savePrivacyModeEnabled(enabled) }

    private fun isSecure(activity: MainActivity): Boolean {
        val secure = AtomicBoolean(false)
        instrumentation.runOnMainSync {
            secure.set(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        }
        return secure.get()
    }

    private fun awaitSecure(
        activity: MainActivity,
        expected: Boolean,
    ) {
        composeTestRule.waitUntil(timeoutMillis = SETTLE_TIMEOUT_MS) { isSecure(activity) == expected }
    }

    private fun awaitTextPresence(
        text: String,
        present: Boolean,
    ) {
        composeTestRule.waitUntil(timeoutMillis = SETTLE_TIMEOUT_MS) {
            composeTestRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() == present
        }
    }

    private fun openGoalScreen() {
        composeTestRule.waitUntil(timeoutMillis = SETTLE_TIMEOUT_MS) {
            composeTestRule.onAllNodesWithTag("dashboard_lazy_column").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNode(hasTestTag("dashboard_lazy_column"))
            .performScrollToNode(hasText("Savings Goals", substring = true))
        composeTestRule.onNodeWithText("Savings Goals", substring = true).performClick()
        // "Add New Goal" (top bar) exists only on GoalScreen, so the assertions below never read the dashboard card.
        composeTestRule.waitUntil(timeoutMillis = SETTLE_TIMEOUT_MS) {
            composeTestRule.onAllNodesWithText("Add New Goal").fetchSemanticsNodes().isNotEmpty() &&
                composeTestRule.onAllNodesWithText(GOAL_NAME).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
