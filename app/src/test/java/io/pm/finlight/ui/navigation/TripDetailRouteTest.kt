package io.pm.finlight.ui.navigation

import android.os.Build
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.pm.finlight.TestApplication
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionViewModel
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.ui.privacyTestDetails
import io.pm.finlight.ui.sampleTripWithStats
import io.pm.finlight.ui.setThemedContent
import io.pm.finlight.ui.viewmodel.TripDetailViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Regression tests for #553: opening a past trip navigates the real `trip_detail/{tripId}/{tagId}` route, which must
 * render without crashing and route category taps to the activity-scoped [TransactionViewModel].
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class TripDetailRouteTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val details: TransactionDetails = privacyTestDetails()
    private val transactionViewModel: TransactionViewModel = mockk(relaxed = true)

    @After
    fun tearDown() {
        ServiceLocator.reset()
    }

    /** Injects the trip and transaction ViewModels, then opens the trip route through the real settings graph. */
    private fun openTripRoute() {
        val tripViewModel =
            mockk<TripDetailViewModel>(relaxed = true) {
                every { tripDetails } returns MutableStateFlow(sampleTripWithStats(transactionCount = 1))
                every { transactions } returns MutableStateFlow(listOf(details))
            }
        ServiceLocator.setTripDetailViewModel(tripViewModel)
        ServiceLocator.setTransactionViewModel(transactionViewModel)
        composeTestRule.setThemedContent {
            val navController = rememberNavController()
            NavHost(navController = navController, startDestination = "trip_detail/1/10") {
                settingsNavGraph(navController)
            }
        }
        composeTestRule.waitForIdle()
    }

    @Test
    fun tripDetailRoute_opensTripWithHeaderAndTransactions() {
        openTripRoute()

        composeTestRule.onNodeWithText("Total Spent on this Trip").assertExists()
        composeTestRule.onNodeWithText("Transactions").assertExists()
        composeTestRule.onNodeWithTag("transaction_item_Dinner").assertExists()
    }

    @Test
    fun tripDetailRoute_categoryTap_requestsChangeOnActivityScopedTransactionViewModel() {
        openTripRoute()

        composeTestRule.onNodeWithText("Dining", useUnmergedTree = true).performClick()

        verify(exactly = 1) { transactionViewModel.requestCategoryChange(details) }
    }
}
