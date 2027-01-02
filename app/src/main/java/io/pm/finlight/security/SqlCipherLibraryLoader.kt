package io.pm.finlight.security

import androidx.annotation.VisibleForTesting
import io.pm.finlight.utils.SecureLog

/**
 * Single loading point for SQLCipher's native library (`libsqlcipher.so`).
 *
 * sqlcipher-android does not load its native library itself, so every path that opens the
 * encrypted database must call [ensureLoaded] first. This includes processes where
 * `MainApplication.onCreate` never runs, such as a restricted-mode Auto Backup / D2D process.
 */
object SqlCipherLibraryLoader {
    private const val TAG = "SqlCipherLoader"
    internal const val LIBRARY_NAME: String = "sqlcipher"

    /** Indirection over System.loadLibrary so JVM tests can simulate success/failure. */
    @VisibleForTesting
    internal var libraryLoader: (String) -> Unit = System::loadLibrary

    private var loaded = false

    /**
     * Idempotently loads libsqlcipher.so. Returns true once the library is loaded in this process.
     * An [UnsatisfiedLinkError] (JVM/Robolectric, missing ABI) is logged and returns false without
     * memoising, so a later call retries. Thread-safe.
     */
    @Synchronized
    fun ensureLoaded(): Boolean {
        if (loaded) return true
        try {
            libraryLoader(LIBRARY_NAME)
            loaded = true
        } catch (e: UnsatisfiedLinkError) {
            SecureLog.w(TAG, "SQLCipher native library unavailable", e)
        }
        return loaded
    }

    @VisibleForTesting
    @Synchronized
    internal fun resetForTesting() {
        loaded = false
        libraryLoader = System::loadLibrary
    }
}
