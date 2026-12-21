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

    @Test
    fun shortcutAction_isConsumedOnceAndNotReplayedAcrossRelock() {
        var shortcut by mutableStateOf<String?>(MainActivity.ACTION_ADD_EXPENSE)
        var isObscured by mutableStateOf(false)
        val navigatedRoutes = mutableListOf<String>()
        var consumedCount = 0

        composeTestRule.setContent {
            CompositionLocalProvider(LocalAppContentObscured provides isObscured) {
                ShortcutActionEffect(
                    shortcutAction = shortcut,
                    onNavigate = { navigatedRoutes.add(it) },
                    onShortcutActionConsumed = {
                        consumedCount++
                        shortcut = null
                    },
                )
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(listOf("add_transaction?transactionType=expense"), navigatedRoutes)
        assertEquals(1, consumedCount)
        assertNull(shortcut)

        // Simulate lock/unlock cycle
        isObscured = true
        composeTestRule.waitForIdle()
        isObscured = false
        composeTestRule.waitForIdle()

        assertEquals(listOf("add_transaction?transactionType=expense"), navigatedRoutes)
        assertEquals(1, consumedCount)
    }

    @Test
    fun shortcutAction_receivedWhileLocked_isDeferredUntilUnlock() {
        var shortcut by mutableStateOf<String?>(MainActivity.ACTION_ADD_EXPENSE)
        var isObscured by mutableStateOf(true)
        val navigatedRoutes = mutableListOf<String>()
        var consumedCount = 0

        composeTestRule.setContent {
            CompositionLocalProvider(LocalAppContentObscured provides isObscured) {
                ShortcutActionEffect(
                    shortcutAction = shortcut,
                    onNavigate = { navigatedRoutes.add(it) },
                    onShortcutActionConsumed = {
                        consumedCount++
                        shortcut = null
                    },
                )
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(emptyList<String>(), navigatedRoutes)
        assertEquals(0, consumedCount)

        isObscured = false
        composeTestRule.waitForIdle()

        assertEquals(listOf("add_transaction?transactionType=expense"), navigatedRoutes)
        assertEquals(1, consumedCount)
    }

    @Test
    fun shortcutAction_allActionsHandledAndUnknownNotConsumed() {
        var shortcut by mutableStateOf<String?>(MainActivity.ACTION_ADD_INCOME)
        val navigatedRoutes = mutableListOf<String>()
        var consumedCount = 0

        composeTestRule.setContent {
            CompositionLocalProvider(LocalAppContentObscured provides false) {
                ShortcutActionEffect(
                    shortcutAction = shortcut,
                    onNavigate = { navigatedRoutes.add(it) },
                    onShortcutActionConsumed = {
                        consumedCount++
                        shortcut = null
                    },
                )
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(listOf("add_transaction?transactionType=income"), navigatedRoutes)
        assertEquals(1, consumedCount)

        shortcut = MainActivity.ACTION_SEARCH
        composeTestRule.waitForIdle()
        assertEquals(listOf("add_transaction?transactionType=income", "search_screen"), navigatedRoutes)
        assertEquals(2, consumedCount)

        shortcut = Intent.ACTION_VIEW
        composeTestRule.waitForIdle()
        assertEquals(2, navigatedRoutes.size)
        assertEquals("Unknown/non-shortcut action must not clear launch intent", 2, consumedCount)
    }
}
