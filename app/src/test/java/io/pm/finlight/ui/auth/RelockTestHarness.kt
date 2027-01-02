package io.pm.finlight.ui.auth

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.biometric.BiometricManager
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.LifecycleOwner
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.pm.finlight.ui.theme.PersonalFinanceAppTheme
import io.pm.finlight.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.flow.MutableStateFlow

/** Runs [block] while `BiometricManager.canAuthenticate` reports [status]. */
internal fun withBiometricStatus(
    status: Int,
    block: () -> Unit,
) {
    val mockBiometricManager = mockk<BiometricManager>()
    every { mockBiometricManager.canAuthenticate(any()) } returns status
    mockkStatic(BiometricManager::class)
    every { BiometricManager.from(any()) } returns mockBiometricManager
    try {
        block()
    } finally {
        unmockkStatic(BiometricManager::class)
    }
}

/**
 * A registry that records each launch (request code and contract, and the input by request code) and each
 * permission request instead of starting it.
 */
internal fun capturingActivityResultRegistry(
    launches: MutableList<Pair<Int, ActivityResultContract<*, *>>>?,
    capturedPermissions: MutableList<List<String>>?,
    launchInputs: MutableMap<Int, Any?>? = null,
): ActivityResultRegistry =
    object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            val permissions = (input as? Array<*>)?.filterIsInstance<String>().orEmpty()
            capturedPermissions?.add(permissions)
            launches?.add(requestCode to contract)
            launchInputs?.put(requestCode, input)
        }
    }

/** A relaxed [SettingsViewModel] whose App Lock and SMS ingestion settings come from the given flows. */
internal fun lockScreenSettingsMock(
    appLockFlow: MutableStateFlow<Boolean?>,
    smsIngestionFlow: MutableStateFlow<Boolean?>,
): SettingsViewModel =
    mockk(relaxed = true) {
        every { appLockEnabled } returns appLockFlow
        every { isSmsIngestionEnabled } returns smsIngestionFlow
    }

/** The app root as MainActivity composes it: [FinanceAppWithLockScreen] under an activity result registry owner. */
@Composable
internal fun LockedAppRoot(
    settingsViewModel: SettingsViewModel,
    appLockManager: AppLockManager?,
    registry: ActivityResultRegistry,
    content: @Composable () -> Unit,
) {
    val registryOwner =
        object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
    CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
        FinanceAppWithLockScreen(
            settingsViewModel = settingsViewModel,
            appLockManager = appLockManager,
            content = content,
        )
    }
}

/** Runs [block] on the UI thread, then waits for the composition to settle. */
internal fun ComposeContentTestRule.runOnUiAndWait(block: () -> Unit) {
    runOnUiThread(block)
    waitForIdle()
}

/** Sends the process to the background, runs [advanceClock], and brings it back, as the lifecycle observer sees it. */
internal fun ComposeContentTestRule.backgroundAndReturn(
    lockManager: AppLockManager,
    owner: LifecycleOwner,
    advanceClock: () -> Unit,
) {
    runOnUiAndWait {
        lockManager.onStop(owner)
        advanceClock()
        lockManager.onStart(owner)
    }
}

/**
 * Hosts content inside the real [FinanceAppWithLockScreen] with App Lock on, starts unlocked, and drives genuine
 * relocks (the process stays in the background for the full auto-lock timeout). Call it inside
 * `withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS)`, so the device can authenticate.
 */
internal class RelockTestHarness(
    private val rule: ComposeContentTestRule,
) {
    private var now = 0L
    private val owner: LifecycleOwner = mockk(relaxed = true)
    private var capturedNavController: NavHostController? = null

    val lockManager = AppLockManager(elapsedTimeProvider = { now })
    val launches = mutableListOf<Pair<Int, ActivityResultContract<*, *>>>()
    val launchInputs = mutableMapOf<Int, Any?>()
    val registry: ActivityResultRegistry = capturingActivityResultRegistry(launches, capturedPermissions = null, launchInputs)
    val appLockFlow = MutableStateFlow<Boolean?>(true)
    val settingsViewModel: SettingsViewModel = lockScreenSettingsMock(appLockFlow, MutableStateFlow(false))

    /** The controller of the latest composition: the relock remount creates a new, restored one. */
    val navController: NavHostController
        get() = checkNotNull(capturedNavController) { "setNavHostContent was not called" }

    fun setContent(content: @Composable () -> Unit) {
        rule.setContent {
            PersonalFinanceAppTheme {
                LockedAppRoot(settingsViewModel, lockManager, registry, content)
            }
        }
        unlock()
    }

    /** Hosts a NavHost with start route `a` ("Screen A") and route `b` = [routeB], then navigates to `b`. */
    fun setNavHostContent(routeB: @Composable () -> Unit) {
        setContent {
            val navController = rememberNavController()
            SideEffect { capturedNavController = navController }
            NavHost(navController = navController, startDestination = "a") {
                composable("a") { Text("Screen A") }
                composable("b") { routeB() }
            }
        }
        rule.runOnUiAndWait { navController.navigate("b") }
    }

    fun unlock() = rule.runOnUiAndWait { lockManager.onUnlockSuccess() }

    fun relock() = rule.backgroundAndReturn(lockManager, owner) { now += AppLockManager.DEFAULT_AUTO_LOCK_TIMEOUT_MS }

    /** Relocks while the main clock is paused (`autoAdvance = false`), driving the relock frames by hand. */
    fun relockFrozen() {
        rule.runOnUiThread {
            lockManager.onStop(owner)
            now += AppLockManager.DEFAULT_AUTO_LOCK_TIMEOUT_MS
            lockManager.onStart(owner)
        }
        advanceFrames()
    }

    /**
     * Pops route `b` with the main clock paused, so `b` is still composed mid exit transition (as when the user
     * leaves the app during it), then relocks. [whileLeaving] runs with `b` frozen, [afterRelock] right after the
     * relock frames; then the clock resumes and the app is unlocked.
     */
    fun popFrozenThenRelock(
        whileLeaving: () -> Unit,
        afterRelock: () -> Unit,
    ) {
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnUiThread { navController.popBackStack() }
            advanceFrames()
            whileLeaving()
            relockFrozen()
            afterRelock()
        } finally {
            rule.mainClock.autoAdvance = true
        }
        unlock()
    }

    private fun advanceFrames() = repeat(2) { rule.mainClock.advanceTimeByFrame() }
}
