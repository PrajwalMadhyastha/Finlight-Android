package io.pm.finlight.ui.screens

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.navigation.NavController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.CanonicalNudgeSheetState
import io.pm.finlight.CanonicalVariant
import io.pm.finlight.RetroUpdateSheetState
import io.pm.finlight.SmsMessage
import io.pm.finlight.SplitTransaction
import io.pm.finlight.SplitTransactionDetails
import io.pm.finlight.TestApplication
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionType
import io.pm.finlight.TransactionViewModel
import io.pm.finlight.data.model.MergedTransactionItem
import io.pm.finlight.ui.screens.transactiondetail.AccountCard
import io.pm.finlight.ui.screens.transactiondetail.CANONICAL_NUDGE_TOP_GAP
import io.pm.finlight.ui.screens.transactiondetail.CanonicalNudgeSheetContent
import io.pm.finlight.ui.screens.transactiondetail.canonicalNudgeMaxContentHeight
import io.pm.finlight.ui.screens.transactiondetail.CurrencyConversionInfoCard
import io.pm.finlight.ui.screens.transactiondetail.EditTextFieldSheet
import io.pm.finlight.ui.screens.transactiondetail.MultiAccountBreakdownCard
import io.pm.finlight.ui.screens.transactiondetail.NotesRow
import io.pm.finlight.ui.screens.transactiondetail.OriginalSmsCard
import io.pm.finlight.ui.screens.transactiondetail.RetrospectiveUpdateSheetContent
import io.pm.finlight.ui.screens.transactiondetail.ReviewBannerCard
import io.pm.finlight.ui.screens.transactiondetail.SplitSummaryCard
import io.pm.finlight.ui.screens.transactiondetail.TransactionActionsCard
import io.pm.finlight.ui.screens.transactiondetail.TransactionPropertiesCard
import io.pm.finlight.ui.screens.transactiondetail.navigateToRuleCreation
import io.pm.finlight.ui.MASKED_CURRENCY
import io.pm.finlight.ui.assertTextCount
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.renderSpotlightHeader
import io.pm.finlight.ui.setThemedContent
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.text.NumberFormat
import java.util.Locale

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class TransactionDetailScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun createSampleTransaction(
        id: Int = 101,
        amount: Double = 1450.50,
        desc: String = "Starbucks Coffee",
        type: TransactionType = TransactionType.EXPENSE,
        isSplit: Boolean = false,
        source: String = "SMS",
    ) = Transaction(
        id = id,
        amount = amount,
        description = desc,
        date = 1700000000000L,
        transactionType = type,
        isSplit = isSplit,
        source = source,
        sourceSmsId = 999L,
        categoryId = 1,
        accountId = 10,
        notes = "Coffee with friends",
    )

    private fun createSampleDetails(
        txn: Transaction = createSampleTransaction(),
        accountName: String = "HDFC Bank",
        categoryName: String = "Dining",
    ) = TransactionDetails(
        transaction = txn,
        images = emptyList(),
        accountName = accountName,
        categoryName = categoryName,
        categoryIconKey = "restaurant",
        categoryColorKey = "orange_light",
        tagNames = "food, coffee",
    )

    private fun mergedEntry(
        accountId: Int,
        accountName: String,
        amount: Double,
        isAnchor: Boolean,
    ) = MergedTransactionItem(
        accountId = accountId,
        accountName = accountName,
        amount = amount,
        transactionType = TransactionType.EXPENSE,
        isAnchor = isAnchor,
        description = "Merged Txn $accountId",
        date = 1700000000000L,
    )

    private fun sampleMergedEntries() =
        listOf(
            mergedEntry(accountId = 10, accountName = "ICICI Bank", amount = 1200.0, isAnchor = true),
            mergedEntry(accountId = 20, accountName = "Axis Bank", amount = 800.0, isAnchor = false),
        )

    private fun sampleRepayments() =
        listOf(
            createSampleDetails(
                txn = createSampleTransaction(id = 3, amount = 500.0, type = TransactionType.INCOME),
                accountName = "SBI Bank",
            ),
        )

    private fun splitDetails(
        id: Int,
        amount: Double,
        categoryName: String,
    ) = SplitTransactionDetails(
        splitTransaction =
            SplitTransaction(
                id = id,
                parentTransactionId = 101,
                categoryId = id,
                amount = amount,
                notes = null,
            ),
        categoryName = categoryName,
        categoryIconKey = "category",
        categoryColorKey = "green",
    )

    private fun sampleSplits() =
        listOf(
            splitDetails(id = 1, amount = 600.0, categoryName = "Groceries"),
            splitDetails(id = 2, amount = 850.50, categoryName = "Entertainment"),
        )

    private fun conversionTransaction(originalAmount: Double = 100.0) =
        createSampleTransaction(amount = 8300.0).copy(
            originalAmount = originalAmount,
            currencyCode = "USD",
            conversionRate = 83.0,
        )

    private fun renderRetroSheet(
        isPrivacyModeEnabled: Boolean = false,
        onToggleSelection: (Int) -> Unit = {},
        onToggleSelectAll: () -> Unit = {},
        onToggleUpdateFuture: () -> Unit = {},
        onConfirm: () -> Unit = {},
        onDismiss: () -> Unit = {},
    ) {
        val state =
            RetroUpdateSheetState(
                originalDescription = "UBER*INDIA",
                newDescription = "Uber Ride",
                similarTransactions =
                    listOf(
                        createSampleTransaction(id = 201, desc = "Uber Trip 1", amount = 350.0),
                        createSampleTransaction(id = 202, desc = "Uber Trip 2", amount = 420.0),
                    ),
                selectedIds = setOf(201),
                updateFutureTransactions = true,
                isLoading = false,
            )
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            Box(modifier = Modifier.size(400.dp, 800.dp)) {
                RetrospectiveUpdateSheetContent(
                    state = state,
                    onToggleSelection = onToggleSelection,
                    onToggleSelectAll = onToggleSelectAll,
                    onToggleUpdateFuture = onToggleUpdateFuture,
                    onConfirm = onConfirm,
                    onDismiss = onDismiss,
                )
            }
        }
    }

    @Test
    fun spotlightHeader_privacyModeEnabled_masksAmountAndKeepsClickTarget() {
        var amountClicked = false
        composeTestRule.renderSpotlightHeader(
            details = createSampleDetails(),
            isPrivacyModeEnabled = true,
            onAmountClick = { amountClicked = true },
        )

        composeTestRule.assertTextsAbsent("1,450.50")
        composeTestRule.onNodeWithText(MASKED_CURRENCY).assertIsDisplayed().performClick()
        assertTrue(amountClicked)
    }

    @Test
    fun spotlightHeader_lakhAmount_usesEnInCurrencyFormat() {
        // Formatted with the same en-IN formatter the app uses, so this holds for both the JVM
        // (Western grouping) and Android ICU (lakh grouping, e.g. "₹1,25,000.50").
        val expected = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN")).format(125000.5)
        composeTestRule.renderSpotlightHeader(details = createSampleDetails(txn = createSampleTransaction(amount = 125000.5)))

        composeTestRule.onNodeWithText(expected).assertExists()
    }

    private fun renderNotesRows(
        isPrivacyModeEnabled: Boolean,
        vararg notes: String?,
    ): List<TransactionDetails> {
        val details = notes.map { createSampleDetails(txn = createSampleTransaction().copy(notes = it)) }
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            Column { details.forEach { NotesRow(details = it, onClick = {}) } }
        }
        return details
    }

    @Test
    fun notesRow_privacyModeEnabled_masksAllMergeNoteForms() {
        val notes =
            arrayOf(
                "Merged on 12 Nov 2026, 10:30 AM:\nRs 1,500.75 debited from A/C XX1234 Avl Bal 25,000.00",
                "Merged Transaction: 350.0 on Thu Nov 12 10:30:00 IST 2026",
                "[Merged] Cab (-₹350.00) · 12 Nov",
            )
        val details = renderNotesRows(true, *notes)

        composeTestRule.assertTextsAbsent("1,500.75", "1234", "25,000.00", "350")
        composeTestRule.onNodeWithText("[Merged] Cab (-₹****) · **** Nov").assertIsDisplayed()
        assertEquals(notes.toList(), details.map { it.transaction.notes })
    }

    @Test
    fun notesRow_privacyModeEnabled_masksNativeDigitMergeNote() {
        renderNotesRows(true, "[Merged] Cab (-₹३५०.००) · १२ Nov")

        composeTestRule.assertTextsAbsent("३५०", "१२")
        composeTestRule.onNodeWithText("[Merged] Cab (-₹****) · **** Nov").assertIsDisplayed()
    }

    @Test
    fun notesRow_privacyModeDisabled_showsNotesExactlyAsStored() {
        renderNotesRows(false, "[Merged] Cab (-₹350.00) · 12 Nov")

        composeTestRule.onNodeWithText("[Merged] Cab (-₹350.00) · 12 Nov").assertIsDisplayed()
    }

    @Test
    fun notesRow_nullNotes_showsTapToAddInPrivacyMode() {
        renderNotesRows(true, null)

        composeTestRule.onNodeWithText("Tap to add").assertIsDisplayed()
    }

    @Test
    fun originalSmsCard_privacyModeEnabled_masksDigitsInSmsBody() {
        composeTestRule.setThemedContent(isPrivacyModeEnabled = true) {
            OriginalSmsCard(originalSms = "Rs 1,500.75 debited from A/C XX1234 at POS")
        }

        composeTestRule.assertTextsAbsent("1,500.75", "1234")
        composeTestRule.onNodeWithText("Rs **** debited from A/C XX**** at POS").assertIsDisplayed()
    }

    @Test
    fun multiAccountBreakdownCard_privacyModeEnabled_masksEntryAndRepaymentAmounts() {
        composeTestRule.setThemedContent(isPrivacyModeEnabled = true) {
            MultiAccountBreakdownCard(entries = sampleMergedEntries(), reimbursements = sampleRepayments(), onCardClick = {})
        }

        composeTestRule.assertTextsAbsent("1,200.00", "800.00", "500.00")
        composeTestRule.assertTextCount("−$MASKED_CURRENCY", 2)
        composeTestRule.assertTextCount("+$MASKED_CURRENCY", 1)
    }

    @Test
    fun multiAccountBreakdownCard_privacyModeDisabled_rendersSignedAmounts() {
        composeTestRule.setThemedContent {
            MultiAccountBreakdownCard(entries = sampleMergedEntries(), reimbursements = sampleRepayments(), onCardClick = {})
        }

        composeTestRule.onNodeWithText("−₹1,200.00").assertIsDisplayed()
        composeTestRule.onNodeWithText("−₹800.00").assertIsDisplayed()
        composeTestRule.onNodeWithText("+₹500.00").assertIsDisplayed()
    }

    @Test
    fun splitSummaryCard_privacyModeEnabled_masksSplitAmounts() {
        composeTestRule.setThemedContent(isPrivacyModeEnabled = true) {
            SplitSummaryCard(splits = sampleSplits())
        }

        composeTestRule.onNodeWithText("Groceries").assertIsDisplayed()
        composeTestRule.assertTextsAbsent("600.00", "850.50")
        composeTestRule.assertTextCount(MASKED_CURRENCY, 2)
    }

    @Test
    fun currencyConversionInfoCard_privacyModeEnabled_masksOriginalAndConvertedAmounts() {
        composeTestRule.setThemedContent(isPrivacyModeEnabled = true) {
            CurrencyConversionInfoCard(transaction = conversionTransaction())
        }

        composeTestRule.assertTextsAbsent("$100", "₹8,300")
        composeTestRule.onNodeWithText("$****").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹****").assertIsDisplayed()
    }

    @Test
    fun currencyConversionInfoCard_fractionalForeignAmount_keepsVariableDecimals() {
        composeTestRule.setThemedContent {
            CurrencyConversionInfoCard(transaction = conversionTransaction(originalAmount = 12.5))
        }

        composeTestRule.onNodeWithText("$12.5").assertIsDisplayed()
    }

    @Test
    fun retrospectiveUpdateSheet_privacyModeEnabled_masksSimilarTransactionAmounts() {
        renderRetroSheet(isPrivacyModeEnabled = true)

        composeTestRule.onNodeWithText("Uber Trip 1").assertIsDisplayed()
        composeTestRule.assertTextsAbsent("350.00", "420.00")
        composeTestRule.onNodeWithText(MASKED_CURRENCY).assertExists()
    }

    @Test
    fun retrospectiveUpdateSheet_privacyModeDisabled_rendersTwoDecimalAmounts() {
        renderRetroSheet()

        composeTestRule.onNodeWithText("₹350.00").assertExists()
    }

    @Test
    fun spotlightHeader_rendersMerchantAndDispatchesClicks() {
        val details = createSampleDetails()
        var descClicked = false
        var amountClicked = false
        var categoryClicked = false
        var visitClicked = false

        composeTestRule.renderSpotlightHeader(
            details = details,
            visitCount = 3,
            onDescriptionClick = { descClicked = true },
            onAmountClick = { amountClicked = true },
            onCategoryClick = { categoryClicked = true },
            onVisitCountClick = { visitClicked = true },
        )

        composeTestRule.onNodeWithText("Starbucks Coffee").assertIsDisplayed().performClick()
        assertTrue(descClicked)

        composeTestRule.onNodeWithText("₹1,450.50").assertIsDisplayed().performClick()
        assertTrue(amountClicked)

        composeTestRule.onNodeWithText("Dining").assertIsDisplayed().performClick()
        assertTrue(categoryClicked)

        composeTestRule.onNodeWithText("3 visits").assertIsDisplayed().performClick()
        assertTrue(visitClicked)
    }

    @Test
    fun spotlightHeader_splitMode_rendersSplitIndicators() {
        val splitTxn = createSampleTransaction(isSplit = true)
        val details = createSampleDetails(txn = splitTxn)
        var splitClicked = false

        composeTestRule.renderSpotlightHeader(details = details, isSplit = true, onSplitClick = { splitClicked = true })

        composeTestRule.onNodeWithText("Split Transaction").assertIsDisplayed()
        composeTestRule.onNodeWithText("Edit Splits").assertIsDisplayed().performClick()
        assertTrue(splitClicked)
    }

    @Test
    fun propertiesCard_rendersAndTriggersCallbacks() {
        val details = createSampleDetails()
        var selectedType: TransactionType? = null
        var excludedToggled = false

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                TransactionPropertiesCard(
                    details = details,
                    onTypeSelected = { selectedType = it },
                    onExcludeToggled = { excludedToggled = it },
                )
            }
        }

        composeTestRule.onNodeWithText("Income").assertIsDisplayed().performClick()
        assertEquals(TransactionType.INCOME, selectedType)

        composeTestRule.onNodeWithText("Exclude from Totals").assertIsDisplayed().performClick()
        assertTrue(excludedToggled)
    }

    @Test
    fun multiAccountBreakdownCard_rendersMergedEntriesAndRepayments() {
        var cardClicked = false

        composeTestRule.setThemedContent {
            MultiAccountBreakdownCard(
                entries = sampleMergedEntries(),
                reimbursements = sampleRepayments(),
                onCardClick = { cardClicked = true },
            )
        }

        composeTestRule.onNodeWithText("ICICI Bank").assertIsDisplayed()
        composeTestRule.onNodeWithText("anchor").assertIsDisplayed()
        composeTestRule.onNodeWithText("Axis Bank").assertIsDisplayed()
        composeTestRule.onNodeWithText("merged").assertIsDisplayed()
        composeTestRule.onNodeWithText("SBI Bank").assertIsDisplayed()
        composeTestRule.onNodeWithText("repayment").assertIsDisplayed()

        composeTestRule.onNodeWithText("Accounts").performClick()
        assertTrue(cardClicked)
    }

    @Test
    fun accountCard_rendersAccountNameAndDispatchesClick() {
        val details = createSampleDetails(accountName = "Kotak Mahindra")
        var clicked = false

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                AccountCard(
                    details = details,
                    readOnly = false,
                    onAccountClick = { clicked = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Kotak Mahindra").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Edit").assertIsDisplayed()
        composeTestRule.onNodeWithText("Kotak Mahindra").performClick()
        assertTrue(clicked)
    }

    @Test
    fun splitSummaryCard_rendersSplitRows() {
        composeTestRule.setThemedContent {
            SplitSummaryCard(splits = sampleSplits())
        }

        composeTestRule.onNodeWithText("Split Details").assertIsDisplayed()
        composeTestRule.onNodeWithText("Groceries").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹600.00").assertIsDisplayed()
        composeTestRule.onNodeWithText("Entertainment").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹850.50").assertIsDisplayed()
    }

    @Test
    fun currencyConversionInfoCard_rendersRatesAndAmounts() {
        composeTestRule.setThemedContent {
            CurrencyConversionInfoCard(transaction = conversionTransaction())
        }

        composeTestRule.onNodeWithText("Currency Conversion").assertIsDisplayed()
        composeTestRule.onNodeWithText("$100").assertIsDisplayed()
        composeTestRule.onNodeWithText("1 USD = ₹83").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹8,300").assertIsDisplayed()
    }

    @Test
    fun retrospectiveUpdateSheet_togglesFutureAndSelection() {
        var toggledFuture = false
        var toggledId: Int? = null
        var selectAllToggled = false
        var confirmed = false
        var dismissed = false

        renderRetroSheet(
            onToggleSelection = { toggledId = it },
            onToggleSelectAll = { selectAllToggled = true },
            onToggleUpdateFuture = { toggledFuture = true },
            onConfirm = { confirmed = true },
            onDismiss = { dismissed = true },
        )

        composeTestRule.onNodeWithText("Smart Update").assertIsDisplayed()
        composeTestRule.onNodeWithText("Update future transactions").performClick()
        assertTrue(toggledFuture)

        composeTestRule.onNodeWithText("Also update 2 similar past transaction(s):").assertIsDisplayed()
        composeTestRule.onNodeWithText("Select All").performClick()
        assertTrue(selectAllToggled)

        composeTestRule.onNodeWithText("Uber Trip 1").performClick()
        assertEquals(201, toggledId)

        composeTestRule.onNodeWithText("Apply Changes").performClick()
        assertTrue(confirmed)

        composeTestRule.onNodeWithText("Cancel").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun canonicalNudgeSheet_togglesVariantsAndDispatches() {
        val variants =
            listOf(
                CanonicalVariant(rawName = "AMZN MKTP", transactionCount = 4, transactionIds = listOf(1, 2, 3, 4)),
                CanonicalVariant(rawName = "AMAZON PAY", transactionCount = 2, transactionIds = listOf(5, 6)),
            )
        val state =
            CanonicalNudgeSheetState(
                canonicalName = "Amazon",
                variants = variants,
                selectedRawNames = setOf("AMZN MKTP"),
            )

        var toggledVariant: String? = null
        var applied = false
        var skipped = false

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                CanonicalNudgeSheetContent(
                    state = state,
                    onToggleVariant = { toggledVariant = it },
                    onConfirm = { applied = true },
                    onDismiss = { skipped = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Similar merchants found").assertIsDisplayed()
        composeTestRule.onNodeWithText("AMAZON PAY").performClick()
        assertEquals("AMAZON PAY", toggledVariant)

        composeTestRule.onNodeWithText("Apply to 1 variant").performClick()
        assertTrue(applied)

        composeTestRule.onNodeWithText("Skip").performClick()
        assertTrue(skipped)
    }

    private fun renderBoundedCanonicalNudge(
        variantCount: Int,
        maxHeight: Dp = 780.dp,
        topReservedHeight: Dp = 0.dp,
        onToggle: (String) -> Unit = {},
        onConfirm: () -> Unit = {},
    ) {
        val state =
            CanonicalNudgeSheetState(
                canonicalName = "SWIGGY",
                variants = (1..variantCount).map { CanonicalVariant("SWIGGY VARIANT $it", it, listOf(it)) },
            )
        composeTestRule.setThemedContent {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxHeight),
            ) {
                CanonicalNudgeSheetContent(
                    state = state,
                    onToggleVariant = onToggle,
                    onConfirm = onConfirm,
                    onDismiss = {},
                    modifier = Modifier.testTag("canonical_nudge_content"),
                    topReservedHeight = topReservedHeight,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun canonicalNudgeSheet_manyVariants_keepsActionsVisible() {
        var confirmed = false
        renderBoundedCanonicalNudge(variantCount = 9, maxHeight = 780.dp, onConfirm = { confirmed = true })

        composeTestRule.onNodeWithText("Apply to 9 variants").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Skip").assertIsDisplayed()
        assertTrue(confirmed)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun canonicalNudgeSheet_fewVariants_staysWrapContent() {
        renderBoundedCanonicalNudge(variantCount = 2, maxHeight = 780.dp)

        val contentHeight = composeTestRule.onNodeWithTag("canonical_nudge_content").getUnclippedBoundsInRoot().height
        assertTrue("Expected compact wrap-content height (< 500.dp), got $contentHeight", contentHeight < 500.dp)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun canonicalNudgeSheet_manyVariants_lastVariantReachableAndToggleable() {
        var toggled: String? = null
        renderBoundedCanonicalNudge(variantCount = 15, maxHeight = 780.dp, onToggle = { toggled = it })

        composeTestRule.onNode(hasScrollAction()).performScrollToNode(hasText("SWIGGY VARIANT 15"))
        composeTestRule.onNodeWithText("SWIGGY VARIANT 15").assertIsDisplayed().performClick()
        assertEquals("SWIGGY VARIANT 15", toggled)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun canonicalNudgeSheet_topReservedHeight_capsContent() {
        val reserved = 24.dp + CANONICAL_NUDGE_TOP_GAP
        val expectedMax = canonicalNudgeMaxContentHeight(780.dp, reserved)
        renderBoundedCanonicalNudge(variantCount = 15, maxHeight = 780.dp, topReservedHeight = reserved)

        val contentHeight = composeTestRule.onNodeWithTag("canonical_nudge_content").getUnclippedBoundsInRoot().height
        assertTrue("Expected content height <= $expectedMax, got $contentHeight", contentHeight <= expectedMax)
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp")
    fun canonicalNudgeSheet_landscape_keepsActionsAndHeaderReachable() {
        val reserved = 24.dp + CANONICAL_NUDGE_TOP_GAP
        renderBoundedCanonicalNudge(variantCount = 9, maxHeight = 312.dp, topReservedHeight = reserved)

        composeTestRule.onNodeWithText("Apply to 9 variants").assertIsDisplayed()
        composeTestRule.onNodeWithText("Similar merchants found").assertIsDisplayed()
        composeTestRule.onNode(hasScrollAction()).performScrollToNode(hasText("SWIGGY VARIANT 1"))
        composeTestRule.onNodeWithText("SWIGGY VARIANT 1").assertIsDisplayed()
    }

    @Test(expected = IllegalStateException::class)
    @Config(qualifiers = "w360dp-h800dp")
    fun canonicalNudgeSheet_unboundedParent_throwsIllegalState() {
        val state =
            CanonicalNudgeSheetState(
                canonicalName = "SWIGGY",
                variants = listOf(CanonicalVariant("SWIGGY VARIANT 1", 1, listOf(1))),
            )
        composeTestRule.setThemedContent {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                CanonicalNudgeSheetContent(
                    state = state,
                    onToggleVariant = {},
                    onConfirm = {},
                    onDismiss = {},
                )
            }
        }
    }

    @Test
    fun reviewBannerCard_rendersWarningAndTriggersReview() {
        var reviewed = false
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                ReviewBannerCard(
                    reason = "Anomalous debit amount",
                    onReviewClick = { reviewed = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Needs Review").assertIsDisplayed()
        composeTestRule.onNodeWithText("Anomalous debit amount").assertIsDisplayed()
        composeTestRule.onNodeWithText("Mark as Reviewed").performClick()
        assertTrue(reviewed)
    }

    @Test
    fun originalSmsCard_rendersSmsBody() {
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                OriginalSmsCard(originalSms = "Rs 1500 debited from A/C XX1234 at POS")
            }
        }

        composeTestRule.onNodeWithText("Original SMS Message").assertIsDisplayed()
        composeTestRule.onNodeWithText("Rs 1500 debited from A/C XX1234 at POS").assertIsDisplayed()
    }

    @Test
    fun transactionActionsCard_rendersAttachAndFixParsingWhenSmsPresent() {
        var addClicked = false
        var fixParsingClicked = false

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                TransactionActionsCard(
                    images = emptyList(),
                    onAddClick = { addClicked = true },
                    onViewClick = {},
                    onDeleteClick = {},
                    sourceSmsId = 123L,
                    onFixParsingClick = { fixParsingClicked = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Attach").assertIsDisplayed().performClick()
        assertTrue(addClicked)

        composeTestRule.onNodeWithText("Fix Parsing").assertIsDisplayed().performClick()
        assertTrue(fixParsingClicked)
    }

    @Test
    fun transactionActionsCard_hidesFixParsingWhenSmsAbsent() {
        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                TransactionActionsCard(
                    images = emptyList(),
                    onAddClick = {},
                    onViewClick = {},
                    onDeleteClick = {},
                    sourceSmsId = null,
                    onFixParsingClick = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Attach").assertIsDisplayed()
        composeTestRule.onNodeWithText("Fix Parsing").assertDoesNotExist()
    }

    @Test
    fun editTextFieldSheet_editsAndConfirms() {
        var savedValue = ""
        var dismissed = false

        composeTestRule.setContent {
            PersonalFinanceAppTheme {
                EditTextFieldSheet(
                    title = "Edit Notes",
                    initialValue = "Dinner with friends",
                    onConfirm = { savedValue = it },
                    onDismiss = { dismissed = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Edit Notes").assertIsDisplayed()
        composeTestRule.onNodeWithText("Dinner with friends").assertIsDisplayed()
        composeTestRule.onNodeWithText("Save").performClick()
        assertEquals("Dinner with friends", savedValue)

        composeTestRule.onNodeWithText("Cancel").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun navigateToRuleCreation_handlesNullSmsIdGracefully() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val navController = mock<NavController>()
        val viewModel = mock<TransactionViewModel>()
        val details = createSampleDetails(txn = createSampleTransaction().copy(sourceSmsId = null))
        val testDispatcher = StandardTestDispatcher()
        val testScope = TestScope(testDispatcher)

        navigateToRuleCreation(context, navController, viewModel, testScope, details)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("Original SMS not found.", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun navigateToRuleCreation_withMissingSms_showsToast() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val navController = mock<NavController>()
            val viewModel = mock<TransactionViewModel>()
            val details = createSampleDetails(txn = createSampleTransaction().copy(sourceSmsId = 888L))

            whenever(viewModel.getOriginalSmsMessage(888L)).thenReturn(null)

            navigateToRuleCreation(context, navController, viewModel, this, details)
            testScheduler.advanceUntilIdle()

            assertEquals("Original SMS not found.", ShadowToast.getTextOfLatestToast())
        }

    @Test
    fun navigateToRuleCreation_withValidSms_navigatesToRuleCreation() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val navController = mock<NavController>()
            val viewModel = mock<TransactionViewModel>()
            val details = createSampleDetails(txn = createSampleTransaction().copy(sourceSmsId = 555L))
            val sampleSms =
                SmsMessage(
                    id = 555L,
                    sender = "HDFCBK",
                    body = "Paid Rs 1450.50 to Starbucks",
                    date = 1700000000000L,
                )

            whenever(viewModel.getOriginalSmsMessage(555L)).thenReturn(sampleSms)

            navigateToRuleCreation(context, navController, viewModel, this, details)
            testScheduler.advanceUntilIdle()

            val captor = argumentCaptor<String>()
            verify(navController).navigate(captor.capture(), anyOrNull(), anyOrNull())
            assertTrue(captor.firstValue.startsWith("rule_creation_screen?potentialTransactionJson="))
        }
}
