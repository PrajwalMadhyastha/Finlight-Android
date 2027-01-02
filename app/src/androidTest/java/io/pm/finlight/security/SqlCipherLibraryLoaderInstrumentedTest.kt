package io.pm.finlight.security

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SqlCipherLibraryLoaderInstrumentedTest {
    @Test
    fun ensureLoaded_returnsTrueOnDevice() {
        // The real APK must resolve libsqlcipher.so through the shared loader.
        assertTrue(SqlCipherLibraryLoader.ensureLoaded())
    }
}
