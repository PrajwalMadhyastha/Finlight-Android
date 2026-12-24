package io.pm.finlight.ui.auth

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.pm.finlight.MainActivity
import io.pm.finlight.SecuritySettingsRepository
import io.pm.finlight.TestApplication
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.ui.ShortcutActionEffect
import io.pm.finlight.ui.viewmodel.SettingsViewModel
import io.pm.finlight.utils.throwingPreferencesDataStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class LockScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @After
    fun tearDown() {
        ServiceLocator.reset()
    }

    private fun setFinanceAppContent(
        appLockEnabled: Boolean?,
        appLockManager: AppLockManager? = null,
        smsIngestionFlow: MutableStateFlow<Boolean?> = MutableStateFlow(true),
        appLockFlow: MutableStateFlow<Boolean?> = MutableStateFlow(appLockEnabled),
        capturedPermissions: MutableList<List<String>>? = null,
        restorationTester: StateRestorationTester? = null,
        launchedRequests: MutableList<Pair<Int, ActivityResultContract<*, *>>>? = null,
        content: @Composable () -> Unit = { Text("Inside Main App Content") },
    ): ActivityResultRegistry {
        val settingsViewModel = mockk<SettingsViewModel>(relaxed = true)
        every { settingsViewModel.appLockEnabled } returns appLockFlow
        every { settingsViewModel.isSmsIngestionEnabled } returns smsIngestionFlow

        val registry =
            object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    val permissions = (input as? Array<*>)?.filterIsInstance<String>().orEmpty()
                    capturedPermissions?.add(permissions)
                    launchedRequests?.add(requestCode to contract)
                }
            }
        val registryOwner =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry = registry
            }

        val root: @Composable () -> Unit = {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                FinanceAppWithLockScreen(
                    settingsViewModel = settingsViewModel,
                    appLockManager = appLockManager,
                    content = content,
                )
            }
        }
        if (restorationTester != null) {
            restorationTester.setContent(root)
        } else {
            composeTestRule.setContent(root)
        }
        return registry
    }

    private fun withBiometricStatus(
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

    private fun runPermissionRequestCase(
        smsIngestionEnabled: Boolean?,
        permissionResult: Int = PackageManager.PERMISSION_DENIED,
        onComposed: ((MutableStateFlow<Boolean?>, List<List<String>>) -> Unit)? = null,
    ): List<List<String>> {
        val captured = mutableListOf<List<String>>()
        val smsIngestionFlow = MutableStateFlow(smsIngestionEnabled)
        mockkStatic(ContextCompat::class)
        every { ContextCompat.checkSelfPermission(any(), any()) } returns permissionResult
        try {
            setFinanceAppContent(
                appLockEnabled = false,
                smsIngestionFlow = smsIngestionFlow,
                capturedPermissions = captured,
            )
            composeTestRule.waitForIdle()
            onComposed?.invoke(smsIngestionFlow, captured)
        } finally {
            unmockkStatic(ContextCompat::class)
        }
        return captured
    }

    /** Issue #519 F3: feeds the lock gate from a SecuritySettingsRepository whose DataStore read throws. */
    private fun setFinanceAppContentWithUnreadableAppLockSetting(biometricStatus: Int) {
        val appLockFlow = MutableStateFlow<Boolean?>(null)
        appLockFlow.value = runBlocking { SecuritySettingsRepository(throwingPreferencesDataStore()).getAppLockEnabled().first() }
        withBiometricStatus(biometricStatus) {
            setFinanceAppContent(appLockEnabled = null, appLockFlow = appLockFlow)
            composeTestRule.waitForIdle()
        }
    }

    @Test
    fun financeAppWithLockScreen_hidesContentWhenAppLockSettingIsUnreadableAndDeviceCanAuthenticate() {
        setFinanceAppContentWithUnreadableAppLockSetting(BiometricManager.BIOMETRIC_SUCCESS)

        composeTestRule.onNodeWithText("Inside Main App Content").assertDoesNotExist()
        composeTestRule.onNodeWithText("Unlock App").assertExists()
    }

    @Test
    fun financeAppWithLockScreen_showsContentWhenAppLockSettingIsUnreadableButNoCredentialEnrolled() {
        setFinanceAppContentWithUnreadableAppLockSetting(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED)

        composeTestRule.onNodeWithText("Inside Main App Content").assertExists()
        composeTestRule.onNodeWithText("Unlock App").assertDoesNotExist()
    }

    @Test
    fun lockScreen_rendersUnlockButtonAndSafelyHandlesNoFragmentActivity() {
        var unlocked = false
        composeTestRule.setContent {
            LockScreen(
                onUnlock = { unlocked = true },
            )
        }

        val unlockButton = composeTestRule.onNodeWithText("Unlock App")
        unlockButton.assertExists()
        // In Robolectric without a host FragmentActivity, BiometricPrompt is null, so button is disabled
        // Verify it exists safely without NPE
    }

    @Test
    fun financeAppWithLockScreen_rendersContentWhenAppLockDisabled() {
        setFinanceAppContent(appLockEnabled = false)

        composeTestRule.onNodeWithText("Inside Main App Content").assertExists()
    }

    @Test
    fun financeAppWithLockScreen_doesNotRenderContentWhenAppLockStateIsNull() {
        setFinanceAppContent(appLockEnabled = null)

        composeTestRule.onNodeWithText("Inside Main App Content").assertDoesNotExist()
    }

    @Test
    fun financeAppWithLockScreen_rendersLockScreenWhenAppLockEnabledAndCanAuthenticate() {
        val mockBiometricManager = mockk<BiometricManager>()
        every { mockBiometricManager.canAuthenticate(any()) } returns BiometricManager.BIOMETRIC_SUCCESS
        mockkStatic(BiometricManager::class)
        every { BiometricManager.from(any()) } returns mockBiometricManager

        try {
            setFinanceAppContent(appLockEnabled = true)

            composeTestRule.onNodeWithText("Unlock App").assertExists()
            composeTestRule.onNodeWithText("Inside Main App Content").assertDoesNotExist()
        } finally {
            unmockkStatic(BiometricManager::class)
        }
    }

    @Test
    fun financeAppWithLockScreen_rendersContentWhenAppLockEnabledButCannotAuthenticate() {
        val mockBiometricManager = mockk<BiometricManager>()
        every { mockBiometricManager.canAuthenticate(any()) } returns BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE
        mockkStatic(BiometricManager::class)
        every { BiometricManager.from(any()) } returns mockBiometricManager

        try {
            setFinanceAppContent(appLockEnabled = true)

            composeTestRule.onNodeWithText("Inside Main App Content").assertExists()
            composeTestRule.onNodeWithText("Unlock App").assertDoesNotExist()
        } finally {
            unmockkStatic(BiometricManager::class)
        }
    }

    @Test
    fun financeAppWithLockScreen_handlesBiometricManagerExceptionGracefully() {
        val mockBiometricManager = mockk<BiometricManager>()
        every { mockBiometricManager.canAuthenticate(any()) } throws RuntimeException("Hardware error")
        mockkStatic(BiometricManager::class)
        every { BiometricManager.from(any()) } returns mockBiometricManager

        try {
            setFinanceAppContent(appLockEnabled = true)

            composeTestRule.onNodeWithText("Inside Main App Content").assertExists()
            composeTestRule.onNodeWithText("Unlock App").assertDoesNotExist()
        } finally {
            unmockkStatic(BiometricManager::class)
        }
    }

    @Test
    fun financeAppWithLockScreen_doesNotRequestPermissionsWhileSmsIngestionIsNull() {
        val captured = runPermissionRequestCase(smsIngestionEnabled = null)
        assertTrue(captured.isEmpty())
    }

    @Test
    fun financeAppWithLockScreen_requestsSmsAndNotificationPermissionsWhenSmsIngestionEnabled() {
        val captured = runPermissionRequestCase(smsIngestionEnabled = true)
        assertEquals(1, captured.size)
        val requested = captured.single()
        assertTrue(requested.contains(Manifest.permission.READ_SMS))
        assertTrue(requested.contains(Manifest.permission.RECEIVE_SMS))
        assertTrue(requested.contains(Manifest.permission.POST_NOTIFICATIONS))
    }

    @Test
    fun financeAppWithLockScreen_omitsSmsPermissionsWhenSmsIngestionDisabled() {
        val captured = runPermissionRequestCase(smsIngestionEnabled = false)
        assertEquals(1, captured.size)
        val requested = captured.single()
        assertFalse(requested.contains(Manifest.permission.READ_SMS))
        assertFalse(requested.contains(Manifest.permission.RECEIVE_SMS))
        assertTrue(requested.contains(Manifest.permission.POST_NOTIFICATIONS))
    }

    @Test
    fun financeAppWithLockScreen_skipsLauncherWhenAllPermissionsAlreadyGranted() {
        val captured =
            runPermissionRequestCase(
                smsIngestionEnabled = true,
                permissionResult = PackageManager.PERMISSION_GRANTED,
            )
        assertTrue(captured.isEmpty())
    }

    @Test
    fun financeAppWithLockScreen_transitionsFromNullToFalseWithoutRequestingSmsPermissions() {
        runPermissionRequestCase(smsIngestionEnabled = null) { smsIngestionFlow, captured ->
            assertTrue(captured.isEmpty())

            smsIngestionFlow.value = false
            composeTestRule.waitForIdle()

            assertEquals(1, captured.size)
            val requested = captured.single()
            assertFalse(requested.contains(Manifest.permission.READ_SMS))
            assertFalse(requested.contains(Manifest.permission.RECEIVE_SMS))
            assertTrue(requested.contains(Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    @Test
    fun financeAppWithLockScreen_relocksOnProcessBackgroundAndForeground() {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            setFinanceAppContent(appLockEnabled = true)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Unlock App").assertExists()

            val lockManager = ServiceLocator.provideAppLockManager(ApplicationProvider.getApplicationContext())
            composeTestRule.runOnUiThread {
                lockManager.onUnlockSuccess()
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Inside Main App Content").assertExists()

            val lifecycle = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
            composeTestRule.runOnUiThread {
                lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
                lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
                ShadowSystemClock.advanceBy(Duration.ofMillis(AppLockManager.DEFAULT_AUTO_LOCK_TIMEOUT_MS))
                lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithText("Unlock App").assertExists()
            composeTestRule.onNodeWithText("Inside Main App Content").assertDoesNotExist()
        }
    }

    @Test
    fun financeAppWithLockScreen_preservesSaveableStateAndHidesSemanticsAcrossRelock() {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            var now = 0L
            val lockManager = AppLockManager(autoLockTimeoutMs = AppLockManager.DEFAULT_AUTO_LOCK_TIMEOUT_MS) { now }
            val owner: LifecycleOwner = mockk(relaxed = true)

            setFinanceAppContent(appLockEnabled = true, appLockManager = lockManager) {
                var counter by rememberSaveable { mutableIntStateOf(0) }
                Button(onClick = { counter++ }) {
                    Text("Count: $counter")
                }
            }
            composeTestRule.onNodeWithText("Unlock App").assertIsDisplayed()

            composeTestRule.runOnUiThread { lockManager.onUnlockSuccess() }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Count: 0").assertIsDisplayed().performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Count: 1").assertIsDisplayed()

            composeTestRule.runOnUiThread {
                lockManager.onStop(owner)
                now = AppLockManager.DEFAULT_AUTO_LOCK_TIMEOUT_MS
                lockManager.onStart(owner)
            }
            composeTestRule.waitForIdle()

            // createComposeRule() uses ComponentActivity (not FragmentActivity), so BiometricPrompt
            // is null and the button is intentionally disabled here while still exposing OnClick.
            composeTestRule
                .onNodeWithText("Unlock App")
                .assertIsDisplayed()
                .assertHasClickAction()
            composeTestRule.onNodeWithText("Count: 1").assertDoesNotExist()

            composeTestRule.runOnUiThread { lockManager.onUnlockSuccess() }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Count: 1").assertIsDisplayed()
        }
    }

    @Test
    fun financeAppWithLockScreen_doesNotComposeContentOnColdStartWhenLocked() {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            var contentCompositions = 0
            setFinanceAppContent(appLockEnabled = true) {
                SideEffect { contentCompositions++ }
                Text("Secret Content")
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithText("Unlock App").assertIsDisplayed()
            assertEquals("Content must not compose on cold start while locked", 0, contentCompositions)
        }
    }

    @Test
    fun financeAppWithLockScreen_staysUnlockedWithinSixtySecondGraceTimeout() {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            var now = 0L
            val lockManager = AppLockManager(elapsedTimeProvider = { now })
            val owner: LifecycleOwner = mockk(relaxed = true)

            setFinanceAppContent(appLockEnabled = true, appLockManager = lockManager)
            composeTestRule.runOnUiThread { lockManager.onUnlockSuccess() }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Inside Main App Content").assertIsDisplayed()

            backgroundAndReturn(lockManager, owner) { now = 59_999L }

            composeTestRule.onNodeWithText("Inside Main App Content").assertIsDisplayed()
            composeTestRule.onNodeWithText("Unlock App").assertDoesNotExist()
        }
    }

    @Test
    fun financeAppWithLockScreen_blocksContentBackHandlerWhileLocked() {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            val lockManager = AppLockManager(autoLockTimeoutMs = 0L) { 0L }
            var backPresses = 0
            var dispatcher: androidx.activity.OnBackPressedDispatcher? = null

            setFinanceAppContent(appLockEnabled = true, appLockManager = lockManager) {
                dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                BackHandler(enabled = true) { backPresses++ }
                Text("Inside Main App Content")
            }
            composeTestRule.runOnUiThread { lockManager.onUnlockSuccess() }
            composeTestRule.waitForIdle()

            composeTestRule.runOnUiThread { lockManager.lock() }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Unlock App").assertIsDisplayed()

            composeTestRule.runOnUiThread { dispatcher?.onBackPressed() }
            composeTestRule.waitForIdle()
            assertEquals("Content BackHandler must not fire while locked", 0, backPresses)
        }
    }

    private fun dialogWindowCount(): Int = composeTestRule.onAllNodes(isDialog(), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun runOnUiAndWait(block: () -> Unit) {
        composeTestRule.runOnUiThread(block)
        composeTestRule.waitForIdle()
    }

    private fun backgroundAndReturn(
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

    private fun unlockThenLock(
        lockManager: AppLockManager,
        whileUnlocked: () -> Unit = {},
    ) {
        runOnUiAndWait { lockManager.onUnlockSuccess() }
        whileUnlocked()
        runOnUiAndWait { lockManager.lock() }
    }

    private fun openSaveableDialog(title: String) {
        composeTestRule.onNodeWithText("Open $title").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(title).assertIsDisplayed()
    }

    private fun assertOnlyLockWindowShown(hiddenTitle: String) {
        composeTestRule.onNodeWithText(hiddenTitle).assertDoesNotExist()
        assertEquals("Only the lock window may exist while locked", 1, dialogWindowCount())
        composeTestRule.onNode(
            hasText("Unlock App") and hasAnyAncestor(isDialog()),
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    private fun assertContentDialogHiddenWhileLockedAndRestored(openBeforeLock: Boolean) {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            val lockManager = AppLockManager(autoLockTimeoutMs = 0L) { 0L }
            var showDialog by mutableStateOf(openBeforeLock)
            var deletes = 0

            setFinanceAppContent(appLockEnabled = true, appLockManager = lockManager) {
                if (showDialog) {
                    TestContentDialog("Content Dialog", onConfirm = { deletes++ })
                }
                Text("Inside Main App Content")
            }
            unlockThenLock(lockManager)
            if (!openBeforeLock) {
                runOnUiAndWait { showDialog = true }
            }

            assertOnlyLockWindowShown("Content Dialog")
            composeTestRule.onNodeWithText("Delete").assertDoesNotExist()
            assertEquals(0, deletes)

            runOnUiAndWait { lockManager.onUnlockSuccess() }
            composeTestRule.onNodeWithText("Content Dialog").assertIsDisplayed()
        }
    }

    @Test
    fun financeAppWithLockScreen_removesDialogOpenedBeforeLockAndRestoresItAfterUnlock() {
        assertContentDialogHiddenWhileLockedAndRestored(openBeforeLock = true)
    }

    @Test
    fun financeAppWithLockScreen_hidesDialogOpenedAfterLockUntilUnlock() {
        assertContentDialogHiddenWhileLockedAndRestored(openBeforeLock = false)
    }

    @Test
    fun financeAppWithLockScreen_hidesSaveableDialogRestoredWhileLockedAndRestoresAfterUnlock() {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            val lockManager = AppLockManager(autoLockTimeoutMs = 0L) { 0L }
            val restorationTester = StateRestorationTester(composeTestRule)
            var deletes = 0

            setFinanceAppContent(
                appLockEnabled = true,
                appLockManager = lockManager,
                restorationTester = restorationTester,
            ) {
                SaveableDeleteDialog("Delete account?", onConfirm = { deletes++ })
            }
            unlockThenLock(lockManager) { openSaveableDialog("Delete account?") }

            // Activity recreation while locked
            restorationTester.emulateSavedInstanceStateRestore()

            assertOnlyLockWindowShown("Delete account?")
            assertEquals(0, deletes)

            runOnUiAndWait { lockManager.onUnlockSuccess() }
            composeTestRule.onNodeWithText("Delete account?").assertIsDisplayed()
        }
    }

    @Test
    fun financeAppWithLockScreen_preservesBackStackAndSaveableDialogAcrossRelock() {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            val lockManager = AppLockManager(autoLockTimeoutMs = 0L) { 0L }
            val entryViewModels = mutableListOf<EntryScopedViewModel>()
            var currentNavController: NavHostController? = null

            setFinanceAppContent(appLockEnabled = true, appLockManager = lockManager) {
                val navController = rememberNavController()
                SideEffect { currentNavController = navController }
                NavHost(navController = navController, startDestination = "a") {
                    // Click-driven navigation, so a navigation reset after relock lands on "a", not "b".
                    composable("a") {
                        Button(onClick = { navController.navigate("b") }) { Text("Go to B") }
                    }
                    composable("b") {
                        val entryViewModel: EntryScopedViewModel = viewModel()
                        SideEffect {
                            if (entryViewModels.lastOrNull() !== entryViewModel) entryViewModels.add(entryViewModel)
                        }
                        Text("Screen B")
                        SaveableDeleteDialog("Saved Dialog")
                    }
                }
            }
            unlockThenLock(lockManager) {
                composeTestRule.onNodeWithText("Go to B").performClick()
                composeTestRule.waitForIdle()
                composeTestRule.onNodeWithText("Screen B").assertExists()
                openSaveableDialog("Saved Dialog")
            }

            assertOnlyLockWindowShown("Saved Dialog")
            composeTestRule.onNodeWithText("Screen B").assertDoesNotExist()

            runOnUiAndWait { lockManager.onUnlockSuccess() }
            assertEquals(
                "Relock must keep the current route",
                "b",
                currentNavController?.currentBackStackEntry?.destination?.route,
            )
            composeTestRule.onNodeWithText("Screen B").assertExists()
            composeTestRule.onNodeWithText("Saved Dialog").assertIsDisplayed()
            assertSame(
                "Back-stack-entry ViewModel must survive the relock remount",
                entryViewModels.first(),
                entryViewModels.last(),
            )
        }
    }

    @Test
    fun financeAppWithLockScreen_preservesSaveableDialogWhenAppLockIsEnabledWhileOpen() {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            val lockManager = AppLockManager(autoLockTimeoutMs = 0L) { 0L }
            val appLockFlow = MutableStateFlow<Boolean?>(false)

            setFinanceAppContent(
                appLockEnabled = false,
                appLockManager = lockManager,
                appLockFlow = appLockFlow,
            ) {
                SaveableDeleteDialog("Enable Lock Dialog")
            }
            openSaveableDialog("Enable Lock Dialog")

            runOnUiAndWait { appLockFlow.value = true }
            assertOnlyLockWindowShown("Enable Lock Dialog")

            runOnUiAndWait { lockManager.onUnlockSuccess() }
            composeTestRule.onNodeWithText("Enable Lock Dialog").assertIsDisplayed()
        }
    }

    @Test
    fun financeAppWithLockScreen_unmountsContentAndDialogsWhileAppLockStateIsNullAndRestoresAfter() {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            val lockManager = AppLockManager(autoLockTimeoutMs = 0L) { 0L }
            val appLockFlow = MutableStateFlow<Boolean?>(true)
            var backPresses = 0
            var dispatcher: androidx.activity.OnBackPressedDispatcher? = null
            var showDialog by mutableStateOf(false)

            setFinanceAppContent(
                appLockEnabled = true,
                appLockManager = lockManager,
                appLockFlow = appLockFlow,
            ) {
                dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                BackHandler(enabled = true) { backPresses++ }
                var counter by rememberSaveable { mutableIntStateOf(0) }
                Button(onClick = { counter++ }) {
                    Text("Saved: $counter")
                }
                if (showDialog) {
                    TestContentDialog("Null State Dialog")
                }
            }
            runOnUiAndWait { lockManager.onUnlockSuccess() }
            composeTestRule.onNodeWithText("Saved: 0").assertIsDisplayed().performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Saved: 1").assertIsDisplayed()
            runOnUiAndWait { showDialog = true }
            composeTestRule.onNodeWithText("Null State Dialog").assertIsDisplayed()

            // Simulate transient null emission after unlock
            appLockFlow.value = null
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Saved: 1").assertDoesNotExist()
            composeTestRule.onNodeWithText("Null State Dialog").assertDoesNotExist()
            assertEquals("No content dialog window may exist while lock state is unknown", 0, dialogWindowCount())
            composeTestRule.runOnUiThread { dispatcher?.onBackPressed() }
            composeTestRule.waitForIdle()
            assertEquals("Content BackHandler must be blocked during transient null", 0, backPresses)

            // Restore to enabled (still unlocked) and verify saveable state survived
            appLockFlow.value = true
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Saved: 1").assertIsDisplayed()
            composeTestRule.onNodeWithText("Null State Dialog").assertIsDisplayed()
        }
    }

    @Test
    fun financeAppWithLockScreen_preservesUnlockStateAcrossCompositionRecreation() {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            val settingsViewModel = mockk<SettingsViewModel>(relaxed = true)
            every { settingsViewModel.appLockEnabled } returns MutableStateFlow(true)
            every { settingsViewModel.isSmsIngestionEnabled } returns MutableStateFlow(false)
            var generation by mutableIntStateOf(0)

            composeTestRule.setContent {
                if (generation >= 0) {
                    androidx.compose.runtime.key(generation) {
                        FinanceAppWithLockScreen(settingsViewModel = settingsViewModel) {
                            Text("Inside Main App Content $generation")
                        }
                    }
                }
            }

            composeTestRule.onNodeWithText("Unlock App").assertExists()
            val lockManager = ServiceLocator.provideAppLockManager(ApplicationProvider.getApplicationContext())
            composeTestRule.runOnUiThread {
                lockManager.onUnlockSuccess()
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Inside Main App Content 0").assertExists()

            // Simulate configuration change / activity recreation without process backgrounding
            generation = 1
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithText("Inside Main App Content 1").assertExists()
            composeTestRule.onNodeWithText("Unlock App").assertDoesNotExist()
        }
    }

    @Test
    fun financeAppWithLockScreen_usesInjectedAppLockManagerWithTimeout() {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            var now = 0L
            val lockManager = AppLockManager(autoLockTimeoutMs = 5_000L) { now }
            val owner: LifecycleOwner = mockk(relaxed = true)

            setFinanceAppContent(appLockEnabled = true, appLockManager = lockManager)
            composeTestRule.onNodeWithText("Unlock App").assertExists()

            composeTestRule.runOnUiThread {
                lockManager.onUnlockSuccess()
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Inside Main App Content").assertExists()

            backgroundAndReturn(lockManager, owner) { now = 4_999L }
            composeTestRule.onNodeWithText("Inside Main App Content").assertExists()

            backgroundAndReturn(lockManager, owner) { now = 10_000L }
            composeTestRule.onNodeWithText("Unlock App").assertExists()
        }
    }

    @Test
    fun financeAppWithLockScreen_defersShortcutUntilUnlockAndNeverComposesContentWhileObscured() {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            val lockManager = AppLockManager(autoLockTimeoutMs = 0L) { 0L }
            val appLockFlow = MutableStateFlow<Boolean?>(true)
            var pending by mutableStateOf<String?>(MainActivity.ACTION_ADD_EXPENSE)
            val navs = mutableListOf<String>()
            val observed = mutableListOf<Boolean>()

            setFinanceAppContent(appLockEnabled = true, appLockManager = lockManager, appLockFlow = appLockFlow) {
                val obscured = LocalAppContentObscured.current
                SideEffect { observed += obscured }
                ShortcutActionEffect(pending, { navs += it }, { pending = null })
            }
            composeTestRule.waitForIdle()
            assertTrue("Shortcut must not be consumed on a locked cold start", navs.isEmpty())

            runOnUiAndWait { lockManager.onUnlockSuccess() }
            assertEquals(listOf("add_transaction?transactionType=expense"), navs)

            runOnUiAndWait { lockManager.lock() }
            runOnUiAndWait { pending = MainActivity.ACTION_SEARCH }
            assertEquals("Shortcut must not be consumed after relock", 1, navs.size)
            runOnUiAndWait { lockManager.onUnlockSuccess() }
            assertEquals(listOf("add_transaction?transactionType=expense", "search_screen"), navs)

            runOnUiAndWait { appLockFlow.value = null }
            runOnUiAndWait { pending = MainActivity.ACTION_ADD_INCOME }
            assertEquals("Shortcut must not be consumed while App Lock state is null", 2, navs.size)
            runOnUiAndWait { appLockFlow.value = true }
            assertEquals("add_transaction?transactionType=income", navs.last())
            assertEquals(3, navs.size)

            assertTrue("Content must have composed after unlock", observed.isNotEmpty())
            assertTrue("Composed content must never observe an obscured state", observed.none { it })
        }
    }

    @Test
    fun financeAppWithLockScreen_dropsContentFocusOnRelock() {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            val lockManager = AppLockManager(autoLockTimeoutMs = 0L) { 0L }
            val focusEvents = mutableListOf<Boolean>()

            setFinanceAppContent(appLockEnabled = true, appLockManager = lockManager) {
                var text by rememberSaveable { mutableStateOf("") }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.testTag("lockFocusField").onFocusChanged { focusEvents += it.isFocused },
                )
            }
            runOnUiAndWait { lockManager.onUnlockSuccess() }
            composeTestRule.onNodeWithTag("lockFocusField").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("lockFocusField").assertIsFocused()

            runOnUiAndWait { lockManager.lock() }
            assertEquals("Relock must drop content focus", false, focusEvents.last())

            runOnUiAndWait { lockManager.onUnlockSuccess() }
            composeTestRule.onNodeWithTag("lockFocusField").assertIsNotFocused()
        }
    }

    @Test
    fun financeAppWithLockScreen_appliesPickerResultAndKeepsStateWithinGraceTimeout() {
        assertPickerResultSurvivesBackground(elapsedMs = 59_999L, expectRelock = false)
    }

    @Test
    fun financeAppWithLockScreen_appliesPickerResultAndKeepsStateAfterGraceTimeoutRelock() {
        assertPickerResultSurvivesBackground(elapsedMs = AppLockManager.DEFAULT_AUTO_LOCK_TIMEOUT_MS, expectRelock = true)
    }

    private fun assertPickerResultSurvivesBackground(
        elapsedMs: Long,
        expectRelock: Boolean,
    ) {
        withBiometricStatus(BiometricManager.BIOMETRIC_SUCCESS) {
            var now = 0L
            val lockManager = AppLockManager(elapsedTimeProvider = { now })
            val owner: LifecycleOwner = mockk(relaxed = true)
            val launches = mutableListOf<Pair<Int, ActivityResultContract<*, *>>>()
            val pickedUri = "content://media/external/images/1"

            val registry =
                setFinanceAppContent(appLockEnabled = true, appLockManager = lockManager, launchedRequests = launches) {
                    Column {
                        var count by rememberSaveable { mutableIntStateOf(0) }
                        var picked by rememberSaveable { mutableStateOf("none") }
                        val launcher =
                            rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
                                picked = it?.toString() ?: "null"
                            }
                        Button(onClick = { count++ }) { Text("Count: $count") }
                        Button(onClick = { launcher.launch("image/*") }) { Text("Pick") }
                        Text("Picked: $picked")
                    }
                }
            runOnUiAndWait { lockManager.onUnlockSuccess() }
            composeTestRule.onNodeWithText("Count: 0").performClick()
            composeTestRule.onNodeWithText("Pick").performClick()
            composeTestRule.waitForIdle()
            val requestCode = launches.single { it.second is ActivityResultContracts.GetContent }.first

            backgroundAndReturn(lockManager, owner) { now = elapsedMs }
            if (expectRelock) {
                composeTestRule.onNodeWithText("Unlock App").assertExists()
            } else {
                composeTestRule.onNodeWithText("Unlock App").assertDoesNotExist()
            }

            runOnUiAndWait { registry.dispatchResult(requestCode, Uri.parse(pickedUri)) }
            if (expectRelock) {
                runOnUiAndWait { lockManager.onUnlockSuccess() }
            }

            composeTestRule.onNodeWithText("Count: 1").assertExists()
            composeTestRule.onNodeWithText("Picked: $pickedUri").assertExists()
        }
    }

    @Composable
    private fun TestContentDialog(
        title: String,
        onConfirm: () -> Unit = {},
    ) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(title) },
            confirmButton = {
                Button(onClick = onConfirm) {
                    Text("Delete")
                }
            },
        )
    }

    @Composable
    private fun SaveableDeleteDialog(
        title: String,
        onConfirm: () -> Unit = {},
    ) {
        var show by rememberSaveable { mutableStateOf(false) }
        Button(onClick = { show = true }) {
            Text("Open $title")
        }
        if (show) {
            TestContentDialog(title, onConfirm)
        }
    }
}

class EntryScopedViewModel : ViewModel()
