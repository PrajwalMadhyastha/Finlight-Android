package io.pm.finlight.ui.screens

import android.net.Uri
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.pm.finlight.ParseResult
import io.pm.finlight.PotentialTransaction
import io.pm.finlight.SmsDebugResult
import io.pm.finlight.SmsDebugViewModel
import io.pm.finlight.SmsMessage
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.setThemedContent
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class SmsDebugScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val navController: NavController = mockk(relaxed = true)
    private val viewModel: SmsDebugViewModel = mockk(relaxed = true)

    private fun potentialTransaction(
        amount: Double = 100.0,
        body: String = "Test Message",
    ) = PotentialTransaction(
        sourceSmsId = 1L,
        smsSender = "Sender",
        amount = amount,
        transactionType = "expense",
        merchantName = "Test Merchant",
        originalMessage = body,
    )

    private fun debugResult(
        parseResult: ParseResult,
        body: String = "Test Message",
    ) = SmsDebugResult(
        smsMessage = SmsMessage(1L, "Sender", body, 1L),
        parseResult = parseResult,
    )

    private fun renderItem(
        result: SmsDebugResult,
        isPrivacyModeEnabled: Boolean = false,
    ) {
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            SmsDebugItem(result = result, navController = navController, viewModel = viewModel)
        }
    }

    @Test
    fun `force save button is displayed on success and clicking it saves transaction`() {
        val potentialTxn = potentialTransaction()
        renderItem(debugResult(ParseResult.Success(potentialTxn)))

        composeTestRule.onNodeWithText("Force Save Transaction").assertIsDisplayed()
        composeTestRule.onNodeWithText("Force Save Transaction").performClick()

        verify(exactly = 1) { viewModel.forceSaveTransaction(potentialTxn, any()) }
    }

    @Test
    fun `force save button is not displayed on failure`() {
        renderItem(debugResult(ParseResult.NotParsed("Failed")))

        composeTestRule.onNodeWithText("Force Save Transaction").assertDoesNotExist()
    }

    @Test
    fun smsDebugItem_privacyModeEnabled_masksSmsBodyAndParsedAmount() {
        val txn = potentialTransaction(amount = 1500.75, body = SENSITIVE_BODY)
        renderItem(debugResult(ParseResult.Success(txn), SENSITIVE_BODY), isPrivacyModeEnabled = true)

        composeTestRule.assertTextsAbsent("1,500.75", "1500.75", "1234")
        composeTestRule.onNodeWithText("Rs **** debited from A/C XX****").assertIsDisplayed()
        composeTestRule.onNodeWithText("Result: Test Merchant (****)").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Result: Test Merchant (hidden balance)").assertIsDisplayed()
    }

    @Test
    fun smsDebugItem_privacyModeEnabled_masksBodyOfUnparsedMessage() {
        renderItem(debugResult(ParseResult.NotParsed("No match"), SENSITIVE_BODY), isPrivacyModeEnabled = true)

        composeTestRule.assertTextsAbsent("1,500.75", "1234")
        composeTestRule.onNodeWithText("Rs **** debited from A/C XX****").assertIsDisplayed()
    }

    @Test
    fun smsDebugItem_privacyModeEnabled_forceSaveReceivesUnmaskedTransaction() {
        val txn = potentialTransaction(amount = 1500.75, body = SENSITIVE_BODY)
        renderItem(debugResult(ParseResult.Success(txn), SENSITIVE_BODY), isPrivacyModeEnabled = true)

        composeTestRule.onNodeWithText("Force Save Transaction").performClick()

        verify(exactly = 1) { viewModel.forceSaveTransaction(txn, any()) }
    }

    @Test
    fun smsDebugItem_privacyModeEnabled_createRuleReceivesUnmaskedBody() {
        val route = slot<String>()
        renderItem(debugResult(ParseResult.NotParsed("No match"), SENSITIVE_BODY), isPrivacyModeEnabled = true)

        composeTestRule.onNodeWithText("Create Rule For This Message").performClick()

        verify(exactly = 1) { navController.navigate(capture(route)) }
        assertTrue(Uri.decode(route.captured).contains(SENSITIVE_BODY))
    }

    @Test
    fun smsDebugItem_privacyModeDisabled_showsBodyAndAmountUnchanged() {
        val txn = potentialTransaction(amount = 100.0, body = SENSITIVE_BODY)
        renderItem(debugResult(ParseResult.Success(txn), SENSITIVE_BODY))

        composeTestRule.onNodeWithText(SENSITIVE_BODY).assertIsDisplayed()
        composeTestRule.onNodeWithText("Result: Test Merchant (100.0)").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Result: Test Merchant (hidden balance)").assertDoesNotExist()
    }

    private companion object {
        const val SENSITIVE_BODY = "Rs 1,500.75 debited from A/C XX1234"
    }
}
