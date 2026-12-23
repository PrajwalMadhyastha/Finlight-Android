package io.pm.finlight.data.db

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkAll
import io.mockk.verify
import io.pm.finlight.TestApplication
import io.pm.finlight.security.SecurityManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Regression tests for #521 findings 1 and 3: `AppDatabase.getInstance` must build exactly one
 * instance (and read the passphrase exactly once) when concurrent callers race on a cold singleton.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class AppDatabaseGetInstanceTest {
    private lateinit var context: Context
    private val builtInstances: MutableSet<AppDatabase> = Collections.synchronizedSet(mutableSetOf())

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        AppDatabase.resetInstanceForTest()
        mockkConstructor(SecurityManager::class)
    }

    @After
    fun tearDown() {
        builtInstances.forEach { runCatching { it.close() } }
        AppDatabase.resetInstanceForTest()
        unmockkAll()
    }

    @Test
    fun `concurrent cold-start getInstance calls return one instance and read the passphrase once`() {
        val workerCount = 4
        val workers = mutableListOf<Thread>()
        val passphraseCalls = AtomicInteger(0)
        every { anyConstructed<SecurityManager>().getPassphrase() } answers {
            if (passphraseCalls.incrementAndGet() == 1) {
                awaitOtherWorkersBlocked(workers)
            }
            ByteArray(32) { 1 }
        }

        val start = CountDownLatch(1)
        val results = Collections.synchronizedList(mutableListOf<AppDatabase>())
        repeat(workerCount) {
            workers +=
                Thread {
                    start.await()
                    results += AppDatabase.getInstance(context)
                }
        }
        workers.forEach { it.start() }
        start.countDown()
        workers.forEach { it.join(TimeUnit.SECONDS.toMillis(10)) }
        builtInstances.addAll(results)

        assertEquals(workerCount, results.size)
        results.forEach { assertSame("Every caller must receive the same AppDatabase", results.first(), it) }
        verify(exactly = 1) { anyConstructed<SecurityManager>().getPassphrase() }
    }

    @Test
    fun `getInstance returns the injected instance without reading the passphrase`() {
        val injected = mockk<AppDatabase>(relaxed = true)
        AppDatabase.setTestInstance(injected)

        assertSame(injected, AppDatabase.getInstance(context))
        verify(exactly = 0) { anyConstructed<SecurityManager>().getPassphrase() }
    }

    /**
     * Holds the first passphrase read until every other worker is queued on the
     * `synchronized` monitor, so the race is deterministic. Times out after 5 s.
     */
    private fun awaitOtherWorkersBlocked(workers: List<Thread>) {
        val deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(5)
        val others = workers.filter { it !== Thread.currentThread() }
        while (System.currentTimeMillis() < deadline && others.any { it.state != Thread.State.BLOCKED }) {
            Thread.sleep(10)
        }
    }
}
