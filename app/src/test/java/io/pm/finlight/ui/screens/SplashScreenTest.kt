package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import io.pm.finlight.TestApplication
import io.pm.finlight.data.DataExportService
import io.pm.finlight.data.DataExportService.FirstLaunchSnapshotOutcome
import io.pm.finlight.ui.BottomNavItem
import io.pm.finlight.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class SplashScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val navController = mockk<NavHostController>(relaxed = true)
    private val settingsViewModel = mockk<SettingsViewModel>(relaxed = true)

    @After
    fun tearDown() {
        unmockkObject(DataExportService)
    }

    @Test
    fun splashScreen_rendersInitialProgressAndStatus() {
        every { settingsViewModel.isFirstLaunchComplete } returns MutableStateFlow(true)

        composeTestRule.setContent {
            SplashScreen(
                navController = navController,
                settingsViewModel = settingsViewModel,
            )
        }

        composeTestRule.waitForIdle()
        // Either initial or loading dashboard text is displayed
        val node = composeTestRule.onNodeWithText("Loading dashboard...")
        node.assertExists()
    }

    /** Composes SplashScreen on a first launch whose snapshot import policy returns [outcome], with a paused clock. */
    private fun launchSplash(outcome: FirstLaunchSnapshotOutcome) {
        every { settingsViewModel.isFirstLaunchComplete } returns MutableStateFlow(false)
        mockkObject(DataExportService)
        coEvery { DataExportService.importSnapshotOnFirstLaunch(any(), any()) } returns outcome
        composeTestRule.mainClock.autoAdvance = false

        composeTestRule.setContent {
            SplashScreen(
                navController = navController,
                settingsViewModel = settingsViewModel,
                ioDispatcher = UnconfinedTestDispatcher(),
            )
        }
        composeTestRule.mainClock.advanceTimeBy(FRAME_MILLIS)
    }

    /** Lets the splash delays elapse and asserts it navigated to the dashboard. */
    private fun assertNavigatedToDashboard() {
        composeTestRule.mainClock.advanceTimeBy(SPLASH_DELAYS_MILLIS)
        verify(exactly = 1) { navController.navigate(BottomNavItem.Dashboard.route, any<NavOptionsBuilder.() -> Unit>()) }
    }

    private fun assertFirstLaunchCompletion(outcome: FirstLaunchSnapshotOutcome) {
        launchSplash(outcome)
        assertNavigatedToDashboard()

        coVerify(exactly = 1) { DataExportService.importSnapshotOnFirstLaunch(any(), any()) }
        coVerify(exactly = if (outcome.completesFirstLaunch) 1 else 0) { settingsViewModel.setFirstLaunchComplete() }
    }

    @Test
    fun firstLaunch_retryLater_doesNotCompleteFirstLaunch() = assertFirstLaunchCompletion(FirstLaunchSnapshotOutcome.RETRY_LATER)

    @Test
    fun firstLaunch_setAsideFailed_doesNotCompleteFirstLaunch() = assertFirstLaunchCompletion(FirstLaunchSnapshotOutcome.SET_ASIDE_FAILED)

    @Test
    fun firstLaunch_noSnapshot_completesFirstLaunch() = assertFirstLaunchCompletion(FirstLaunchSnapshotOutcome.NO_SNAPSHOT)

    @Test
    fun firstLaunch_setAside_completesFirstLaunch() = assertFirstLaunchCompletion(FirstLaunchSnapshotOutcome.SET_ASIDE)

    @Test
    fun firstLaunch_restored_completesFirstLaunch() = assertFirstLaunchCompletion(FirstLaunchSnapshotOutcome.RESTORED)

    @Test
    fun firstLaunch_restored_showsSuccessMessage() {
        launchSplash(FirstLaunchSnapshotOutcome.RESTORED)

        composeTestRule.onNodeWithText("Data restored successfully!").assertExists()
        assertNavigatedToDashboard()
    }

    private companion object {
        const val FRAME_MILLIS = 100L
        const val SPLASH_DELAYS_MILLIS = 3_000L
    }
}
