package io.pm.finlight.ui.auth

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.TestApplication
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Issue #525: RouteExitEffect tells an App Lock relock unmount apart from a real route exit. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class RouteExitEffectTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val harness = RelockTestHarness(composeTestRule)
    private var onRoute by mutableStateOf(true)
    private var exits = 0

    private fun relockTest(block: () -> Unit) = withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS, block)

    private fun exitRoute() = composeTestRule.runOnUiAndWait { onRoute = false }

    @Composable
    private fun CountingRoute() {
        RouteExitEffect { exits++ }
        Text("Screen B")
    }

    @Test
    fun routeExitEffect_skipsOnRouteExitWhenAppLockHidesContentAndRunsOnLaterExit() =
        relockTest {
            harness.setContent { if (onRoute) CountingRoute() }

            harness.relock()
            composeTestRule.onNodeWithText("Screen B").assertDoesNotExist()
            assertEquals(0, exits)
            harness.unlock()
            composeTestRule.onNodeWithText("Screen B").assertIsDisplayed()
            assertEquals(0, exits)
            exitRoute()
            assertEquals(1, exits)
        }

    @Test
    fun routeExitEffect_runsOnRouteExitWithoutLockScreenProvider() {
        composeTestRule.setContent { if (onRoute) CountingRoute() }

        exitRoute()

        assertEquals(1, exits)
    }

    @Test
    fun routeExitEffect_skipsOnRouteExitWhileAppLockStateIsUnknown() =
        relockTest {
            harness.setContent { if (onRoute) CountingRoute() }

            composeTestRule.runOnUiAndWait { harness.appLockFlow.value = null }
            composeTestRule.onNodeWithText("Screen B").assertDoesNotExist()
            assertEquals(0, exits)
            composeTestRule.runOnUiAndWait { harness.appLockFlow.value = true }
            composeTestRule.onNodeWithText("Screen B").assertIsDisplayed()
            exitRoute()
            assertEquals(1, exits)
        }

    @Test
    fun routeExitEffect_invokesLatestCallback() {
        var useSecond by mutableStateOf(false)
        var first = 0
        var second = 0
        composeTestRule.setContent {
            if (onRoute) RouteExitEffect(if (useSecond) ({ second++ }) else ({ first++ }))
        }

        composeTestRule.runOnUiAndWait { useSecond = true }
        exitRoute()

        assertEquals(0, first)
        assertEquals(1, second)
    }

    @Test
    fun routeExitEffect_runsWhenLeavingEntryIsRemovedByRelock() =
        relockTest {
            val leavingEntry =
                object : LifecycleOwner {
                    override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.CREATED }
                }
            harness.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides leavingEntry) { CountingRoute() }
            }

            harness.relock()

            assertEquals(1, exits)
        }

    @Test
    fun routeExitEffect_runsForPoppedRouteFrozenInExitTransitionAtRelock() =
        relockTest {
            harness.setNavHostContent { CountingRoute() }

            harness.popFrozenThenRelock(
                whileLeaving = {
                    composeTestRule.onNodeWithText("Screen B").assertExists()
                    assertEquals(0, exits)
                },
                afterRelock = { assertEquals(1, exits) },
            )

            composeTestRule.onNodeWithText("Screen A").assertIsDisplayed()
            assertEquals(1, exits)
        }

    @Test
    fun routeExitEffect_skipsForVisibleNavHostRouteAtRelockAndRunsOnPop() =
        relockTest {
            harness.setNavHostContent { CountingRoute() }

            harness.relock()
            assertEquals(0, exits)
            harness.unlock()
            composeTestRule.onNodeWithText("Screen B").assertIsDisplayed()
            assertEquals(0, exits)
            composeTestRule.runOnUiAndWait { harness.navController.popBackStack() }
            assertEquals(1, exits)
        }
}
