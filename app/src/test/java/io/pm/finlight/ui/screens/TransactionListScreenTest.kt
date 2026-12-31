package io.pm.finlight.ui.screens

import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.pm.finlight.TestApplication
import io.pm.finlight.TransactionViewModel
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.ui.privacyTestDetails
import io.pm.finlight.ui.privacyTestTransaction
import io.pm.finlight.ui.stubTransactionScreenFlows
import io.pm.finlight.ui.viewmodel.SettingsViewModel
import io.pm.finlight.ui.viewmodel.delegate.LINKED_REIMBURSEMENT_ANCHOR_MERGE_MESSAGE
import io.pm.finlight.ui.viewmodel.delegate.LINKED_REIMBURSEMENT_CHILD_MERGE_MESSAGE
import io.pm.finlight.ui.viewmodel.delegate.REIMBURSED_CHILD_MERGE_MESSAGE
import io.pm.finlight.ui.viewmodel.delegate.REIMBURSED_NET_INCOME_MERGE_MESSAGE
import io.pm.finlight.ui.viewmodel.delegate.SPLIT_OR_PENDING_MERGE_MESSAGE
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.After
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

    private lateinit var vm: TransactionViewModel
    private lateinit var navController: NavController
    private lateinit var events: Channel<String>
    private var onList by mutableStateOf(true)

    @Before
    fun setUp() {
        ShadowToast.reset()
        vm = mockk(relaxed = true)
        navController =
            mockk(relaxed = true) {
                every { currentBackStackEntry } returns null
            }
        events = Channel(Channel.UNLIMITED)
        stubTransactionScreenFlows(
            vm,
            details = privacyTestDetails(privacyTestTransaction(description = "Dinner")),
        )
        every { vm.showReviewMergeSheet } returns MutableStateFlow(true)
        every { vm.uiEvent } returns events.receiveAsFlow()
        ServiceLocator.setSettingsViewModel(mockk<SettingsViewModel>(relaxed = true))
        onList = true
    }

    @After
    fun tearDown() {
        events.close()
        ServiceLocator.reset()
    }

    private fun setRoutedContent(startOnList: Boolean = true) {
        onList = startOnList
        composeTestRule.setContent {
            if (onList) {
                TransactionListScreen(navController = navController, viewModel = vm)
            } else {
                TransactionDetailScreen(
                    navController = navController,
                    transactionId = 1,
                    viewModel = vm,
                    accountViewModel = mockk(relaxed = true),
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    private fun assertToastShownWithSheetOpen(message: String) {
        ShadowToast.reset()
        events.trySend(message)
        composeTestRule.waitForIdle()
        assertEquals(1, ShadowToast.shownToastCount())
        assertEquals(message, ShadowToast.getTextOfLatestToast())
        composeTestRule.onNodeWithText("Confirm Merge").assertIsDisplayed()
    }

    @Test
    fun mergeMessageShownOnList_andNotReplayedOnDetail() {
        setRoutedContent(startOnList = true)

        assertToastShownWithSheetOpen(REIMBURSED_CHILD_MERGE_MESSAGE)

        ShadowToast.reset()
        composeTestRule.runOnIdle { onList = false }
        composeTestRule.waitForIdle()

        assertEquals(0, ShadowToast.shownToastCount())
    }

    @Test
    fun everySheetOutcomeMessageShownOnListWhileSheetOpen() {
        setRoutedContent(startOnList = true)

        val messages =
            listOf(
                REIMBURSED_NET_INCOME_MERGE_MESSAGE,
                REIMBURSED_CHILD_MERGE_MESSAGE,
                LINKED_REIMBURSEMENT_CHILD_MERGE_MESSAGE,
                LINKED_REIMBURSEMENT_ANCHOR_MERGE_MESSAGE,
                SPLIT_OR_PENDING_MERGE_MESSAGE,
                "Successfully merged 2 transactions.",
                "Failed to merge transactions.",
                "Invalid merge configuration.",
            )
        messages.forEach { message ->
            assertToastShownWithSheetOpen(message)
        }
    }

    @Test
    fun confirmMergeTapCallsViewModel() {
        every { vm.anchorTransactionId } returns MutableStateFlow(1)
        setRoutedContent(startOnList = true)

        composeTestRule.onNodeWithText("Confirm Merge").performClick()
        composeTestRule.waitForIdle()

        verify(exactly = 1) { vm.confirmManualMerge() }
    }

    @Test
    fun detailRaisedMessageStillShownOnDetail() {
        setRoutedContent(startOnList = false)

        events.trySend("Failed to unmerge transactions.")
        composeTestRule.waitForIdle()

        assertEquals(1, ShadowToast.shownToastCount())
        assertEquals("Failed to unmerge transactions.", ShadowToast.getTextOfLatestToast())
    }
}
