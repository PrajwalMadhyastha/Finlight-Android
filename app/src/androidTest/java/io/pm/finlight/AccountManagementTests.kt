package io.pm.finlight

import android.Manifest
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.UUID

/**
 * Instrumented UI tests for Phase 2: Account Management.
 * Covers the full CRUD lifecycle of an account and detail views.
 */
@RunWith(AndroidJUnit4::class)
class AccountManagementTests {
    private val composeTestRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val ruleChain: RuleChain =
        RuleChain
            .outerRule(DisableOnboardingRule())
            .around(DisableAppLockRule())
            .around(ClearDatabaseRule())
            .around(SeedDatabaseRule())
            .around(
                GrantPermissionRule.grant(
                    Manifest.permission.READ_SMS,
                    Manifest.permission.RECEIVE_SMS,
                    Manifest.permission.POST_NOTIFICATIONS,
                ),
            )
            .around(composeTestRule)

    /**
     * Navigates from Dashboard to the Accounts list screen.
     */
    private fun navigateToAccountList() {
        composeTestRule.waitUntil(timeoutMillis = 15000) {
            composeTestRule.onAllNodesWithTag("dashboard_lazy_column").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("dashboard_lazy_column")
            .performScrollToNode(hasText("Accounts"))
        composeTestRule.onNodeWithText("Accounts").performClick()

        // Wait for AccountListScreen to open and Dashboard exit transition to finish
        composeTestRule.waitUntil(timeoutMillis = 10000) {
            composeTestRule.onAllNodesWithContentDescription("Add").fetchSemanticsNodes().isNotEmpty() &&
                composeTestRule.onAllNodesWithText(TestDataSeeder.ACCOUNT_BANK_NAME).fetchSemanticsNodes().size == 1 &&
                composeTestRule.onAllNodesWithText(TestDataSeeder.ACCOUNT_WALLET_NAME).fetchSemanticsNodes().size == 1
        }
        composeTestRule.waitForIdle()
    }

    /**
     * Test adding a new account and verifying it appears in the list.
     */
    @Test
    fun test_addAccount_appearsInAccountList() {
        navigateToAccountList()

        val uniqueAccountName = "Savings Account ${UUID.randomUUID().toString().take(5)}"

        // Click Add FAB
        composeTestRule.onNodeWithContentDescription("Add").performClick()

        // Wait for AddEditAccountScreen to load
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithText("Add New Account").fetchSemanticsNodes().isNotEmpty()
        }

        // Fill Name
        composeTestRule.onNodeWithText("Account Name (e.g., Savings, Credit Card)").performTextInput(uniqueAccountName)

        // Fill Type
        composeTestRule.onNodeWithText("Account Type (e.g., Bank, Wallet)").performTextInput("Bank")

        // Click Save
        composeTestRule.onNodeWithText("Save").performClick()

        // Wait for return to AccountListScreen
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithContentDescription("Add").fetchSemanticsNodes().isNotEmpty()
        }

