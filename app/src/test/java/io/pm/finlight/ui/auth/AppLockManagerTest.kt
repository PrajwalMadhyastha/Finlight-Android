package io.pm.finlight.ui.auth

import androidx.lifecycle.LifecycleOwner
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockManagerTest {
    private val lifecycleOwner: LifecycleOwner = mockk(relaxed = true)

    @Test
    fun initialState_isLockedEvenWithDefaultConstructor() {
        val manager = AppLockManager()
        assertFalse(manager.isUnlocked.value)
    }

    @Test
    fun onUnlockSuccess_andLock_toggleUnlockedState() {
        val manager = AppLockManager(autoLockTimeoutMs = 0L) { 0L }
        assertFalse(manager.isUnlocked.value)

        manager.onUnlockSuccess()
        assertTrue(manager.isUnlocked.value)

        manager.lock()
        assertFalse(manager.isUnlocked.value)
    }

    @Test
    fun onStart_withoutPriorOnStop_preservesCurrentState() {
        val manager = AppLockManager(autoLockTimeoutMs = 0L) { 0L }

        manager.onStart(lifecycleOwner)
        assertFalse(manager.isUnlocked.value)

        manager.onUnlockSuccess()
        manager.onStart(lifecycleOwner)
        assertTrue(manager.isUnlocked.value)
    }

    @Test
    fun onStopAndOnStart_atZeroTimestamp_relocksWithZeroTimeout() {
        var now = 0L
        val manager = AppLockManager(autoLockTimeoutMs = 0L) { now }

        manager.onUnlockSuccess()
        assertTrue(manager.isUnlocked.value)

        manager.onStop(lifecycleOwner)
        manager.onStart(lifecycleOwner)

        assertFalse(manager.isUnlocked.value)
    }

    @Test
    fun onStopAndOnStart_enforcesMonotonicAutoLockTimeoutBoundary() {
        var now = 0L
        val manager = AppLockManager(autoLockTimeoutMs = 30_000L) { now }

        manager.onUnlockSuccess()
        now = 1_000L
        manager.onStop(lifecycleOwner)

        now = 30_999L
        manager.onStart(lifecycleOwner)
        assertTrue("Should remain unlocked before timeout elapses", manager.isUnlocked.value)

        now = 40_000L
        manager.onStop(lifecycleOwner)

        now = 70_000L
        manager.onStart(lifecycleOwner)
        assertFalse("Should lock once elapsed time reaches timeout", manager.isUnlocked.value)
    }

    @Test
    fun onUnlockSuccess_clearsStaleBackgroundTimestamp() {
        var now = 10_000L
        val manager = AppLockManager(autoLockTimeoutMs = 0L) { now }

        manager.onStop(lifecycleOwner)
        manager.onUnlockSuccess()
        now = 20_000L
        manager.onStart(lifecycleOwner)

        assertTrue(manager.isUnlocked.value)
    }

    @Test
    fun defaultConstructor_usesSixtySecondGraceTimeout() {
        assertEquals(60_000L, AppLockManager.DEFAULT_AUTO_LOCK_TIMEOUT_MS)
        var now = 1_000L
        val manager = AppLockManager(elapsedTimeProvider = { now })

        manager.onUnlockSuccess()
        assertTrue(manager.isUnlocked.value)

        manager.onStop(lifecycleOwner)
        now = 60_999L
        manager.onStart(lifecycleOwner)
        assertTrue("Should stay unlocked at +59_999ms with default 60s timeout", manager.isUnlocked.value)

        manager.onStop(lifecycleOwner)
        now = 120_999L
        manager.onStart(lifecycleOwner)
        assertFalse("Should relock at +60_000ms with default 60s timeout", manager.isUnlocked.value)
    }

    @Test
    fun hasUnlockedOnce_remainsTrueAfterLockUntilNewInstance() {
        var now = 0L
        val manager = AppLockManager(autoLockTimeoutMs = 60_000L) { now }
        assertFalse(manager.hasUnlockedOnce.value)

        manager.onUnlockSuccess()
        assertTrue(manager.hasUnlockedOnce.value)
        assertTrue(manager.isUnlocked.value)

        manager.lock()
        assertFalse(manager.isUnlocked.value)
        assertTrue("hasUnlockedOnce should remain true after explicit lock()", manager.hasUnlockedOnce.value)

        manager.onUnlockSuccess()
        manager.onStop(lifecycleOwner)
        now = 60_000L
        manager.onStart(lifecycleOwner)
        assertFalse(manager.isUnlocked.value)
        assertTrue("hasUnlockedOnce should remain true after timeout relock", manager.hasUnlockedOnce.value)

        val freshManager = AppLockManager()
        assertFalse("New instance (process restart) should reset hasUnlockedOnce", freshManager.hasUnlockedOnce.value)
    }
}
