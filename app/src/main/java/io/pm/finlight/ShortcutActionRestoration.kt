package io.pm.finlight

import android.content.Intent

/**
 * Decides which launcher-shortcut action [MainActivity] starts with, so a shortcut runs only once per
 * launch intent even when the system re-delivers that intent (state restoration after process death,
 * or a Recents relaunch of a finished task).
 */
internal object ShortcutActionRestoration {
    /** Bundle key under which MainActivity persists its pending (not yet consumed) shortcut action. */
    const val KEY_PENDING_SHORTCUT_ACTION: String = "io.pm.finlight.PENDING_SHORTCUT_ACTION"

    /**
     * Decides the shortcut action MainActivity starts with.
     * - Restored instance ([hasSavedState]): exactly the persisted pending action (null when it was consumed),
     *   never the re-delivered launch intent's action. Saved state wins over the history flag.
     * - Fresh instance relaunched from Recents ([Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY] set in [intentFlags]): null.
     * - Fresh launch: [intentAction].
     */
    fun resolveInitialShortcutAction(
        intentAction: String?,
        intentFlags: Int,
        hasSavedState: Boolean,
        savedPendingAction: String?,
    ): String? =
        when {
            hasSavedState -> savedPendingAction
            intentFlags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0 -> null
            else -> intentAction
        }
}
