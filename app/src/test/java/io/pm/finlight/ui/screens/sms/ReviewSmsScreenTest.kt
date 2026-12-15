package io.pm.finlight.ui.screens.sms

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.pm.finlight.PotentialTransaction
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.MASKED_CURRENCY
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.setThemedContent
import io.pm.finlight.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class ReviewSmsScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val navController = mockk<NavController>(relaxed = true)
    private val settingsViewModel = mockk<SettingsViewModel>(relaxed = true)

    private val pt =
        PotentialTransaction(
            sourceSmsId = 555L,
            smsSender = "VM-AMZN",
            amount = 1299.0,
            transactionType = "expense",
            merchantName = "Amazon India",
            originalMessage = "Spent Rs.1299 on Amazon",
        )

    private fun renderScreen(isPrivacyModeEnabled: Boolean = false) {
        every { navController.currentBackStackEntry } returns null
        every { settingsViewModel.potentialTransactions } returns MutableStateFlow(listOf(pt))
        every { settingsViewModel.isScanning } returns MutableStateFlow(false)

        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            ReviewSmsScreen(navController = navController, viewModel = settingsViewModel)
        }
    }

    @Test
    fun reviewSmsScreen_displaysTransactionsAndHandlesDismiss() {
        renderScreen()

        composeTestRule.onNodeWithText("1 potential transactions found.").assertIsDisplayed()
        composeTestRule.onNodeWithText("Amazon India").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹1,299.00").assertIsDisplayed()
        composeTestRule.onNodeWithText("Original Message: Spent Rs.1299 on Amazon").assertIsDisplayed()
        composeTestRule.onNodeWithText("Dismiss").assertIsDisplayed().performClick()

        verify { settingsViewModel.dismissPotentialTransaction(pt) }
    }

    @Test
    fun reviewSmsScreen_privacyModeEnabled_masksAmount() {
        renderScreen(isPrivacyModeEnabled = true)

        composeTestRule.onNodeWithText("Amazon India").assertIsDisplayed()
        composeTestRule.assertTextsAbsent("1,299.00", "1299")
        composeTestRule.onNodeWithText("Original Message: Spent Rs.**** on Amazon").assertIsDisplayed()
        composeTestRule.onNodeWithText(MASKED_CURRENCY).assertIsDisplayed()
    }
}
