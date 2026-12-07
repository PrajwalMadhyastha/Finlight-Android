package io.pm.finlight.utils

import android.util.Log
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import io.pm.finlight.BuildConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Modifier

class SecureLogTest {
    private val tag = "SecureLogTest"

    @Before
    fun setUp() {
        SecureLog.isDebugProvider = { BuildConfig.DEBUG }
        mockkStatic(Log::class)
        every { Log.v(any(), any()) } returns 0
        every { Log.v(any(), any(), any()) } returns 0
        every { Log.d(any(), any()) } returns 0
        every { Log.d(any(), any(), any()) } returns 0
        every { Log.i(any(), any()) } returns 0
        every { Log.i(any(), any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any(), any()) } returns 0
        every { Log.w(any(), any<Throwable>()) } returns 0
        every { Log.e(any(), any()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
    }

    @After
    fun tearDown() {
        SecureLog.isDebugProvider = { BuildConfig.DEBUG }
        unmockkStatic(Log::class)
    }

    @Test
    fun `debug mode dispatches 2-arg Log overloads when throwable is null`() {
        val msg = "Paid ₹ 1,500.50 to user@okhdfcbank"
        SecureLog.v(tag, msg)
        SecureLog.d(tag, msg)
        SecureLog.i(tag, msg)
        SecureLog.w(tag, msg)
        SecureLog.e(tag, msg)

        verify(exactly = 1) { Log.v(tag, msg) }
        verify(exactly = 1) { Log.d(tag, msg) }
        verify(exactly = 1) { Log.i(tag, msg) }
        verify(exactly = 1) { Log.w(tag, msg) }
        verify(exactly = 1) { Log.e(tag, msg) }

        verify(exactly = 0) { Log.v(any(), any(), any()) }
        verify(exactly = 0) { Log.d(any(), any(), any()) }
        verify(exactly = 0) { Log.i(any(), any(), any()) }
        verify(exactly = 0) { Log.w(any(), any(), any()) }
        verify(exactly = 0) { Log.e(any(), any(), any()) }
    }

    @Test
    fun `debug mode dispatches 3-arg Log overloads when throwable is non-null`() {
        val msg = "Raw debug error for card 4111222233334444"
        val error = IllegalStateException("Detail $250")

        SecureLog.v(tag, msg, error)
        SecureLog.d(tag, msg, error)
        SecureLog.i(tag, msg, error)
        SecureLog.w(tag, msg, error)
        SecureLog.e(tag, msg, error)

        verify(exactly = 1) { Log.v(tag, msg, error) }
        verify(exactly = 1) { Log.d(tag, msg, error) }
        verify(exactly = 1) { Log.i(tag, msg, error) }
        verify(exactly = 1) { Log.w(tag, msg, error) }
        verify(exactly = 1) { Log.e(tag, msg, error) }

        verify(exactly = 0) { Log.v(any(), any()) }
        verify(exactly = 0) { Log.d(any(), any()) }
        verify(exactly = 0) { Log.i(any(), any()) }
        verify(exactly = 0) { Log.w(any(), any<String>()) }
        verify(exactly = 0) { Log.e(any(), any()) }
    }

    @Test
    fun `debug mode throwable-only overloads delegate raw throwable`() {
        val withMessage = IllegalArgumentException("Account 123456789012 failed")
        val withoutMessage = RuntimeException()

        SecureLog.w(tag, withMessage)
        SecureLog.e(tag, withMessage)
        SecureLog.e(tag, withoutMessage)

        verify(exactly = 1) { Log.w(tag, withMessage) }
        verify(exactly = 1) { Log.e(tag, "Account 123456789012 failed", withMessage) }
        verify(exactly = 1) { Log.e(tag, "", withoutMessage) }
    }

    @Test
    fun `release mode suppresses v d and i logs completely`() {
        SecureLog.isDebugProvider = { false }
        val error = RuntimeException("sensitive ₹ 500")

        SecureLog.v(tag, "verbose")
        SecureLog.v(tag, "verbose", error)
        SecureLog.d(tag, "debug")
        SecureLog.d(tag, "debug", error)
        SecureLog.i(tag, "info")
        SecureLog.i(tag, "info", error)

        verify(exactly = 0) { Log.v(any(), any()) }
        verify(exactly = 0) { Log.v(any(), any(), any()) }
        verify(exactly = 0) { Log.d(any(), any()) }
        verify(exactly = 0) { Log.d(any(), any(), any()) }
        verify(exactly = 0) { Log.i(any(), any()) }
        verify(exactly = 0) { Log.i(any(), any(), any()) }
    }

    @Test
    fun `release mode redacts all PII categories in w and e messages`() {
        SecureLog.isDebugProvider = { false }
        val rawMessage =
            "On 2026-10-22T08:32:01Z paid ₹ 1,500.50 and 250.00 USD from A/c XX1234 " +
                "(card 4111222233334444) to user@okhdfcbank or alice@ybl, call +91 98765 43210 or (555) 123-4567"

        val wSlot = slot<String>()
        val eSlot = slot<String>()
        every { Log.w(tag, capture(wSlot)) } returns 0
        every { Log.e(tag, capture(eSlot)) } returns 0

        SecureLog.w(tag, rawMessage)
        SecureLog.e(tag, rawMessage)

        listOf(wSlot.captured, eSlot.captured).forEach { logged ->
            assertPiiRedacted(logged)
            assertTrue("ISO timestamp should be preserved", logged.contains("2026-10-22T08:32:01Z"))
            assertTrue(logged.contains("[REDACTED_AMOUNT]"))
            assertTrue(logged.contains("[REDACTED_NUM]"))
            assertTrue(logged.contains("[REDACTED_EMAIL]"))
            assertTrue(logged.contains("[REDACTED_PHONE]"))
        }
        verifyNoRawThrowableLogged()
    }

    @Test
    fun `release mode sanitizes embedded throwables and never forwards raw Throwable`() {
        SecureLog.isDebugProvider = { false }
        val rootCause = IllegalStateException("Root cause +91 98765 43210 card 4111222233334444")
        val exception = RuntimeException("Failed ₹ 9,999.00 transfer to merchant@upi", rootCause)

        val wMsgSlot = slot<String>()
        val eMsgSlot = slot<String>()
        every { Log.w(tag, capture(wMsgSlot)) } returns 0
        every { Log.e(tag, capture(eMsgSlot)) } returns 0

        SecureLog.w(tag, "Warn for acct 123456789012", exception)
        SecureLog.e(tag, "", exception)

        assertPiiRedacted(wMsgSlot.captured)
        assertTrue(wMsgSlot.captured.startsWith("Warn for acct [REDACTED_NUM]\n"))
        assertTrue(wMsgSlot.captured.contains("at io.pm.finlight.utils.SecureLogTest"))

        assertPiiRedacted(eMsgSlot.captured)
        assertFalse("Empty message should not prepend blank line", eMsgSlot.captured.startsWith("\n"))
        assertTrue(eMsgSlot.captured.contains("at io.pm.finlight.utils.SecureLogTest"))

        verifyNoRawThrowableLogged()
    }

    @Test
    fun `release mode throwable-only w and e sanitize message and causes via 2-arg Log`() {
        SecureLog.isDebugProvider = { false }
        val exception = IllegalArgumentException("Paid $250 to user@ybl from 987654321098")

        val wSlot = slot<String>()
        val eSlot = slot<String>()
        every { Log.w(tag, capture(wSlot)) } returns 0
        every { Log.e(tag, capture(eSlot)) } returns 0

        SecureLog.w(tag, exception)
        SecureLog.e(tag, exception)

        listOf(wSlot.captured, eSlot.captured).forEach { logged ->
            assertPiiRedacted(logged)
            assertTrue(logged.contains("[REDACTED_AMOUNT]"))
            assertTrue(logged.contains("[REDACTED_EMAIL]"))
            assertTrue(logged.contains("[REDACTED_NUM]"))
            assertTrue(logged.contains("IllegalArgumentException"))
        }
        verifyNoRawThrowableLogged()
    }

    @Test
    fun `sanitizeMessage delegates to PiiSanitizer`() {
        val sanitized = SecureLog.sanitizeMessage("Sent ₹ 500 to user@okhdfcbank from 12345678")
        assertEquals("Sent [REDACTED_AMOUNT] to [REDACTED_EMAIL] from [REDACTED_NUM]", sanitized)
    }

    @Test
    fun `SecureLog exposes JvmStatic logging methods for Java callers`() {
        val staticMethods =
            SecureLog::class.java.declaredMethods
                .filter { Modifier.isStatic(it.modifiers) }
                .map { it.name }
                .toSet()

        assertTrue(staticMethods.containsAll(listOf("v", "d", "i", "w", "e")))
    }

    private fun assertPiiRedacted(logged: String) {
        val sensitiveTokens =
            listOf(
                "1,500.50",
                "9,999.00",
                "250.00",
                "$250",
                "XX1234",
                "4111222233334444",
                "123456789012",
                "987654321098",
                "user@okhdfcbank",
                "merchant@upi",
                "alice@ybl",
                "user@ybl",
                "98765 43210",
                "(555) 123-4567",
            )
        sensitiveTokens.forEach { token ->
            assertFalse("Logged output must redact '$token' but was: $logged", logged.contains(token))
        }
    }

    private fun verifyNoRawThrowableLogged() {
        verify(exactly = 0) { Log.w(any(), any(), any()) }
        verify(exactly = 0) { Log.w(any(), any<Throwable>()) }
        verify(exactly = 0) { Log.e(any(), any(), any()) }
    }
}
