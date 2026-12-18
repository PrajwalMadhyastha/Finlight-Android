package io.pm.finlight.ui.auth

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.biometric.BiometricManager
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.pm.finlight.TestApplication
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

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
        capturedPermissions: MutableList<List<String>>? = null,
        content: @Composable () -> Unit = { Text("Inside Main App Content") },
    ) {
        val settingsViewModel = mockk<SettingsViewModel>(relaxed = true)
        every { settingsViewModel.appLockEnabled } returns MutableStateFlow(appLockEnabled)
        every { settingsViewModel.isSmsIngestionEnabled } returns smsIngestionFlow

        val registryOwner =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry =
                    object : ActivityResultRegistry() {
                        override fun <I, O> onLaunch(
                            requestCode: Int,
                            contract: ActivityResultContract<I, O>,
                            input: I,
                            options: ActivityOptionsCompat?,
                        ) {
                            val permissions = (input as? Array<*>)?.filterIsInstance<String>().orEmpty()
                            capturedPermissions?.add(permissions)
                        }
                    }
            }

        composeTestRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                FinanceAppWithLockScreen(
                    settingsViewModel = settingsViewModel,
                    appLockManager = appLockManager,
                    content = content,
                )
            }
        }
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
                lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithText("Unlock App").assertExists()
            composeTestRule.onNodeWithText("Inside Main App Content").assertDoesNotExist()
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

            composeTestRule.runOnUiThread {
                lockManager.onStop(owner)
                now = 4_999L
                lockManager.onStart(owner)
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Inside Main App Content").assertExists()

            composeTestRule.runOnUiThread {
                lockManager.onStop(owner)
                now = 10_000L
                lockManager.onStart(owner)
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Unlock App").assertExists()
        }
    }
}
