package io.pm.finlight.ui.auth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle

/** Returns true while FinanceAppWithLockScreen is hiding app content (locked, or App Lock state not yet known). Default: never hidden. */
val LocalAppContentHidden: ProvidableCompositionLocal<() -> Boolean> = staticCompositionLocalOf { { false } }

/**
 * Runs [onRouteExit] when the caller leaves the composition because the user left it (pop, forward
 * navigation, tab switch, sheet dismiss, activity destroyed while visible), including a screen whose exit
 * transition was still running when App Lock unmounted content. It does not run when App Lock unmounts a
 * still-visible screen that will be restored after unlock. The latest [onRouteExit] is used.
 *
 * Call it from the route's own composition, never inside a ModalBottomSheet, Dialog or Popup content
 * lambda: those windows re-provide LocalLifecycleOwner as the activity, so a leaving route can't be detected.
 */
@Composable
fun RouteExitEffect(onRouteExit: () -> Unit) {
    val isContentHidden by rememberUpdatedState(LocalAppContentHidden.current)
    val lifecycleOwner by rememberUpdatedState(LocalLifecycleOwner.current)
    val currentOnRouteExit by rememberUpdatedState(onRouteExit)
    // Keyed on Unit, not on the local's value, so a new lambda identity never triggers a spurious exit.
    DisposableEffect(Unit) {
        onDispose {
            // A still-visible route (STARTED or above) unmounted by App Lock is restored after unlock. A leaving
            // NavBackStackEntry is already CREATED, so its exit runs even while content is hidden.
            val remountsAfterUnlock =
                isContentHidden() && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (!remountsAfterUnlock) currentOnRouteExit()
        }
    }
}
