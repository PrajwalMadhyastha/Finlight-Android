package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import io.pm.finlight.TestApplication
import io.pm.finlight.TransactionViewModel
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.ui.auth.runOnUiAndWait
import io.pm.finlight.ui.navigation.standardEnterTransition
import io.pm.finlight.ui.navigation.standardExitTransition
import io.pm.finlight.ui.navigation.standardPopEnterTransition
import io.pm.finlight.ui.navigation.standardPopExitTransition
import io.pm.finlight.ui.privacyTestDetails
import io.pm.finlight.ui.stubTransactionScreenFlows
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Issue #552: two transaction_detail entries share one activity-scoped TransactionViewModel, so the leaving
 * entry's delayed exit must not clear the tags and SMS the entering entry has already loaded.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class TransactionDetailNavigationStateTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val vm = mockk<TransactionViewModel>(relaxed = true)
    private lateinit var navController: NavHostController
    private val ownerKeys = mutableMapOf<Int, MutableList<Any>>()

    @Before
    fun setUp() {
        stubTransactionScreenFlows(vm, details = privacyTestDetails())
        for (id in listOf(1, 2)) {
            val keys = ownerKeys.getOrPut(id) { mutableListOf() }
            every { vm.loadTransactionForDetailScreen(id, capture(keys)) } just runs
        }
        ServiceLocator.setSettingsViewModel(mockk(relaxed = true))
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                val controller = rememberNavController()
                SideEffect { navController = controller }
                NavHost(navController = controller, startDestination = "list") {
                    composable("list") {}
                    composable(
                        route = "transaction_detail/{transactionId}",
                        arguments = listOf(navArgument("transactionId") { type = NavType.IntType }),
                        enterTransition = standardEnterTransition,
                        exitTransition = standardExitTransition,
                        popEnterTransition = standardPopEnterTransition,
                        popExitTransition = standardPopExitTransition,
                    ) { entry ->
                        TransactionDetailScreen(controller, entry.arguments!!.getInt("transactionId"), vm, mockk(relaxed = true))
                    }
                }
            }
        }
        composeTestRule.waitForIdle()
    }

    @After
    fun tearDown() {
        ServiceLocator.reset()
    }

    private fun openDetail(id: Int) = composeTestRule.runOnUiAndWait { navController.navigate("transaction_detail/$id") }

    private fun goBack() = composeTestRule.runOnUiAndWait { navController.popBackStack() }

    private fun keysOf(id: Int): List<Any> = ownerKeys.getValue(id)

    private fun verifyTagAndSmsNeverClearedDirectly() {
        verify(exactly = 0) { vm.clearSelectedTags() }
        verify(exactly = 0) { vm.clearOriginalSms() }
    }

    @Test
    fun detailToDetail_leavingScreenDoesNotClearEnteringScreenState() {
        openDetail(1)
        openDetail(2)

        verifyTagAndSmsNeverClearedDirectly()
        verify(exactly = 1) { vm.clearDetailScreenState(keysOf(1).single()) }
        verify(exactly = 0) { vm.clearDetailScreenState(keysOf(2).single()) }
    }

    @Test
    fun backFromDetailToDetail_leavingScreenDoesNotClearReturningScreenState() {
        openDetail(1)
        openDetail(2)
        goBack()

        assertEquals(2, keysOf(1).size)
        assertNotSame(keysOf(1).first(), keysOf(1).last())
        verifyTagAndSmsNeverClearedDirectly()
        verify(exactly = 1) { vm.clearDetailScreenState(keysOf(2).single()) }
        verify(exactly = 0) { vm.clearDetailScreenState(keysOf(1).last()) }
    }

    @Test
    fun detailToNonDetail_clearsWithItsOwnKey() {
        openDetail(1)
        goBack()

        verify(exactly = 1) { vm.clearDetailScreenState(keysOf(1).single()) }
    }
}
