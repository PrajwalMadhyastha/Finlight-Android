package io.pm.finlight

import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.pm.finlight.di.ServiceLocator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class MainActivityShortcutTest {
    private companion object {
        const val ADD_TRANSACTION_MARKER = "Save Transaction"
        const val SEARCH_MARKER = "Keyword (description, notes)"
        const val DASHBOARD_MARKER = "Transactions"

        /** Extra time for a (wrongly) replayed shortcut to navigate before asserting it did not. */
        const val SHORTCUT_SETTLE_MS = 1_500L
    }

    @get:Rule
    val composeTestRule = createEmptyComposeRule()

    @get:Rule
    val ruleChain: RuleChain = mainActivityTestRuleChain()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test
    fun mainActivity_clearsConsumedShortcutIntentActionAcrossRecreation() {
        var currentActivity: MainActivity? = null
        try {
            // Note: ActivityScenario.recreate() ignores lifecycle callbacks when MainActivity clears
            // intent.action = null (filterEquals no longer matches startActivityIntent), so track
            // the live MainActivity instance via ActivityLifecycleMonitorRegistry instead.
            currentActivity = launchMainActivity(MainActivity.ACTION_ADD_EXPENSE)

            // 1. Wait for shortcut navigation to open Add Transaction
            waitForText(ADD_TRANSACTION_MARKER)

            // 2. Verify MainActivity's onShortcutActionConsumed cleared intent.action
            instrumentation.runOnMainSync {
                assertNull(
                    "Consumed shortcut action must be cleared from MainActivity.intent",
                    currentActivity?.intent?.action,
                )
            }

            // 3. Navigate back to Dashboard and recreate MainActivity
            currentActivity = navigateBackRecreateAndVerifyNotReplayed(currentActivity, ADD_TRANSACTION_MARKER)

            // 5. Dispatch a fresh shortcut via onNewIntent / handleIntentForTesting
            deliverNewIntent(currentActivity, MainActivity.ACTION_SEARCH)

            waitForText(SEARCH_MARKER)
            composeTestRule.onNodeWithText(SEARCH_MARKER).assertIsDisplayed()

            instrumentation.runOnMainSync {
                assertNull(
                    "New shortcut action delivered via onNewIntent must also be cleared once consumed",
                    currentActivity?.intent?.action,
                )
            }

            // 6. Navigate back and recreate again to confirm ACTION_SEARCH doesn't replay either
            currentActivity = navigateBackRecreateAndVerifyNotReplayed(currentActivity, SEARCH_MARKER)
        } finally {
            finish(currentActivity)
        }
    }

    /**
     * Simulates restoration after process death: the system re-delivers the original launch intent
     * (still carrying the shortcut action) together with the saved state of an activity whose
     * shortcut was already consumed. The shortcut must not run again.
     */
    @Test
    fun mainActivity_doesNotReplayConsumedShortcutWhenRestoredWithIntentStillCarryingAction() {
        var currentActivity: MainActivity? = null
        try {
            currentActivity = launchMainActivity(MainActivity.ACTION_ADD_EXPENSE)
            waitForText(ADD_TRANSACTION_MARKER)

            val consumedActivity = currentActivity
            instrumentation.runOnMainSync {
                consumedActivity.intent.action = MainActivity.ACTION_ADD_EXPENSE
            }

            // The re-armed intent is never consumed again, so it legitimately keeps its action.
            currentActivity =
                navigateBackRecreateAndVerifyNotReplayed(
                    consumedActivity,
                    ADD_TRANSACTION_MARKER,
                    expectIntentActionCleared = false,
                )
        } finally {
            finish(currentActivity)
        }
    }

    /**
     * A shortcut delivered through onNewIntent while content is not composed yet (onboarding shown)
     * stays pending. After restoration with the original launch intent it must still run exactly once,
     * and must not replay on a further restoration.
     */
    @Test
    fun mainActivity_restoresPendingShortcutDeliveredViaOnNewIntent() {
        var currentActivity: MainActivity? = null
        try {
            setHasSeenOnboarding(false)
            val pendingActivity = launchMainActivity(action = null)
            currentActivity = pendingActivity
            deliverNewIntent(pendingActivity, MainActivity.ACTION_SEARCH)
            composeTestRule.waitForIdle()

            // The system restores with the original launch intent, not the one delivered via onNewIntent.
            instrumentation.runOnMainSync {
                pendingActivity.intent =
                    Intent(pendingActivity, MainActivity::class.java).apply { action = Intent.ACTION_MAIN }
            }
            currentActivity = recreateAndWaitForResumed(pendingActivity)
            setHasSeenOnboarding(true)

            waitForText(SEARCH_MARKER)
            composeTestRule.onNodeWithText(SEARCH_MARKER).assertIsDisplayed()

            currentActivity = navigateBackRecreateAndVerifyNotReplayed(currentActivity, SEARCH_MARKER)
        } finally {
            setHasSeenOnboarding(true)
            finish(currentActivity)
        }
    }

    @Test
    fun mainActivity_ignoresShortcutWhenRelaunchedFromHistory() {
        var currentActivity: MainActivity? = null
        try {
            currentActivity =
                launchMainActivity(
                    action = MainActivity.ACTION_ADD_EXPENSE,
                    extraFlags = Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY,
                )
            waitForText(DASHBOARD_MARKER)
            assertShortcutScreenAbsentAfterSettle(ADD_TRANSACTION_MARKER)
        } finally {
            finish(currentActivity)
        }
    }

    private fun launchMainActivity(
        action: String?,
        extraFlags: Int = 0,
    ): MainActivity {
        val launchIntent =
            Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java).apply {
                this.action = action
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or extraFlags)
            }
        return instrumentation.startActivitySync(launchIntent) as MainActivity
    }

    private fun deliverNewIntent(
        activity: MainActivity,
        action: String,
    ) {
        instrumentation.runOnMainSync {
            activity.handleIntentForTesting(
                Intent(activity, MainActivity::class.java).apply { this.action = action },
            )
        }
    }

    private fun setHasSeenOnboarding(hasSeen: Boolean) {
        runBlocking {
            ServiceLocator.provideSettingsRepository(instrumentation.targetContext).setHasSeenOnboarding(hasSeen)
        }
    }

    private fun finish(activity: MainActivity?) {
        instrumentation.runOnMainSync { activity?.finish() }
    }

    private fun waitForText(
        text: String,
        timeoutMillis: Long = 15_000,
    ) {
        composeTestRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeTestRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun assertShortcutScreenAbsentAfterSettle(shortcutScreenMarker: String) {
        composeTestRule.waitForIdle()
        SystemClock.sleep(SHORTCUT_SETTLE_MS)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(shortcutScreenMarker).assertDoesNotExist()
    }

    private fun navigateBackRecreateAndVerifyNotReplayed(
        previousActivity: MainActivity,
        shortcutScreenMarker: String,
        expectIntentActionCleared: Boolean = true,
    ): MainActivity {
        composeTestRule.onNodeWithContentDescription("Back").performClick()
        waitForText(DASHBOARD_MARKER, timeoutMillis = 10_000)
        composeTestRule.waitForIdle()

        val recreated = recreateAndWaitForResumed(previousActivity)
        assertNotSame(previousActivity, recreated)
        composeTestRule.waitForIdle()

        waitForText(DASHBOARD_MARKER)
        assertShortcutScreenAbsentAfterSettle(shortcutScreenMarker)
        if (expectIntentActionCleared) {
            instrumentation.runOnMainSync {
                assertNull(recreated.intent?.action)
            }
        }
        return recreated
    }

    private fun recreateAndWaitForResumed(oldActivity: MainActivity): MainActivity {
        val resumedRef = AtomicReference<MainActivity?>()
        val latch = CountDownLatch(1)
        val callback =
            ActivityLifecycleCallback { activity, stage ->
                if (activity is MainActivity && activity !== oldActivity && stage == Stage.RESUMED) {
                    resumedRef.set(activity)
                    latch.countDown()
                }
            }
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        monitor.addLifecycleCallback(callback)
        try {
            instrumentation.runOnMainSync {
                oldActivity.recreate()
            }
            check(latch.await(15, TimeUnit.SECONDS)) {
                "Timed out waiting for recreated MainActivity to reach RESUMED"
            }
            return requireNotNull(resumedRef.get())
        } finally {
            monitor.removeLifecycleCallback(callback)
        }
    }
}
