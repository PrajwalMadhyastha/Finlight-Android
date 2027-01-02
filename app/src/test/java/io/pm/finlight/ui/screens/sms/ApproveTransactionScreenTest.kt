package io.pm.finlight.ui.screens.sms

import android.os.Build
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import io.pm.finlight.Category
import io.pm.finlight.PotentialTransaction
import io.pm.finlight.TestApplication
import io.pm.finlight.TransactionViewModel
import io.pm.finlight.TravelModeSettings
import io.pm.finlight.TripType
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.setThemedContent
import io.pm.finlight.ui.stubApproveTransactionFlows
import io.pm.finlight.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class ApproveTransactionScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val navController = mockk<NavController>(relaxed = true)
    private val transactionViewModel = mockk<TransactionViewModel>(relaxed = true)
    private val settingsViewModel = mockk<SettingsViewModel>(relaxed = true)

    private fun renderScreen(
        isPrivacyModeEnabled: Boolean = false,
        travelModeSettings: TravelModeSettings? = null,
        amount: Double = 450.0,
        isForeign: Boolean = travelModeSettings != null,
        resolvedTravel: TravelModeSettings? = travelModeSettings,
        learnedCategoryId: Int? = null,
        uiEvent: Flow<String> = emptyFlow(),
    ) {
        val pt =
            PotentialTransaction(
                sourceSmsId = 888L,
                smsSender = "AD-SWIGGY",
                amount = amount,
                transactionType = "expense",
                merchantName = "Swiggy Delivery",
                originalMessage = "Spent Rs.450 at Swiggy",
                categoryId = learnedCategoryId,
                isForeignCurrency = isForeign,
            )
        val fakeCategories = listOf(Category(id = 1, name = "Food & Dining", iconKey = "food", colorKey = "orange"))

        stubApproveTransactionFlows(
            transactionViewModel,
            fakeCategories,
            travelModeSettings,
            resolvedTravel = resolvedTravel,
            uiEvent = uiEvent,
        )

        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            ApproveTransactionScreen(
                navController = navController,
                transactionViewModel = transactionViewModel,
                settingsViewModel = settingsViewModel,
                potentialTxn = pt,
            )
        }
    }

    private fun usdTrip(conversionRate: Float = 83.5f) =
        TravelModeSettings(
            isEnabled = true,
            tripName = "NYC",
            tripType = TripType.INTERNATIONAL,
            startDate = 0L,
            endDate = Long.MAX_VALUE,
            currencyCode = "USD",
            conversionRate = conversionRate,
        )

    @Test
    fun approveTransactionScreen_displaysDetailsAndCategories() {
        renderScreen()

        composeTestRule.onNodeWithText("Approve Transaction").assertExists()
        composeTestRule.onNodeWithText("Swiggy Delivery").assertExists()
        composeTestRule.onNodeWithText("Select category").assertExists()
        composeTestRule.onNodeWithText("₹450.00").assertExists()
    }

    @Test
    fun approveTransactionScreen_privacyModeEnabled_masksAmount() {
        renderScreen(isPrivacyModeEnabled = true)

        composeTestRule.onNodeWithText("Swiggy Delivery").assertExists()
        composeTestRule.assertTextsAbsent("450.00")
        composeTestRule.onNodeWithText("₹****").assertExists()
    }

    @Test
    fun approveTransactionScreen_foreignCurrency_rendersOriginalAndConvertedAmounts() {
        renderScreen(travelModeSettings = usdTrip())

        composeTestRule.onNodeWithText("$450.00").assertExists()
        composeTestRule.onNodeWithText("≈ ₹37,575").assertExists()
    }

    @Test
    fun approveTransactionScreen_foreignCurrencyWithPrivacyMode_masksOriginalAndConvertedAmounts() {
        renderScreen(isPrivacyModeEnabled = true, travelModeSettings = usdTrip())

        composeTestRule.assertTextsAbsent("450.00", "37,575")
        composeTestRule.onNodeWithText("$****").assertExists()
        composeTestRule.onNodeWithText("≈ ₹****").assertExists()
    }

    @Test
    fun approveTransactionScreen_foreignAfterTripEnded_showsCoveringTripCurrencyAndConversion() {
        renderScreen(amount = 50.0, isForeign = true, resolvedTravel = usdTrip(conversionRate = 80f))

        composeTestRule.onNodeWithText("$50.00").assertExists()
        composeTestRule.onNodeWithText("≈ ₹4,000").assertExists()
    }

    @Test
    fun approveTransactionScreen_refusedSave_hasNoApprovalSideEffects() {
        coEvery { transactionViewModel.approveSmsTransaction(any(), any(), any(), any(), any(), any()) } returns false
        renderScreen(amount = 50.0, isForeign = true, resolvedTravel = null, learnedCategoryId = 1)

        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Save Transaction"))
        composeTestRule.onNodeWithText("Save Transaction").assertIsEnabled().performClick()
        composeTestRule.waitForIdle()

        coVerify(exactly = 1) { transactionViewModel.approveSmsTransaction(any(), any(), any(), any(), any(), true) }
        verify(exactly = 0) { navController.popBackStack() }
        verify(exactly = 0) { settingsViewModel.onTransactionApproved(any()) }
        verify(exactly = 0) { settingsViewModel.saveMerchantRenameRule(any(), any()) }
        coVerify(exactly = 0) { settingsViewModel.applyLearningAndAutoImport(any()) }
    }

    @Test
    fun approveTransactionScreen_uiEventMessage_isShownAsToast() {
        val message = "Not saved: no international trip covers this transaction's date."
        renderScreen(amount = 50.0, isForeign = true, resolvedTravel = null, uiEvent = flowOf(message))
        composeTestRule.waitForIdle()

        assertEquals(message, ShadowToast.getTextOfLatestToast())
    }
}
