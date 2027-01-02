package io.pm.finlight.ui.auth

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.ui.navigation.resolveActivityViewModel
import io.pm.finlight.ui.viewmodel.SettingsViewModel
import io.pm.finlight.utils.findFragmentActivity
import java.util.concurrent.Executor

private const val TAG = "LockScreen"
private const val APP_CONTENT_STATE_KEY: String = "finlight_app_content"

val LocalAppContentObscured = staticCompositionLocalOf { false }

@SuppressLint("NewApi")
@Composable
fun FinanceAppWithLockScreen(
    settingsViewModel: SettingsViewModel? = null,
    appLockManager: AppLockManager? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val vm: SettingsViewModel = settingsViewModel ?: resolveActivityViewModel()
    val appLockEnabled by vm.appLockEnabled.collectAsState()
    val ingestionEnabled by vm.isSmsIngestionEnabled.collectAsState()
    val lockManager =
        remember(appLockManager, context) {
            appLockManager ?: ServiceLocator.provideAppLockManager(context)
        }
    val isUnlocked by lockManager.isUnlocked.collectAsState()

    val permissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions(),
        ) { perms ->
            val allPermissionsGranted = perms.all { it.value }
            if (!allPermissionsGranted) {
                Toast.makeText(context, "Some permissions were denied. The app may not function fully.", Toast.LENGTH_LONG).show()
            }
        }

    LaunchedEffect(ingestionEnabled) {
        val enabled = ingestionEnabled ?: return@LaunchedEffect
        val list = mutableListOf<String>()
        if (enabled) {
            list.add(Manifest.permission.READ_SMS)
            list.add(Manifest.permission.RECEIVE_SMS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val toRequest =
            list.filter {
                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
            }
        if (toRequest.isNotEmpty()) {
            permissionLauncher.launch(toRequest.toTypedArray())
        }
    }

    val biometricManager = remember(context) { BiometricManager.from(context) }
    val canAuthenticate =
        remember(biometricManager) {
            val authenticators =
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            try {
                biometricManager.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
            } catch (_: Exception) {
                false
            }
        }

    val isLocked = appLockEnabled == true && canAuthenticate && !isUnlocked
    val shouldObscureContent = isLocked || appLockEnabled == null
    // Content (and every Dialog/Popup window it could spawn) is composed only while not obscured, so no
    // content window can ever stack above the lock window. Saveable state survives in contentStateHolder.
    val shouldComposeContent = !shouldObscureContent
    val contentStateHolder = rememberSaveableStateHolder()
    // Read by RouteExitEffect inside the disposals of the relock frame, so a hidden-but-visible screen keeps its state.
    val contentHiddenState = rememberUpdatedState(shouldObscureContent)
    val isContentHidden: () -> Boolean = remember(contentHiddenState) { { contentHiddenState.value } }

    val focusManager = LocalFocusManager.current
    LaunchedEffect(shouldObscureContent) {
        if (shouldObscureContent) {
            focusManager.clearFocus(force = true)
        }
    }

    Box(modifier = modifier) {
        if (shouldComposeContent) {
            Box(modifier = Modifier.fillMaxSize()) {
                contentStateHolder.SaveableStateProvider(APP_CONTENT_STATE_KEY) {
                    CompositionLocalProvider(
                        LocalAppContentObscured provides shouldObscureContent,
                        LocalAppContentHidden provides isContentHidden,
                    ) {
                        content()
                    }
                }
            }
        }

        if (shouldObscureContent) {
            BackHandler(enabled = true) {}
        }

        if (appLockEnabled == null) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {}
        } else if (isLocked) {
            Dialog(
                onDismissRequest = {},
                properties =
                    DialogProperties(
                        dismissOnBackPress = false,
                        dismissOnClickOutside = false,
                        usePlatformDefaultWidth = false,
                        decorFitsSystemWindows = false,
                        securePolicy = SecureFlagPolicy.Inherit,
                    ),
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    LockScreen(onUnlock = { lockManager.onUnlockSuccess() })
                }
            }
        }
    }
}

/**
 * Tracks the authentication attempt started by the lock screen. Main-thread confined.
 *
 * A resume while an attempt is pending is deferred until that attempt's terminal callback:
 * success drops it; any error hands it off, and the caller posts it as a fresh main-thread
 * message that runs only while the host is resumed. The gate never calls `authenticate`
 * from inside a terminal callback.
 *
 * Invariant: `isPending == true` implies a library attempt is in flight that will deliver a
 * terminal callback. One gate serves one lock-screen display.
 */
class LockScreenAuthGate {
    /** True from just before an `authenticate` call until its terminal callback. */
    var isPending: Boolean = false
        private set

    /** True once an attempt has succeeded. Lifecycle-driven requests are then no-ops; [requestExplicit] resets it. */
    var isUnlocked: Boolean = false
        private set

    private var deferredRequest: (() -> Unit)? = null
    private var handedOffRequest: (() -> Unit)? = null

    /**
     * Lifecycle-driven request (ON_RESUME). Unlocked: no-op, false. Pending: stores [authenticate]
     * as the single deferred request (replacing any earlier one), false. Idle: calls it, true.
     */
    fun requestOnResume(authenticate: () -> Unit): Boolean {
        if (isUnlocked) return false
        if (isPending) {
            deferredRequest = authenticate
            return false
        }
        start(authenticate)
        return true
    }

    /**
     * User-driven request ("Unlock App"). Always calls [authenticate], even while pending or unlocked:
     * clears [isUnlocked], drops the deferred and handed-off requests, then starts the attempt.
     */
    fun requestExplicit(authenticate: () -> Unit) {
        isUnlocked = false
        clearDeferredRequest()
        start(authenticate)
    }

