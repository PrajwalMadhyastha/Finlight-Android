package io.pm.finlight.ui

import android.content.Intent
import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.MainActivity
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.auth.LocalAppContentObscured
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class MainAppScaffoldShortcutTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private class ShortcutHarness(
        initialShortcut: String?,
        initialObscured: Boolean = false,
    ) {
        var shortcut by mutableStateOf(initialShortcut)
        var isObscured by mutableStateOf(initialObscured)
        val navigatedRoutes = mutableListOf<String>()
        var consumedCount = 0
    }

    private fun setShortcutContent(
        initialShortcut: String?,
        initialObscured: Boolean = false,
    ): ShortcutHarness =
        ShortcutHarness(initialShortcut, initialObscured).also { harness ->
            composeTestRule.setContent {
                CompositionLocalProvider(LocalAppContentObscured provides harness.isObscured) {
                    ShortcutActionEffect(
                        shortcutAction = harness.shortcut,
                        onNavigate = { harness.navigatedRoutes.add(it) },
                        onShortcutActionConsumed = {
                            harness.consumedCount++
                            harness.shortcut = null
                        },
                    )
                }
            }
            composeTestRule.waitForIdle()
        }

    @Test
    fun shortcutAction_isConsumedOnceAndNotReplayedAcrossRelock() {
        val harness = setShortcutContent(initialShortcut = MainActivity.ACTION_ADD_EXPENSE)

        assertEquals(listOf("add_transaction?transactionType=expense"), harness.navigatedRoutes)
        assertEquals(1, harness.consumedCount)
        assertNull(harness.shortcut)

        // Simulate lock/unlock cycle
        harness.isObscured = true
        composeTestRule.waitForIdle()
        harness.isObscured = false
        composeTestRule.waitForIdle()

        assertEquals(listOf("add_transaction?transactionType=expense"), harness.navigatedRoutes)
        assertEquals(1, harness.consumedCount)
    }

    @Test
    fun shortcutAction_receivedWhileLocked_isDeferredUntilUnlock() {
        val harness =
            setShortcutContent(
                initialShortcut = MainActivity.ACTION_ADD_EXPENSE,
                initialObscured = true,
            )

        assertEquals(emptyList<String>(), harness.navigatedRoutes)
        assertEquals(0, harness.consumedCount)

        harness.isObscured = false
        composeTestRule.waitForIdle()

        assertEquals(listOf("add_transaction?transactionType=expense"), harness.navigatedRoutes)
        assertEquals(1, harness.consumedCount)
    }

    @Test
    fun shortcutAction_allActionsHandledAndUnknownNotConsumed() {
        val harness = setShortcutContent(initialShortcut = MainActivity.ACTION_ADD_INCOME)

        assertEquals(listOf("add_transaction?transactionType=income"), harness.navigatedRoutes)
        assertEquals(1, harness.consumedCount)

        harness.shortcut = MainActivity.ACTION_SEARCH
        composeTestRule.waitForIdle()
        assertEquals(listOf("add_transaction?transactionType=income", "search_screen"), harness.navigatedRoutes)
        assertEquals(2, harness.consumedCount)

        harness.shortcut = Intent.ACTION_VIEW
        composeTestRule.waitForIdle()
        assertEquals(2, harness.navigatedRoutes.size)
        assertEquals("Unknown/non-shortcut action must not clear launch intent", 2, harness.consumedCount)
    }
}
