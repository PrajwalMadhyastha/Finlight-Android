package io.pm.finlight.ui.common

import android.view.Window
import android.view.WindowManager
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

class WindowSecurityControllerTest {
    @Test
    fun updateSecureFlag_whenPrivacyAndAppLockFalse_clearsFlagSecure() {
        assertFlagSecureState(
            isPrivacyModeEnabled = false,
            isAppLockEnabled = false,
            expectSecure = false,
        )
    }

    @Test
    fun updateSecureFlag_whenPrivacyTrueAndAppLockFalse_setsFlagSecure() {
        assertFlagSecureState(
            isPrivacyModeEnabled = true,
            isAppLockEnabled = false,
            expectSecure = true,
        )
    }

    @Test
    fun updateSecureFlag_whenPrivacyFalseAndAppLockTrue_setsFlagSecure() {
        assertFlagSecureState(
            isPrivacyModeEnabled = false,
            isAppLockEnabled = true,
            expectSecure = true,
        )
    }

    @Test
    fun updateSecureFlag_whenPrivacyAndAppLockTrue_setsFlagSecure() {
        assertFlagSecureState(
            isPrivacyModeEnabled = true,
            isAppLockEnabled = true,
            expectSecure = true,
        )
    }

    @Test
    fun updateSecureFlag_defaultAppLockFalse_respectsPrivacyMode() {
        val secureWindow = mockk<Window>(relaxed = true)
        WindowSecurityController.updateSecureFlag(secureWindow, isPrivacyModeEnabled = true)
        verifyWindowSecure(secureWindow, expectSecure = true)

        val clearWindow = mockk<Window>(relaxed = true)
        WindowSecurityController.updateSecureFlag(clearWindow, isPrivacyModeEnabled = false)
        verifyWindowSecure(clearWindow, expectSecure = false)
    }

    private fun assertFlagSecureState(
        isPrivacyModeEnabled: Boolean,
        isAppLockEnabled: Boolean,
        expectSecure: Boolean,
    ) {
        val window = mockk<Window>(relaxed = true)

        WindowSecurityController.updateSecureFlag(
            window = window,
            isPrivacyModeEnabled = isPrivacyModeEnabled,
            isAppLockEnabled = isAppLockEnabled,
        )

        verifyWindowSecure(window, expectSecure)
    }

    private fun verifyWindowSecure(
        window: Window,
        expectSecure: Boolean,
    ) {
        if (expectSecure) {
            verify(exactly = 1) {
                window.setFlags(
                    WindowManager.LayoutParams.FLAG_SECURE,
                    WindowManager.LayoutParams.FLAG_SECURE,
                )
            }
            verify(exactly = 0) {
                window.clearFlags(any())
            }
        } else {
            verify(exactly = 1) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            verify(exactly = 0) {
                window.setFlags(any(), any())
            }
        }
    }
}
