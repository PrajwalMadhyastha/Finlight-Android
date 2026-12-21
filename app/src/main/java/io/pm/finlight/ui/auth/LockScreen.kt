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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.clearAndSetSemantics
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
    val hasUnlockedOnce by lockManager.hasUnlockedOnce.collectAsState()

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
    val shouldComposeContent =
        hasUnlockedOnce || isUnlocked || appLockEnabled == false || (appLockEnabled == true && !canAuthenticate)

    val focusManager = LocalFocusManager.current
    LaunchedEffect(shouldObscureContent) {
        if (shouldObscureContent) {
            focusManager.clearFocus(force = true)
        }
    }

    Box(modifier = modifier) {
        if (shouldComposeContent) {
            val contentModifier =
                if (shouldObscureContent) {
                    Modifier
                        .fillMaxSize()
                        .drawWithContent {}
                        .clearAndSetSemantics {}
                        .focusProperties { canFocus = false }
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                                }
                            }
                        }
                } else {
                    Modifier.fillMaxSize()
                }
            Box(modifier = contentModifier) {
                CompositionLocalProvider(LocalAppContentObscured provides shouldObscureContent) {
                    content()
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

@Suppress("kotlin:S5324", "kotlin:S6293")
@Composable
fun LockScreen(
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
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

    val biometricPrompt =
        remember(activity, executor) {
            activity?.let { fragmentActivity ->
                BiometricPrompt(
                    fragmentActivity,
                    executor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            super.onAuthenticationSucceeded(result)
                            onUnlock()
                        }

                        override fun onAuthenticationError(
                            errorCode: Int,
                            errString: CharSequence,
                        ) {
                            super.onAuthenticationError(errorCode, errString)
                            if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                                errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                                errorCode != BiometricPrompt.ERROR_CANCELED
                            ) {
                                Toast.makeText(context, "Authentication error: $errString", Toast.LENGTH_SHORT).show()
                            }
                        }

                        override fun onAuthenticationFailed() {
                            super.onAuthenticationFailed()
                            Toast.makeText(context, "Authentication failed", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }
        }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, biometricPrompt, promptInfo) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    try {
                        biometricPrompt?.authenticate(promptInfo) // NOSONAR: UI lock screen gate
                    } catch (e: Exception) {
                        Log.w(TAG, "Biometric authentication failed on resume", e)
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(biometricPrompt) {
        try {
            biometricPrompt?.authenticate(promptInfo) // NOSONAR: UI lock screen gate
        } catch (e: Exception) {
            Log.w(TAG, "Biometric authentication failed on launch", e)
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Button(
            onClick = {
                try {
                    biometricPrompt?.authenticate(promptInfo) // NOSONAR: UI lock screen gate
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
