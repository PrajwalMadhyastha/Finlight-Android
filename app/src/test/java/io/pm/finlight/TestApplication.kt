// =================================================================================
// FILE: ./app/src/test/java/io/pm/finlight/TestApplication.kt
// REASON: Custom Application class for Robolectric unit tests. Its onCreate skips
// MainApplication's side effects (SQLCipher loading via SqlCipherLibraryLoader,
// notification channel creation and work scheduling) that don't belong on the JVM.
// =================================================================================
package io.pm.finlight

import android.app.Application

/**
 * A custom Application class used for Robolectric unit tests.
 *
 * It keeps the test environment from executing the real `MainApplication.onCreate()`,
 * which loads the native SQLCipher library, creates notification channels and
 * schedules background work.
 */
class TestApplication : Application() {
    override fun onCreate() {
        // Intentionally skips MainApplication.onCreate side effects.
        super.onCreate()
    }
}
