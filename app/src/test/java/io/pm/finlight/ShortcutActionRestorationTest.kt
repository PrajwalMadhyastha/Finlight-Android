package io.pm.finlight

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Branch coverage for [ShortcutActionRestoration.resolveInitialShortcutAction].
 *
 * Precedence: saved state always wins. A restored instance uses exactly the persisted pending action,
 * even when the re-delivered intent also carries [Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY]. The history
 * flag only matters for a fresh instance (no saved state), and it is detected by masking, so it is
 * recognised when combined with other launch flags.
 */
class ShortcutActionRestorationTest {
    private fun resolve(
        intentAction: String?,
        intentFlags: Int = 0,
        hasSavedState: Boolean = false,
        savedPendingAction: String? = null,
    ): String? =
        ShortcutActionRestoration.resolveInitialShortcutAction(
            intentAction = intentAction,
            intentFlags = intentFlags,
            hasSavedState = hasSavedState,
            savedPendingAction = savedPendingAction,
        )

    @Test
    fun `restored instance whose shortcut was consumed never revives the re-delivered intent action`() {
        assertNull(
            resolve(
                intentAction = MainActivity.ACTION_ADD_EXPENSE,
                hasSavedState = true,
                savedPendingAction = null,
            ),
        )
    }

    @Test
    fun `restored instance resumes the persisted pending action instead of the launch intent action`() {
        assertEquals(
            MainActivity.ACTION_SEARCH,
            resolve(
                intentAction = Intent.ACTION_MAIN,
                hasSavedState = true,
                savedPendingAction = MainActivity.ACTION_SEARCH,
            ),
        )
    }

    @Test
    fun `saved state wins over the history flag so a pending action still resumes`() {
        assertEquals(
            MainActivity.ACTION_ADD_EXPENSE,
            resolve(
                intentAction = MainActivity.ACTION_ADD_EXPENSE,
                intentFlags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY,
                hasSavedState = true,
                savedPendingAction = MainActivity.ACTION_ADD_EXPENSE,
            ),
        )
    }

    @Test
    fun `fresh instance relaunched from history ignores the shortcut even with combined flags`() {
        assertNull(
            resolve(
                intentAction = MainActivity.ACTION_ADD_INCOME,
                intentFlags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY,
            ),
        )
    }

    @Test
    fun `fresh launch without flags uses the intent action`() {
        assertEquals(
            MainActivity.ACTION_ADD_INCOME,
            resolve(intentAction = MainActivity.ACTION_ADD_INCOME, intentFlags = 0),
        )
    }

    @Test
    fun `fresh launch with unrelated flags and no action resolves to null`() {
        assertNull(resolve(intentAction = null, intentFlags = Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
