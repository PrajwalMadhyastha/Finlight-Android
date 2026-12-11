package io.pm.finlight.ui.auth

import androidx.lifecycle.LifecycleOwner
import io.mockk.mockk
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
}
