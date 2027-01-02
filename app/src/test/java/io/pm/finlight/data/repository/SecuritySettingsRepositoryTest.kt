package io.pm.finlight.data.repository

import android.app.Application
import android.os.Build
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import io.pm.finlight.BaseViewModelTest
import io.pm.finlight.SecuritySettingsRepository
import io.pm.finlight.TestApplication
import io.pm.finlight.data.financeSettingsDataStore
import io.pm.finlight.utils.throwingPreferencesDataStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.test.assertEquals

@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class SecuritySettingsRepositoryTest : BaseViewModelTest() {
    private lateinit var context: Application
    private lateinit var repository: SecuritySettingsRepository

    @Before
    override fun setup() {
        super.setup()
        context = ApplicationProvider.getApplicationContext()
        val dataStore = context.financeSettingsDataStore
        runTest {
            dataStore.edit { it.clear() }
        }
        repository = SecuritySettingsRepository(dataStore)
    }

    @Test
    fun `save and get app lock enabled`() =
        runTest {
            repository.getAppLockEnabled().test {
                assertEquals(false, awaitItem()) // Default
                repository.saveAppLockEnabled(true)
                assertEquals(true, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `save and get privacy mode enabled`() =
        runTest {
            repository.getPrivacyModeEnabled().test {
                assertEquals(false, awaitItem()) // Default
                repository.savePrivacyModeEnabled(true)
                assertEquals(true, awaitItem())
                repository.savePrivacyModeEnabled(false)
                assertEquals(false, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `save and get simulator privacy mode enabled`() =
        runTest {
            repository.getSimulatorPrivacyModeEnabled().test {
                assertEquals(false, awaitItem()) // Default
                repository.saveSimulatorPrivacyModeEnabled(true)
                assertEquals(true, awaitItem())
                repository.saveSimulatorPrivacyModeEnabled(false)
                assertEquals(false, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `constructor with context initializes properly`() {
        val repo = SecuritySettingsRepository(context)
        kotlin.test.assertNotNull(repo)
    }

    private suspend fun assertUnreadableValues(repo: SecuritySettingsRepository) {
        assertEquals(true, repo.getAppLockEnabled().first())
        assertEquals(true, repo.getPrivacyModeEnabled().first())
        assertEquals(false, repo.getSimulatorPrivacyModeEnabled().first())
    }

    @Test
    fun `IOException read errors fail closed for app lock and privacy mode`() =
        runTest {
            assertUnreadableValues(SecuritySettingsRepository(throwingPreferencesDataStore(IOException("Disk error"))))
        }

    @Test
    fun `non-IOException read errors fail closed for app lock and privacy mode`() =
        runTest {
            assertUnreadableValues(SecuritySettingsRepository(throwingPreferencesDataStore(IllegalStateException("Fatal error"))))
        }

    @Test
    fun `wrong-typed values fail closed for app lock and privacy mode`() =
        runTest {
            context.financeSettingsDataStore.edit {
                it[stringPreferencesKey("app_lock_enabled")] = "corrupt"
                it[stringPreferencesKey("privacy_mode_enabled")] = "corrupt"
                it[stringPreferencesKey("simulator_privacy_mode_enabled")] = "corrupt"
            }

            assertUnreadableValues(repository)
        }
}
