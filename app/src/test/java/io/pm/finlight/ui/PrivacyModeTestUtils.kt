package io.pm.finlight.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import io.pm.finlight.Transaction
import io.pm.finlight.TransactionDetails
import io.pm.finlight.TransactionType
import io.pm.finlight.TripType
import io.pm.finlight.data.db.dao.TripWithStats
import io.pm.finlight.ui.screens.transactiondetail.TransactionSpotlightHeader
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

/**
 * Asserts that every [expected] content description is announced by at least one node (exact match).
 * Use it for Privacy Mode labels such as "Limit: hidden balance" instead of repeating per-label lookups.
 */
fun ComposeContentTestRule.assertContentDescriptions(
    vararg expected: String,
    useUnmergedTree: Boolean = false,
) {
    expected.forEach { description ->
        val count =
            onAllNodesWithContentDescription(description, useUnmergedTree = useUnmergedTree)
                .fetchSemanticsNodes()
                .size
        assertTrue("Expected a node announcing \"$description\"", count > 0)
    }
}

/** Asserts that exactly [expected] nodes announce [description] (exact match, unmerged tree). */
fun ComposeContentTestRule.assertContentDescriptionCount(
    description: String,
    expected: Int,
) {
    onAllNodesWithContentDescription(description, useUnmergedTree = true).assertCountEquals(expected)
}

/** Asserts that no content description in the composition matches [leaks] (e.g. a raw digit or a mask token). */
fun ComposeContentTestRule.assertNoContentDescriptionMatches(leaks: Regex) {
    val leaking =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .flatMap { it.config[SemanticsProperties.ContentDescription] }
            .filter { leaks.containsMatchIn(it) }
    assertTrue("Content descriptions must not match $leaks: $leaking", leaking.isEmpty())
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

/** Shared sample domestic trip ("Goa Trip", trip 1, tag 10) for travel UI tests. */
fun sampleTripWithStats(transactionCount: Int = 4) =
    TripWithStats(
        tripId = 1,
        tripName = "Goa Trip",
        startDate = 1700000000000L,
        endDate = 1700400000000L,
        totalSpend = 18500.5,
        transactionCount = transactionCount,
        tagId = 10,
        tripType = TripType.DOMESTIC,
        currencyCode = null,
        conversionRate = null,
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
