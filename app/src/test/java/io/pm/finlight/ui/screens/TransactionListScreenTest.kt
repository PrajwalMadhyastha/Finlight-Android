package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.pm.finlight.TestApplication
import io.pm.finlight.TransactionViewModel
import io.pm.finlight.ui.stubTransactionScreenFlows
import io.pm.finlight.ui.viewmodel.delegate.LINKED_REIMBURSEMENT_CHILD_MERGE_MESSAGE
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class TransactionListScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Before
    fun setUp() {
        ShadowToast.reset()
    }

    @Test
    fun refusedMerge_showsUiEventAsToast() {
        val vm = mockk<TransactionViewModel>(relaxed = true)
        val navController = mockk<NavController>(relaxed = true)
        stubTransactionScreenFlows(vm)
        every { vm.showReviewMergeSheet } returns MutableStateFlow(true)
        every { vm.uiEvent } returns flowOf(LINKED_REIMBURSEMENT_CHILD_MERGE_MESSAGE)

        composeTestRule.setContent {
            TransactionListScreen(navController = navController, viewModel = vm)
        }
        composeTestRule.waitForIdle()

        assertEquals(LINKED_REIMBURSEMENT_CHILD_MERGE_MESSAGE, ShadowToast.getTextOfLatestToast())
    }
}
