package io.pm.finlight.ui.auth

import androidx.biometric.BiometricPrompt
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LockScreenAuthGateTest {
    private lateinit var gate: LockScreenAuthGate
    private var authCalls = 0
    private val countingAuth: () -> Unit = { authCalls++ }
    private val failure = IllegalStateException("prompt unavailable")
    private val throwingAuth: () -> Unit = { throw failure }

    private var unlocks = 0
    private val messages = mutableListOf<String>()
    private val retryErrors = mutableListOf<Exception>()
    private val posted = mutableListOf<Runnable>()
    private var hostResumed = true
    private lateinit var callback: BiometricPrompt.AuthenticationCallback

    @Before
    fun setUp() {
        gate = LockScreenAuthGate()
        callback =
            lockScreenAuthCallback(
                gate = gate,
                onUnlock = { unlocks++ },
                onMessage = { messages += it },
                postToMainThread = { posted += it },
                isHostResumed = { hostResumed },
                onRetryError = { retryErrors += it },
            )
    }

    /** Starts an attempt and records a resume while it is still pending (the deferred request). */
    private fun startAttemptAndDeferResume(deferred: () -> Unit = countingAuth) {
        assertTrue(gate.requestOnResume(countingAuth))
        assertFalse(gate.requestOnResume(deferred))
    }

    private fun runPosted() {
        val toRun = posted.toList()
        posted.clear()
        toRun.forEach { it.run() }
    }

    // --- Gate ---

    @Test
    fun requestOnResume_whenIdle_invokesAndMarksPending() {
        assertTrue(gate.requestOnResume(countingAuth))

        assertEquals(1, authCalls)
        assertTrue(gate.isPending)
        assertFalse(gate.isUnlocked)
    }

    @Test
    fun requestOnResume_whenPending_defersWithoutInvoking() {
        startAttemptAndDeferResume()

        assertEquals(1, authCalls)
        assertTrue(gate.isPending)
    }

    @Test
    fun onAttemptEnded_withDeferred_handsOffWithoutInvoking() {
        startAttemptAndDeferResume()

        assertTrue(gate.onAttemptEnded())
        assertEquals(1, authCalls)
        assertFalse(gate.isPending)

        assertTrue(gate.runHandedOffRequest(isHostResumed = true))
        assertEquals(2, authCalls)
        assertTrue(gate.isPending)
        assertFalse(gate.runHandedOffRequest(isHostResumed = true))
        assertEquals(2, authCalls)
    }

    @Test
    fun runHandedOffRequest_whenHostNotResumed_dropsAndLeavesGateIdle() {
        startAttemptAndDeferResume()
        gate.onAttemptEnded()

        assertFalse(gate.runHandedOffRequest(isHostResumed = false))
        assertEquals(1, authCalls)
        assertFalse(gate.isPending)

        assertTrue(gate.requestOnResume(countingAuth))
        assertEquals(2, authCalls)
        assertFalse("The dropped request must not survive", gate.runHandedOffRequest(isHostResumed = true))
    }

    @Test
    fun runHandedOffRequest_whenPendingAgain_skips() {
        startAttemptAndDeferResume()
        gate.onAttemptEnded()
        assertTrue(gate.requestOnResume(countingAuth))

        assertFalse(gate.runHandedOffRequest(isHostResumed = true))
        assertEquals(2, authCalls)
    }

    @Test
    fun onAttemptEnded_withoutDeferred_returnsFalseAndClearsPending() {
        gate.requestOnResume(countingAuth)

        assertFalse(gate.onAttemptEnded())
        assertFalse(gate.isPending)
        assertTrue(gate.requestOnResume(countingAuth))
        assertEquals(2, authCalls)
    }

    @Test
    fun onAttemptSucceeded_dropsBothSlotsAndBlocksLifecycleRequests() {
        startAttemptAndDeferResume()

        gate.onAttemptSucceeded()

        assertTrue(gate.isUnlocked)
        assertFalse(gate.isPending)
        assertFalse(gate.onAttemptEnded())
        assertFalse(gate.runHandedOffRequest(isHostResumed = true))
        assertFalse(gate.requestOnResume(countingAuth))
        assertEquals(1, authCalls)
    }

    @Test
    fun requestExplicit_whenUnlocked_stillInvokesAndResetsUnlocked() {
        gate.requestOnResume(countingAuth)
        gate.onAttemptSucceeded()

        gate.requestExplicit(countingAuth)

        assertEquals(2, authCalls)
        assertFalse(gate.isUnlocked)
        assertTrue(gate.isPending)
        gate.onAttemptEnded()
        assertTrue(gate.requestOnResume(countingAuth))
        assertEquals(3, authCalls)
    }

    @Test
    fun requestExplicit_whenPending_stillInvokesAndDropsBothSlots() {
        startAttemptAndDeferResume()

        gate.requestExplicit(countingAuth)

        assertEquals(2, authCalls)
        assertFalse(gate.onAttemptEnded())
    }

    @Test
    fun manyResumesWhilePending_keepOneDeferredSlot() {
        var firstDeferred = 0
        var lastDeferred = 0
        gate.requestOnResume(countingAuth)
        gate.requestOnResume { firstDeferred++ }
        gate.requestOnResume { lastDeferred++ }

        assertTrue(gate.onAttemptEnded())
        gate.runHandedOffRequest(isHostResumed = true)
        gate.onAttemptEnded()
        gate.runHandedOffRequest(isHostResumed = true)

        assertEquals(0, firstDeferred)
        assertEquals(1, lastDeferred)
    }

    @Test
    fun clearDeferredRequest_dropsDeferredAndHandedOff() {
        startAttemptAndDeferResume()
        gate.clearDeferredRequest()
        assertFalse(gate.onAttemptEnded())

        startAttemptAndDeferResume()
        gate.onAttemptEnded()
        gate.clearDeferredRequest()
        assertFalse(gate.runHandedOffRequest(isHostResumed = true))
        assertEquals(2, authCalls)
    }

    @Test
    fun request_whenAuthenticateThrows_resetsPendingAndRethrows() {
        assertSame(failure, runCatching { gate.requestOnResume(throwingAuth) }.exceptionOrNull())
        assertFalse(gate.isPending)

        assertSame(failure, runCatching { gate.requestExplicit(throwingAuth) }.exceptionOrNull())
        assertFalse(gate.isPending)

        startAttemptAndDeferResume(deferred = throwingAuth)
        gate.onAttemptEnded()
        assertSame(failure, runCatching { gate.runHandedOffRequest(isHostResumed = true) }.exceptionOrNull())
        assertFalse(gate.isPending)
    }

    // --- Callback ---

    @Test
    fun callback_errorAfterDeferredResume_postsReRequestForEveryCode() {
        val codes =
            mapOf(
                BiometricPrompt.ERROR_CANCELED to false,
                BiometricPrompt.ERROR_USER_CANCELED to false,
                BiometricPrompt.ERROR_NEGATIVE_BUTTON to false,
                BiometricPrompt.ERROR_LOCKOUT to true,
            )
        codes.forEach { (code, showsMessage) ->
            val callsBefore = authCalls
            startAttemptAndDeferResume()

            callback.onAuthenticationError(code, "Too many attempts")

            assertEquals("code $code: never re-asks inside the callback", callsBefore + 1, authCalls)
            assertEquals("code $code", 1, posted.size)
            runPosted()
            assertEquals("code $code: the posted run re-asks once", callsBefore + 2, authCalls)
            assertEquals("code $code", showsMessage, messages.remove("Authentication error: Too many attempts"))
            gate.onAttemptEnded()
        }
        assertTrue(messages.isEmpty())
    }

    @Test
    fun callback_errorWithoutDeferred_postsNothing() {
        gate.requestOnResume(countingAuth)

        callback.onAuthenticationError(BiometricPrompt.ERROR_CANCELED, "Cancelled")

        assertTrue(posted.isEmpty())
        assertTrue(gate.requestOnResume(countingAuth))
        assertEquals(2, authCalls)
    }

    @Test
    fun callback_errorAfterDeferredResume_hostStoppedBeforePost_dropsRequest() {
        startAttemptAndDeferResume()
        callback.onAuthenticationError(BiometricPrompt.ERROR_CANCELED, "Cancelled")
        hostResumed = false

        runPosted()

        assertEquals(1, authCalls)
        assertFalse(gate.isPending)
    }

    @Test
    fun callback_successAfterDeferredResume_unlocksWithoutReRequest() {
        startAttemptAndDeferResume()

        callback.onAuthenticationSucceeded(mockk<BiometricPrompt.AuthenticationResult>())

        assertEquals(1, authCalls)
        assertEquals(1, unlocks)
        assertTrue(posted.isEmpty())
        assertTrue(gate.isUnlocked)
    }

    @Test
    fun callback_handedOffRequestThrows_reportsViaOnRetryError() {
        startAttemptAndDeferResume(deferred = throwingAuth)
        callback.onAuthenticationError(BiometricPrompt.ERROR_CANCELED, "Cancelled")

        runPosted()

        assertEquals(listOf<Exception>(failure), retryErrors)
        assertFalse(gate.isPending)
    }

    @Test
    fun callback_onFailed_messagesButKeepsPending() {
        gate.requestOnResume(countingAuth)

        callback.onAuthenticationFailed()

        assertEquals(listOf("Authentication failed"), messages)
        assertTrue(gate.isPending)
        assertTrue(posted.isEmpty())
    }
}
