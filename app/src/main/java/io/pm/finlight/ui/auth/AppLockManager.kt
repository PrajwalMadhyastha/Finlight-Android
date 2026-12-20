package io.pm.finlight.ui.auth

import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-scoped state holder and [DefaultLifecycleObserver] that persists unlock state across
 * configuration changes while re-locking after the process backgrounds for [autoLockTimeoutMs].
 */
class AppLockManager(
    private val autoLockTimeoutMs: Long = DEFAULT_AUTO_LOCK_TIMEOUT_MS,
    private val elapsedTimeProvider: () -> Long = { SystemClock.elapsedRealtime() },
) : DefaultLifecycleObserver {
    companion object {
        const val DEFAULT_AUTO_LOCK_TIMEOUT_MS: Long = 60_000L
    }

    private val _isUnlocked = MutableStateFlow(false)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    private val _hasUnlockedOnce = MutableStateFlow(false)
    val hasUnlockedOnce: StateFlow<Boolean> = _hasUnlockedOnce.asStateFlow()

    // Nullable sentinel (null = not backgrounded) avoids collision with 0L unit-test clocks
    @Volatile
    private var backgroundTimestamp: Long? = null

    fun onUnlockSuccess() {
        backgroundTimestamp = null
        // Flip history before unlock so no collector observes isUnlocked == true && hasUnlockedOnce == false
        _hasUnlockedOnce.value = true
        _isUnlocked.value = true
    }

    fun lock() {
        backgroundTimestamp = null
        _isUnlocked.value = false
    }

    override fun onStop(owner: LifecycleOwner) {
        backgroundTimestamp = elapsedTimeProvider()
    }

    override fun onStart(owner: LifecycleOwner) {
        val stoppedAt = backgroundTimestamp ?: return
        backgroundTimestamp = null
        if (elapsedTimeProvider() - stoppedAt >= autoLockTimeoutMs) {
            _isUnlocked.value = false
        }
    }
}