        // Verify new account appears in the list
        composeTestRule.onNodeWithText(uniqueAccountName).assertExists()
    }

    /**
     * Test editing an existing account's name and verifying the update.
     */
    @Test
    fun test_editAccount_updatesNameAndCreatesAlias() {
        navigateToAccountList()

        val updatedAccountName = "Updated Bank ${UUID.randomUUID().toString().take(5)}"

        // Click Edit Account button for the seeded "Test Bank" account
        composeTestRule.onNode(
            hasContentDescription("Edit Account") and hasAnyAncestor(hasText(TestDataSeeder.ACCOUNT_BANK_NAME)),
        ).performClick()

        // Wait for AddEditAccountScreen to load in edit mode
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithText("Edit Account").fetchSemanticsNodes().isNotEmpty()
        }

        // Clear existing name and enter the updated name
        val nameInput = composeTestRule.onNodeWithText("Account Name (e.g., Savings, Credit Card)")
        nameInput.performTextClearance()
        nameInput.performTextInput(updatedAccountName)

        // Click Update
        composeTestRule.onNodeWithText("Update").performClick()

        // Wait for return to AccountListScreen
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithContentDescription("Add").fetchSemanticsNodes().isNotEmpty()
        }

        // Verify updated account exists and original does not
        composeTestRule.onNodeWithText(updatedAccountName).assertExists()
        composeTestRule.onNodeWithText(TestDataSeeder.ACCOUNT_BANK_NAME).assertDoesNotExist()

        // Verify that an AccountAlias was created for the old name in the database
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val db = io.pm.finlight.data.db.AppDatabase.getInstance(context)
        kotlinx.coroutines.runBlocking {
            val alias = db.accountAliasDao().findByAlias(TestDataSeeder.ACCOUNT_BANK_NAME)
            assert(alias != null) { "AccountAlias should be created for the old name" }
            assert(alias?.aliasName == TestDataSeeder.ACCOUNT_BANK_NAME)
        }
    }

    /**
     * Test deleting an account and verifying it is removed from the list.
     */
    @Test
    fun test_deleteAccount_removesFromList() {
        navigateToAccountList()

        // Click Edit Account button for the seeded "Test Wallet" account
        composeTestRule.onNode(
            hasContentDescription("Edit Account") and hasAnyAncestor(hasText(TestDataSeeder.ACCOUNT_WALLET_NAME)),
        ).performClick()

        // Wait for AddEditAccountScreen to load
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithText("Edit Account").fetchSemanticsNodes().isNotEmpty()
        }

        // Click Delete Account
        composeTestRule.onNodeWithText("Delete Account").performClick()

        // Wait for confirmation dialog and click Delete
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithText("Confirm Deletion").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText("Delete").performClick()

        // Wait for return to AccountListScreen
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithContentDescription("Add").fetchSemanticsNodes().isNotEmpty()
        }

        // Verify account is removed from list
        composeTestRule.onNodeWithText(TestDataSeeder.ACCOUNT_WALLET_NAME).assertDoesNotExist()
    }

    /**
     * Test that the AccountDetailScreen header shows the correct transaction count badge
     * for an account. Resolves GitHub Issue #7.
     *
     * Test Bank has 4 seeded transactions: Grocery Run, Shirt Purchase, Salary, Bonus.
     */
    @Test
    fun test_accountDetail_showsTransactionCountBadge_forBankAccount() {
        navigateToAccountList()

        // Click on the "Test Bank" card item to open detail screen
        composeTestRule.onNode(
            hasClickAction() and hasText(TestDataSeeder.ACCOUNT_BANK_NAME),
        ).performClick()

        // Wait for AccountDetailScreen to load
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithText("Current Balance").fetchSemanticsNodes().isNotEmpty()
        }

        // Verify the transaction count badge is displayed with the correct count
        // Test Bank has 4 transactions: Grocery Run, Shirt Purchase, Salary, Bonus
        composeTestRule.onNodeWithText("4 Txns").assertIsDisplayed()
    }

    /**
     * Test that the AccountDetailScreen header shows the correct transaction count badge
     * for the Wallet account.
     *
     * Test Wallet has 3 seeded transactions: Coffee, Bus Fare, Taxi.
     */
    @Test
    fun test_accountDetail_showsTransactionCountBadge_forWalletAccount() {
        navigateToAccountList()

        // Click on the "Test Wallet" card item to open detail screen
        composeTestRule.onNode(
            hasClickAction() and hasText(TestDataSeeder.ACCOUNT_WALLET_NAME),
        ).performClick()

        // Wait for AccountDetailScreen to load
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithText("Current Balance").fetchSemanticsNodes().isNotEmpty()
        }

        // Verify the transaction count badge is displayed with the correct count
        // Test Wallet has 3 transactions: Coffee, Bus Fare, Taxi
        composeTestRule.onNodeWithText("3 Txns").assertIsDisplayed()
    }

    /**
     * Test that account detail view shows transactions seeded for that account.
     */
    @Test
    fun test_accountDetail_showsSeededTransactions() {
        navigateToAccountList()

        // Click on the "Test Bank" card item to open detail screen
        composeTestRule.onNode(
            hasClickAction() and hasText(TestDataSeeder.ACCOUNT_BANK_NAME),
        ).performClick()

        // Wait for AccountDetailScreen to load
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithText("Current Balance").fetchSemanticsNodes().isNotEmpty()
        }

        // Verify seeded transaction is visible (TXN_GROCERY_DESC: "Test Grocery Run")
        composeTestRule.onNodeWithText(TestDataSeeder.TXN_GROCERY_DESC).assertIsDisplayed()

        // Verify seeded salary income is visible (TXN_SALARY_DESC: "Test Salary")
        composeTestRule.onNodeWithText(TestDataSeeder.TXN_SALARY_DESC).assertIsDisplayed()
    }

    /**
     * Test that account detail view shows the correct calculated balance.
     */
    @Test
    fun test_accountDetail_showsCorrectBalance() {
        navigateToAccountList()

        // Click on the "Test Wallet" card item to open detail screen
        composeTestRule.onNode(
            hasClickAction() and hasText(TestDataSeeder.ACCOUNT_WALLET_NAME),
        ).performClick()

        // Wait for AccountDetailScreen to load
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithText("Current Balance").fetchSemanticsNodes().isNotEmpty()
        }

        // Wallet transactions: -150 (coffee), -50 (bus), -250 (taxi) = -450 total balance.
        val expectedBalance =
            java.text.NumberFormat.getCurrencyInstance(java.util.Locale.forLanguageTag("en-IN"))
                .apply { maximumFractionDigits = 0 }
                .format(-450.0)
        composeTestRule.onNodeWithText(expectedBalance).assertExists()
    }

    /**
     * Test adding an account with an existing name shows the duplicate match dialog.
     */
    @Test
    fun test_addAccount_withDuplicateName_showsMergeDialog() {
        navigateToAccountList()

        // Click Add FAB
        composeTestRule.onNodeWithContentDescription("Add").performClick()

        // Wait for AddEditAccountScreen to load
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithText("Add New Account").fetchSemanticsNodes().isNotEmpty()
        }

        // Fill Name with an existing seeded account name
        val nameInput = composeTestRule.onNodeWithText("Account Name (e.g., Savings, Credit Card)")
        nameInput.performTextClearance()
        nameInput.performTextInput(TestDataSeeder.ACCOUNT_BANK_NAME)

        val typeInput = composeTestRule.onNodeWithText("Account Type (e.g., Bank, Wallet)")
        typeInput.performTextClearance()
        typeInput.performTextInput("Bank")

        // Click Save
        composeTestRule.onNodeWithText("Save").performClick()

        // Wait for duplicate dialog to appear
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            try {
                composeTestRule.onNodeWithText("Account Already Exists", useUnmergedTree = true).assertIsDisplayed()
                true
            } catch (e: AssertionError) {
                false
            }
        }

        // Verify the dialog elements
        composeTestRule.onNodeWithText("Choose another name", useUnmergedTree = true).assertIsDisplayed()

        // Dismiss the dialog
        composeTestRule.onNodeWithText("Choose another name", useUnmergedTree = true).performClick()

        // Dialog goes away, we are still on the Add New Account screen
        composeTestRule.onNodeWithText("Account Already Exists", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onAllNodesWithText("Add New Account").onFirst().assertExists()
    }

    /**
     * Test adding, editing, and displaying a credit card account with limit and billing day,
     * verifying utilization info on list and detail screens, action buttons accessible on edit,
     * and limit displayed on the dashboard accounts carousel.
     */
    @Test
    fun test_addCreditCard_displaysLimitAndUtilization() {
        navigateToAccountList()

        val cardName = "HDFC Diners ${UUID.randomUUID().toString().take(4)}"

        // Click Add FAB
        composeTestRule.onNodeWithContentDescription("Add").performClick()

        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithText("Add New Account").fetchSemanticsNodes().isNotEmpty()
        }

        // Fill Name
        composeTestRule.onNodeWithText("Account Name (e.g., Savings, Credit Card)").performTextInput(cardName)

        // Fill Type with "Credit Card"
        composeTestRule.onNodeWithText("Account Type (e.g., Bank, Wallet)").performTextInput("Credit Card")

        // Wait for credit card specific fields to appear
        composeTestRule.waitUntil(timeoutMillis = 5000) {
            composeTestRule.onAllNodesWithText("Credit Limit (e.g., 100000)").fetchSemanticsNodes().isNotEmpty()
        }

        composeTestRule.onNodeWithText("Credit Limit (e.g., 100000)").performTextInput("150000")
        composeTestRule.onNodeWithText("Billing Day of Month (1 - 31)").performTextInput("24")

        // Click Save
        composeTestRule.onNodeWithText("Save").performClick()

        // Wait for return to AccountListScreen
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithContentDescription("Add").fetchSemanticsNodes().isNotEmpty()
        }

        // Verify credit card account is in the list with utilization info
        composeTestRule.onNodeWithText(cardName).assertExists()
        composeTestRule.onNodeWithText("Unbilled:", substring = true).assertExists()
        composeTestRule.onNodeWithText("0.0% used", substring = true).assertExists()

        // Navigate to detail
        composeTestRule.onNodeWithText(cardName).performClick()

        // Verify AccountDetailScreen displays Credit Card metrics
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithText("Total Unbilled").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText("Personal Spend:", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Credit Utilization").assertIsDisplayed()
        composeTestRule.onNodeWithText("Limit:", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Available:", substring = true).assertIsDisplayed()

        // Go back to AccountListScreen
        composeTestRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithContentDescription("Add").fetchSemanticsNodes().isNotEmpty()
        }

        // Click Edit Account for this credit card to verify update flow and buttons
        composeTestRule.onNode(
            hasContentDescription("Edit Account") and hasAnyAncestor(hasText(cardName)),
        ).performClick()

        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithText("Edit Account").fetchSemanticsNodes().isNotEmpty()
        }

        // Verify Update and Cancel buttons are displayed and not squeezed
        composeTestRule.onNodeWithText("Cancel").assertIsDisplayed()
        composeTestRule.onNodeWithText("Update").assertIsDisplayed()

        // Update credit limit to 200000
        val limitField = composeTestRule.onNodeWithText("Credit Limit (e.g., 100000)")
        limitField.performTextClearance()
        limitField.performTextInput("200000")

        // Click Update
        composeTestRule.onNodeWithText("Update").performClick()

        // Wait for return to AccountListScreen
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithContentDescription("Add").fetchSemanticsNodes().isNotEmpty()
        }

        // Go back to Dashboard
        composeTestRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithTag("dashboard_lazy_column").fetchSemanticsNodes().isNotEmpty()
        }

        // Verify dashboard Accounts Carousel displays the card, limit, and utilization metrics
        composeTestRule.onNodeWithTag("dashboard_lazy_column")
            .performScrollToNode(hasText("Accounts"))
        composeTestRule.onNodeWithText(cardName).assertExists()
        composeTestRule.onNodeWithText("Limit: ₹2,00,000").assertExists()
        composeTestRule.onNodeWithText("0%").assertExists()
        composeTestRule.onNodeWithText("unbilled", substring = true).assertExists()
    }

    /**
     * Test custom account ordering from AccountListScreen and Dashboard AccountsCarouselCard,
     * verifying persisted order reflects on both screens.
     */
    @Test
    fun test_reorderAccounts_persistsAcrossAccountListAndDashboardCarousel() {
        navigateToAccountList()

        // Default seeded order is alphabetical: Test Bank (1), Test Wallet (2)
        val initialBankY = composeTestRule.onNodeWithText(TestDataSeeder.ACCOUNT_BANK_NAME).fetchSemanticsNode().boundsInRoot.top
        val initialWalletY = composeTestRule.onNodeWithText(TestDataSeeder.ACCOUNT_WALLET_NAME).fetchSemanticsNode().boundsInRoot.top
        assert(initialBankY < initialWalletY) { "Expected Test Bank above Test Wallet initially" }

        // Enter Reorder Mode from AccountListScreen top bar
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Reorder Accounts").performClick()
        composeTestRule.waitUntil(timeoutMillis = 10000) {
            composeTestRule.onAllNodesWithText("Reorder Accounts").fetchSemanticsNodes().isNotEmpty()
        }

        // Move Test Wallet up above Test Bank and tap Done
        composeTestRule.onNodeWithContentDescription("Move ${TestDataSeeder.ACCOUNT_WALLET_NAME} up").performClick()
        composeTestRule.onNodeWithText("Done").performClick()

        composeTestRule.waitUntil(timeoutMillis = 10000) {
            composeTestRule.onAllNodesWithContentDescription("Add").fetchSemanticsNodes().isNotEmpty()
        }

        val updatedWalletY = composeTestRule.onNodeWithText(TestDataSeeder.ACCOUNT_WALLET_NAME).fetchSemanticsNode().boundsInRoot.top
        val updatedBankY = composeTestRule.onNodeWithText(TestDataSeeder.ACCOUNT_BANK_NAME).fetchSemanticsNode().boundsInRoot.top
        assert(updatedWalletY < updatedBankY) { "Expected Test Wallet above Test Bank after reorder save" }

        // Navigate back to Dashboard and verify AccountsCarouselCard reflects the new order
        composeTestRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        composeTestRule.waitUntil(timeoutMillis = 8000) {
            composeTestRule.onAllNodesWithTag("dashboard_lazy_column").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("dashboard_lazy_column").performScrollToNode(hasText("Accounts"))

        val carouselWalletX = composeTestRule.onNodeWithText(TestDataSeeder.ACCOUNT_WALLET_NAME).fetchSemanticsNode().boundsInRoot.left
        val carouselBankX = composeTestRule.onNodeWithText(TestDataSeeder.ACCOUNT_BANK_NAME).fetchSemanticsNode().boundsInRoot.left
        assert(carouselWalletX < carouselBankX) { "Expected Test Wallet before Test Bank in Dashboard carousel" }

        // Tapping Reorder Accounts icon on AccountsCarouselCard opens AccountListScreen directly in Reorder Mode
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Reorder Accounts").performClick()
        composeTestRule.waitUntil(timeoutMillis = 10000) {
            composeTestRule.onAllNodesWithText("Reorder Accounts").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription("Cancel Reorder").performClick()
        composeTestRule.waitUntil(timeoutMillis = 10000) {
            composeTestRule.onAllNodesWithContentDescription("Add").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
