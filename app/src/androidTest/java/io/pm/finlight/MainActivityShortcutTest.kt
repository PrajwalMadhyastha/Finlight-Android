package io.pm.finlight

import android.Manifest
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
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
    @get:Rule
    val composeTestRule = createEmptyComposeRule()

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
                ),
            )

    @Test
    fun mainActivity_clearsConsumedShortcutIntentActionAcrossRecreation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val launchIntent =
            Intent(
                ApplicationProvider.getApplicationContext(),
                MainActivity::class.java,
            ).apply {
                action = MainActivity.ACTION_ADD_EXPENSE
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

        var currentActivity: MainActivity? = null
        try {
            // Note: ActivityScenario.recreate() ignores lifecycle callbacks when MainActivity clears
            // intent.action = null (filterEquals no longer matches startActivityIntent), so track
            // the live MainActivity instance via ActivityLifecycleMonitorRegistry instead.
            currentActivity = instrumentation.startActivitySync(launchIntent) as MainActivity

            // 1. Wait for shortcut navigation to open Add Transaction
            composeTestRule.waitUntil(timeoutMillis = 15_000) {
                composeTestRule.onAllNodesWithText("Save Transaction").fetchSemanticsNodes().isNotEmpty()
            }

            // 2. Verify MainActivity's onShortcutActionConsumed cleared intent.action
            instrumentation.runOnMainSync {
                assertNull(
                    "Consumed shortcut action must be cleared from MainActivity.intent",
                    currentActivity?.intent?.action,
                )
            }

            // 3. Navigate back to Dashboard and recreate MainActivity
            composeTestRule.onNodeWithContentDescription("Back").performClick()
            composeTestRule.waitUntil(timeoutMillis = 10_000) {
                composeTestRule.onAllNodesWithText("Transactions").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.waitForIdle()

            val firstActivity = currentActivity
            currentActivity = recreateAndWaitForResumed(firstActivity)
            assertNotSame(firstActivity, currentActivity)
            composeTestRule.waitForIdle()

            // 4. Verify Dashboard is shown and ACTION_ADD_EXPENSE is NOT replayed
            composeTestRule.waitUntil(timeoutMillis = 15_000) {
                composeTestRule.onAllNodesWithText("Transactions").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithText("Save Transaction").assertDoesNotExist()
            instrumentation.runOnMainSync {
                assertNull(currentActivity?.intent?.action)
            }

            // 5. Dispatch a fresh shortcut via onNewIntent / handleIntentForTesting
            instrumentation.runOnMainSync {
                val activity = requireNotNull(currentActivity)
                activity.handleIntentForTesting(
                    Intent(activity, MainActivity::class.java).apply {
                        action = MainActivity.ACTION_SEARCH
                    },
                )
            }

            composeTestRule.waitUntil(timeoutMillis = 15_000) {
                composeTestRule.onAllNodesWithText("Keyword (description, notes)").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithText("Keyword (description, notes)").assertIsDisplayed()

            instrumentation.runOnMainSync {
                assertNull(
                    "New shortcut action delivered via onNewIntent must also be cleared once consumed",
                    currentActivity?.intent?.action,
                )
            }

            // 6. Navigate back and recreate again to confirm ACTION_SEARCH doesn't replay either
            composeTestRule.onNodeWithContentDescription("Back").performClick()
            composeTestRule.waitUntil(timeoutMillis = 10_000) {
                composeTestRule.onAllNodesWithText("Transactions").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.waitForIdle()

            val secondActivity = currentActivity
            currentActivity = recreateAndWaitForResumed(secondActivity)
            assertNotSame(secondActivity, currentActivity)
            composeTestRule.waitForIdle()

            composeTestRule.waitUntil(timeoutMillis = 15_000) {
                composeTestRule.onAllNodesWithText("Transactions").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithText("Keyword (description, notes)").assertDoesNotExist()
            instrumentation.runOnMainSync {
                assertNull(currentActivity?.intent?.action)
            }
        } finally {
            instrumentation.runOnMainSync {
                currentActivity?.finish()
            }
        }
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
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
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
