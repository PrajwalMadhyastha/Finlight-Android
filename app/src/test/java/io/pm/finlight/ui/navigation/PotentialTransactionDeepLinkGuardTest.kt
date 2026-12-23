package io.pm.finlight.ui.navigation

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.TestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Pins where the PotentialTransaction deep-link guard lands for a rejected payload: the previous entry when the
 * deep link built a parent stack (NEW_TASK), and the graph start when it arrived on another app's task (flags 0).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class PotentialTransactionDeepLinkGuardTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var navController: NavHostController

    private fun setNavHost() {
        composeTestRule.setContent {
            navController = rememberNavController()
            NavHost(navController, startDestination = SPLASH_ROUTE) {
                composable(SPLASH_ROUTE) {}
                transactionsNavGraph(navController)
            }
        }
        composeTestRule.waitForIdle()
    }

    private fun assertRejectedDeepLinkLandsOnSplash(
        uri: String,
        flags: Int,
    ) {
        setNavHost()
        composeTestRule.runOnIdle {
            navController.handleDeepLink(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(flags))
        }
        composeTestRule.waitForIdle()
        val landed = composeTestRule.runOnIdle { navController.currentBackStackEntry }
        assertNotNull("$uri must leave a valid entry on the back stack", landed)
        assertEquals(SPLASH_ROUTE, landed!!.destination.route)

        // Idempotent: a further idle pass must not pop again.
        composeTestRule.waitForIdle()
        assertEquals(landed.id, composeTestRule.runOnIdle { navController.currentBackStackEntry?.id })
    }

    @Test
    fun malformedApproveDeepLink_fromOtherTask_navigatesToGraphStart() {
        assertRejectedDeepLinkLandsOnSplash("${APPROVE_DEEP_LINK}x", 0)
    }

    @Test
    fun malformedApproveDeepLink_onNewTask_popsToPreviousEntry() {
        assertRejectedDeepLinkLandsOnSplash("${APPROVE_DEEP_LINK}x", NEW_TASK_FLAGS)
    }

    @Test
    fun malformedLinkRecurringDeepLink_fromOtherTask_navigatesToGraphStart() {
        assertRejectedDeepLinkLandsOnSplash("${LINK_RECURRING_DEEP_LINK}x", 0)
    }

    @Test
    fun malformedLinkRecurringDeepLink_onNewTask_popsToPreviousEntry() {
        assertRejectedDeepLinkLandsOnSplash("${LINK_RECURRING_DEEP_LINK}x", NEW_TASK_FLAGS)
    }

    private companion object {
        const val SPLASH_ROUTE = "splash_screen"
        const val NEW_TASK_FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
    }
}