    /** Terminal success: clears pending, drops the deferred and handed-off requests, sets [isUnlocked]. */
    fun onAttemptSucceeded() {
        isPending = false
        clearDeferredRequest()
        isUnlocked = true
    }

    /**
     * Terminal error (any code): clears pending. If a deferred request exists, moves it to the
     * handed-off slot and returns true, so the caller must post [runHandedOffRequest]. Never invokes a lambda.
     */
    fun onAttemptEnded(): Boolean {
        isPending = false
        val deferred = deferredRequest ?: return false
        deferredRequest = null
        handedOffRequest = deferred
        return true
    }

    /**
     * Runs from the caller's fresh main-thread post. Takes and clears the handed-off request and calls it
     * only when it is non-null, not [isUnlocked], not [isPending] and [isHostResumed] is true.
     * Otherwise drops it and leaves the gate idle, so the next ON_RESUME asks. Returns true if it called it.
     *
     * A handed-off request never coexists with [isUnlocked]: [onAttemptSucceeded] drops both slots and
     * lifecycle requests are no-ops while unlocked, so the null check already covers that case.
     */
    fun runHandedOffRequest(isHostResumed: Boolean): Boolean {
        val request = handedOffRequest
        handedOffRequest = null
        if (request == null || isPending || !isHostResumed) return false
        start(request)
        return true
    }

    /** Drops the deferred and handed-off requests without running them (called from the observer's `onDispose`). */
    fun clearDeferredRequest() {
        deferredRequest = null
        handedOffRequest = null
    }

    private fun start(authenticate: () -> Unit) {
        isPending = true
        try {
            authenticate()
        } catch (e: Exception) {
            isPending = false
            throw e
        }
    }
}

private val SILENT_ERROR_CODES =
    setOf(
        BiometricPrompt.ERROR_NEGATIVE_BUTTON,
        BiometricPrompt.ERROR_USER_CANCELED,
        BiometricPrompt.ERROR_CANCELED,
    )

/**
 * Builds the lock screen's [BiometricPrompt.AuthenticationCallback] around [gate].
 *
 * Success unlocks; any error settles the attempt and, when a resume was deferred meanwhile, re-asks once
 * through [postToMainThread] (never inline, so the library's queued fragment removal runs first), only if
 * [isHostResumed]. A failed (non-terminal) attempt only shows a message.
 */
internal fun lockScreenAuthCallback(
    gate: LockScreenAuthGate,
    onUnlock: () -> Unit,
    onMessage: (String) -> Unit,
    postToMainThread: (Runnable) -> Unit,
    isHostResumed: () -> Boolean,
    onRetryError: (Exception) -> Unit,
): BiometricPrompt.AuthenticationCallback =
    object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            super.onAuthenticationSucceeded(result)
            gate.onAttemptSucceeded()
            onUnlock()
        }

        override fun onAuthenticationError(
            errorCode: Int,
            errString: CharSequence,
        ) {
            super.onAuthenticationError(errorCode, errString)
            if (errorCode !in SILENT_ERROR_CODES) {
                onMessage("Authentication error: $errString")
            }
            if (gate.onAttemptEnded()) {
                postToMainThread(
                    Runnable {
                        try {
                            gate.runHandedOffRequest(isHostResumed())
                        } catch (e: Exception) {
                            onRetryError(e)
                        }
                    },
                )
            }
        }

        override fun onAuthenticationFailed() {
            super.onAuthenticationFailed()
            onMessage("Authentication failed")
        }
    }

@Suppress("kotlin:S5324", "kotlin:S6293")
@Composable
fun LockScreen(
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
    /** Must not outlive one lock-screen display; the default `remember` ties it to this composition. Exposed for tests. */
    authGate: LockScreenAuthGate = remember { LockScreenAuthGate() },
) {
    val context = LocalContext.current
    val activity = context.findFragmentActivity()
    val executor: Executor = remember(context) { ContextCompat.getMainExecutor(context) }

    val promptInfo =
        remember {
            val authenticators =
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("App Locked")
                .setSubtitle("Unlock using biometrics, PIN, pattern, or password")
                .setAllowedAuthenticators(authenticators)
                .build()
        }

    val lifecycleOwner = LocalLifecycleOwner.current
    val currentLifecycleOwner by rememberUpdatedState(lifecycleOwner)
    val biometricPrompt =
        remember(activity, executor, authGate) {
            activity?.let { fragmentActivity ->
                BiometricPrompt(
                    fragmentActivity,
                    executor,
                    lockScreenAuthCallback(
                        gate = authGate,
                        onUnlock = onUnlock,
                        onMessage = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() },
                        postToMainThread = executor::execute,
                        isHostResumed = { currentLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) },
                        onRetryError = { Log.w(TAG, "Biometric authentication failed after attempt ended", it) },
                    ),
                )
            }
        }

    DisposableEffect(lifecycleOwner, biometricPrompt, promptInfo) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME && biometricPrompt != null) {
                    try {
                        // One prompt per display: a resume while our own attempt is pending is deferred to its callback.
                        authGate.requestOnResume { biometricPrompt.authenticate(promptInfo) } // NOSONAR: UI lock screen gate
                    } catch (e: Exception) {
                        Log.w(TAG, "Biometric authentication failed on resume", e)
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            authGate.clearDeferredRequest()
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Button(
            onClick = {
                try {
                    authGate.requestExplicit { biometricPrompt?.authenticate(promptInfo) } // NOSONAR: UI lock screen gate
                } catch (e: Exception) {
                    Log.w(TAG, "Biometric authentication failed on click", e)
                }
            },
            enabled = biometricPrompt != null,
        ) {
            Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text("Unlock App")
        }
    }
}
