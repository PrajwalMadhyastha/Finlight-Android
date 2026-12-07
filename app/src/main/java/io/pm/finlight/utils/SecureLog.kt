package io.pm.finlight.utils

import android.util.Log
import androidx.annotation.VisibleForTesting
import io.pm.finlight.BuildConfig
import io.pm.finlight.diagnostics.PiiSanitizer

/**
 * Centralized logging utility that gates verbose, debug, and info logs behind [BuildConfig.DEBUG]
 * and redacts PII from warning and error logs (including embedded [Throwable]s) in release builds.
 */
object SecureLog {
    @VisibleForTesting
    internal var isDebugProvider: () -> Boolean = { BuildConfig.DEBUG }

    @JvmStatic
    fun v(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) {
        logDebugOnly(tag, message, throwable, Log::v, Log::v)
    }

    @JvmStatic
    fun d(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) {
        logDebugOnly(tag, message, throwable, Log::d, Log::d)
    }

    @JvmStatic
    fun i(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) {
        logDebugOnly(tag, message, throwable, Log::i, Log::i)
    }

    @JvmStatic
    fun w(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) {
        logDebugOrSanitized(tag, message, throwable, Log::w, Log::w)
    }

    @JvmStatic
    fun w(
        tag: String,
        throwable: Throwable,
    ) {
        if (isDebugProvider()) {
            Log.w(tag, throwable)
        } else {
            Log.w(tag, PiiSanitizer.sanitizeThrowable(throwable))
        }
    }

    @JvmStatic
    fun e(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) {
        logDebugOrSanitized(tag, message, throwable, Log::e, Log::e)
    }

    @JvmStatic
    fun e(
        tag: String,
        throwable: Throwable,
    ) {
        if (isDebugProvider()) {
            Log.e(tag, throwable.message.orEmpty(), throwable)
        } else {
            Log.e(tag, PiiSanitizer.sanitizeThrowable(throwable))
        }
    }

    fun sanitizeMessage(message: String): String = PiiSanitizer.sanitize(message)

    private fun logDebugOnly(
        tag: String,
        message: String,
        throwable: Throwable?,
        twoArg: (String, String) -> Int,
        threeArg: (String, String, Throwable) -> Int,
    ) {
        if (isDebugProvider()) {
            emitLog(tag, message, throwable, twoArg, threeArg)
        }
    }

    private fun logDebugOrSanitized(
        tag: String,
        message: String,
        throwable: Throwable?,
        twoArg: (String, String) -> Int,
        threeArg: (String, String, Throwable) -> Int,
    ) {
        if (isDebugProvider()) {
            emitLog(tag, message, throwable, twoArg, threeArg)
        } else {
            twoArg(tag, formatReleaseMessage(message, throwable))
        }
    }

    private fun emitLog(
        tag: String,
        message: String,
        throwable: Throwable?,
        twoArg: (String, String) -> Int,
        threeArg: (String, String, Throwable) -> Int,
    ) {
        if (throwable != null) {
            threeArg(tag, message, throwable)
        } else {
            twoArg(tag, message)
        }
    }

    private fun formatReleaseMessage(
        message: String,
        throwable: Throwable?,
    ): String {
        val sanitizedMsg = sanitizeMessage(message)
        if (throwable == null) return sanitizedMsg
        val sanitizedTrace = PiiSanitizer.sanitizeThrowable(throwable)
        return if (sanitizedMsg.isNotEmpty()) "$sanitizedMsg\n$sanitizedTrace" else sanitizedTrace
    }
}
