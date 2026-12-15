package io.pm.finlight.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import org.junit.Assert.assertEquals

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
