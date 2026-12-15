package io.pm.finlight.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionType
import io.pm.finlight.ui.screens.transactiondetail.TransactionSpotlightHeader
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import org.junit.Assert.assertEquals
import java.util.Date

/** The placeholder rendered by privacy-aware amounts when Privacy Mode is enabled. */
const val MASKED_CURRENCY = "₹ ****"

/** Renders [content] inside the app theme with the given Privacy Mode state. */
fun ComposeContentTestRule.setThemedContent(
    isPrivacyModeEnabled: Boolean = false,
    content: @Composable () -> Unit,
) {
    setContent {
        PersonalFinanceAppTheme(isPrivacyModeEnabled = isPrivacyModeEnabled) {
            content()
        }
    }
}

/** Asserts that exactly [expected] nodes render [text] (exact match, merged tree). */
fun ComposeContentTestRule.assertTextCount(
    text: String,
    expected: Int,
    substring: Boolean = false,
) {
    val count =
        onAllNodesWithText(text, substring = substring, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .size
    assertEquals("Unexpected number of nodes rendering \"$text\"", expected, count)
}

/** Asserts that none of the given raw amount [texts] leak into the composition. */
fun ComposeContentTestRule.assertTextsAbsent(vararg texts: String) {
    texts.forEach { text ->
        onNodeWithText(text, substring = true, useUnmergedTree = true).assertDoesNotExist()
    }
}

/** Shared sample transaction for Privacy Mode UI tests. */
fun privacyTestTransaction(
    id: Int = 1,
    description: String = "Dinner",
    amount: Double = 1500.0,
    type: TransactionType = TransactionType.EXPENSE,
    date: Long = 1700000000000L,
) = Transaction(
    id = id,
    description = description,
    amount = amount,
    date = date,
    accountId = 1,
    categoryId = 1,
    notes = null,
    transactionType = type,
)

/** Wraps [transaction] in [TransactionDetails] with a fixed account/category for UI tests. */
fun privacyTestDetails(
    transaction: Transaction = privacyTestTransaction(),
    accountName: String = "HDFC Bank",
    categoryName: String = "Dining",
) = TransactionDetails(
    transaction = transaction,
    images = emptyList(),
    accountName = accountName,
    categoryName = categoryName,
    categoryIconKey = "restaurant",
    categoryColorKey = "orange_light",
    tagNames = null,
)

/** Renders [TransactionSpotlightHeader] for [details] with optional callbacks and Privacy Mode. */
fun ComposeContentTestRule.renderSpotlightHeader(
    details: TransactionDetails,
    isPrivacyModeEnabled: Boolean = false,
    visitCount: Int = 1,
    isSplit: Boolean = false,
    onDescriptionClick: () -> Unit = {},
    onAmountClick: () -> Unit = {},
    onCategoryClick: () -> Unit = {},
    onSplitClick: () -> Unit = {},
    onVisitCountClick: () -> Unit = {},
) {
    setThemedContent(isPrivacyModeEnabled) {
        TransactionSpotlightHeader(
            details = details,
            displayDate = Date(details.transaction.date),
            visitCount = visitCount,
            isSplit = isSplit,
            onDescriptionClick = onDescriptionClick,
            onAmountClick = onAmountClick,
            onCategoryClick = onCategoryClick,
            onDateTimeClick = {},
            onSplitClick = onSplitClick,
            onVisitCountClick = onVisitCountClick,
        )
    }
}
