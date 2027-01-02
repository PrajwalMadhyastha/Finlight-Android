package io.pm.finlight.security

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verifyOrder
import io.pm.finlight.TestApplication
import io.pm.finlight.data.db.AppDatabase
import io.pm.finlight.utils.SecureLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class SqlCipherLibraryLoaderTest {
    private val requestedLibraries = mutableListOf<String>()

    @Before
    fun setup() {
        SqlCipherLibraryLoader.resetForTesting()
        SecureLog.isDebugProvider = { true }
        ShadowLog.clear()
    }

    @After
    fun tearDown() {
        SqlCipherLibraryLoader.resetForTesting()
        SecureLog.isDebugProvider = { io.pm.finlight.BuildConfig.DEBUG }
        ShadowLog.clear()
        unmockkAll()
    }

    private fun useRecordingLoader(failure: Throwable? = null) {
        SqlCipherLibraryLoader.libraryLoader = { name ->
            requestedLibraries += name
            failure?.let { throw it }
        }
    }

    @Test
    fun `ensureLoaded loads sqlcipher once and memoises success`() {
        useRecordingLoader()

        assertTrue(SqlCipherLibraryLoader.ensureLoaded())
        assertTrue(SqlCipherLibraryLoader.ensureLoaded())

        assertEquals(listOf(SqlCipherLibraryLoader.LIBRARY_NAME), requestedLibraries)
        assertEquals("sqlcipher", SqlCipherLibraryLoader.LIBRARY_NAME)
    }

    @Test
    fun `ensureLoaded returns false and retries after UnsatisfiedLinkError`() {
        useRecordingLoader(UnsatisfiedLinkError("libsqlcipher.so not found"))

        assertFalse(SqlCipherLibraryLoader.ensureLoaded())
        assertTrue(
            ShadowLog.getLogsForTag("SqlCipherLoader").any {
                it.type == Log.WARN && it.throwable is UnsatisfiedLinkError
            },
        )

        assertFalse(SqlCipherLibraryLoader.ensureLoaded())
        assertEquals(2, requestedLibraries.size)
    }

    @Test
    fun `ensureLoaded with the real System loadLibrary does not throw on the JVM`() {
        assertFalse(SqlCipherLibraryLoader.ensureLoaded())
    }

    @Test
    fun `AppDatabase getInstance loads SQLCipher before building the database`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        mockkObject(SqlCipherLibraryLoader)
        every { SqlCipherLibraryLoader.ensureLoaded() } returns true
        mockkConstructor(SecurityManager::class)
        every { anyConstructed<SecurityManager>().getPassphrase() } throws IllegalStateException("stop before open")

        val instanceField = AppDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }
        val original = instanceField.get(null)
        instanceField.set(null, null)
        try {
            val result = runCatching { AppDatabase.getInstance(context) }

            assertTrue(result.exceptionOrNull() is IllegalStateException)
            verifyOrder {
                SqlCipherLibraryLoader.ensureLoaded()
                anyConstructed<SecurityManager>().getPassphrase()
            }
        } finally {
            instanceField.set(null, original)
        }
    }
}
