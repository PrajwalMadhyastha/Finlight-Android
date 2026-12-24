package io.pm.finlight.ui.auth

import android.os.Build
import android.os.Looper
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkConstructor
import io.mockk.unmockkStatic
import io.mockk.verify
import io.pm.finlight.TestApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowToast

/**
 * Drives [LockScreen] with a real [FragmentActivity] context (so a [BiometricPrompt] is built), a controllable
 * lifecycle, and the production [lockScreenAuthCallback] that [LockScreen] builds.
 *
 * The composition itself lives in the compose rule's activity, which owns and disposes its recomposer; the
 * [FragmentActivity] is only provided through [LocalContext]. Composing directly into a Robolectric-built
 * activity would leave its window recomposer running after the test and retain memory across the suite.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class LockScreenFragmentHostTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var host: ActivityController<FragmentActivity>
    private lateinit var registry: LifecycleRegistry
    private val gate = LockScreenAuthGate()
    private var unlocks = 0
    private var showLockScreen by mutableStateOf(true)
    private var callback: BiometricPrompt.AuthenticationCallback? = null

    @Before
    fun setUp() {
        mockkConstructor(BiometricPrompt::class)
        every { anyConstructed<BiometricPrompt>().authenticate(any<BiometricPrompt.PromptInfo>()) } just runs
        mockkStatic(LOCK_SCREEN_FILE)
        every { lockScreenAuthCallback(any(), any(), any(), any(), any(), any()) } answers {
            (callOriginal() as BiometricPrompt.AuthenticationCallback).also { callback = it }
        }
        host = Robolectric.buildActivity(FragmentActivity::class.java).setup()
    }

    @After
    fun tearDown() {
        host.pause().stop().destroy()
        unmockkStatic(LOCK_SCREEN_FILE)
        unmockkConstructor(BiometricPrompt::class)
    }

    private fun hostLockScreen(initialState: Lifecycle.State) {
        val owner =
            object : LifecycleOwner {
                val lifecycleRegistry = LifecycleRegistry.createUnsafe(this)
                override val lifecycle: Lifecycle get() = lifecycleRegistry
            }
        registry = owner.lifecycleRegistry
        registry.currentState = initialState
        composeTestRule.setContent {
            CompositionLocalProvider(LocalContext provides host.get(), LocalLifecycleOwner provides owner) {
                if (showLockScreen) LockScreen(onUnlock = { unlocks++ }, authGate = gate)
            }
        }
        assertNotNull("LockScreen must build its callback through lockScreenAuthCallback", callback)
    }

    /** Runs the main-thread messages posted so far (the callback's re-request is one of them). */
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Moves the host through [states] in order, running posted work after each step. */
    private fun cycle(vararg states: Lifecycle.State) {
        states.forEach {
            registry.currentState = it
            idle()
        }
    }

    /** A pause and resume while the lock screen is showing (e.g. the credential activity, or Home and back). */
    private fun pauseAndResume() = cycle(Lifecycle.State.STARTED, Lifecycle.State.RESUMED)

    private fun deliverError(code: Int = BiometricPrompt.ERROR_CANCELED) = callback!!.onAuthenticationError(code, "Cancelled")

    private fun deliverSuccess() = callback!!.onAuthenticationSucceeded(mockk())

    private fun assertAuthenticateCalls(expected: Int) =
        verify(exactly = expected) { anyConstructed<BiometricPrompt>().authenticate(any<BiometricPrompt.PromptInfo>()) }

    @Test
    fun lockScreen_inResumedFragmentActivity_requestsAuthenticationOnce() {
        hostLockScreen(Lifecycle.State.RESUMED)

        assertAuthenticateCalls(1)
        assertTrue(gate.isPending)
    }

    @Test
    fun lockScreen_composedBeforeResume_requestsAuthenticationOnceWhenResumed() {
        hostLockScreen(Lifecycle.State.STARTED)
        assertAuthenticateCalls(0)

        cycle(Lifecycle.State.RESUMED)

        assertAuthenticateCalls(1)
    }

    @Test
    fun lockScreen_resumeWhileAttemptPending_doesNotRequestAgain() {
        hostLockScreen(Lifecycle.State.RESUMED)

        pauseAndResume()

        assertAuthenticateCalls(1)
        assertTrue(gate.isPending)
    }

    @Test
    fun lockScreen_errorDeliveredAfterResume_requestsAuthenticationAgain() {
        hostLockScreen(Lifecycle.State.RESUMED)
        listOf(BiometricPrompt.ERROR_CANCELED, BiometricPrompt.ERROR_USER_CANCELED).forEachIndexed { round, code ->
            pauseAndResume()
            assertAuthenticateCalls(round + 1)

            deliverError(code)
            assertAuthenticateCalls(round + 1)

            idle()
            assertAuthenticateCalls(round + 2)
        }
    }

    @Test
    fun lockScreen_errorDeliveredBeforeResume_requestsAuthenticationAgain() {
        hostLockScreen(Lifecycle.State.RESUMED)
        cycle(Lifecycle.State.STARTED)

        deliverError()
        idle()
        assertAuthenticateCalls(1)

        cycle(Lifecycle.State.RESUMED)
        assertAuthenticateCalls(2)
    }

    @Test
    fun lockScreen_errorDeliveredAfterHostStoppedAgain_asksOnNextResume() {
        hostLockScreen(Lifecycle.State.RESUMED)
        pauseAndResume()
        cycle(Lifecycle.State.STARTED, Lifecycle.State.CREATED)

        deliverError()
        idle()
        assertAuthenticateCalls(1)
        assertFalse(gate.isPending)

        pauseAndResume()
        assertAuthenticateCalls(2)
    }

    @Test
    fun lockScreen_successDeliveredAfterResume_doesNotRequestAgain() {
        hostLockScreen(Lifecycle.State.RESUMED)
        pauseAndResume()

        deliverSuccess()
        idle()

        assertAuthenticateCalls(1)
        assertEquals(1, unlocks)
        assertTrue(gate.isUnlocked)
        pauseAndResume()
        assertAuthenticateCalls(1)
    }

    @Test
    fun lockScreen_manyResumesWhilePending_requestAgainOnlyOnce() {
        hostLockScreen(Lifecycle.State.RESUMED)
        pauseAndResume()
        pauseAndResume()

        deliverError()
        idle()

        assertAuthenticateCalls(2)
    }

    @Test
    fun lockScreen_resumeBetweenHandOffAndPostedRun_asksOnlyOnce() {
        hostLockScreen(Lifecycle.State.RESUMED)
        pauseAndResume()
        cycle(Lifecycle.State.STARTED)

        deliverError()
        registry.currentState = Lifecycle.State.RESUMED
        assertAuthenticateCalls(2)

        idle()
        assertAuthenticateCalls(2)
    }

    @Test
    fun lockScreen_unlockButton_requestsAuthenticationEvenWhilePending() {
        hostLockScreen(Lifecycle.State.RESUMED)

        composeTestRule.onNodeWithText("Unlock App").performClick()

        assertAuthenticateCalls(2)
    }

    @Test
    fun lockScreen_disposedBeforePostedRun_doesNotRequest() {
        hostLockScreen(Lifecycle.State.RESUMED)
        pauseAndResume()

        deliverError()
        // Recompose without the lock screen (one frame on the test clock) before the posted run executes.
        showLockScreen = false
        Snapshot.sendApplyNotifications()
        composeTestRule.mainClock.advanceTimeByFrame()
        idle()

        assertAuthenticateCalls(1)
    }

    @Test
    fun lockScreen_errorAndFailure_showToastsForNonCancelCodes() {
        hostLockScreen(Lifecycle.State.RESUMED)

        callback!!.onAuthenticationFailed()
        assertEquals("Authentication failed", ShadowToast.getTextOfLatestToast())

        deliverError(BiometricPrompt.ERROR_LOCKOUT)
        assertEquals("Authentication error: Cancelled", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun lockScreen_handedOffRequestThrows_logsAndLeavesGateIdle() {
        hostLockScreen(Lifecycle.State.RESUMED)
        pauseAndResume()
        every { anyConstructed<BiometricPrompt>().authenticate(any<BiometricPrompt.PromptInfo>()) } throws IllegalStateException("boom")

        deliverError()
        idle()

        assertFalse(gate.isPending)
        assertTrue(
            ShadowLog.getLogsForTag("LockScreen").any { it.msg == "Biometric authentication failed after attempt ended" },
        )
    }

    private companion object {
        const val LOCK_SCREEN_FILE = "io.pm.finlight.ui.auth.LockScreenKt"
    }
}
