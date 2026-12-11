package io.pm.finlight.data.repository

import android.app.Application
import android.os.Build
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import io.pm.finlight.BaseViewModelTest
import io.pm.finlight.FeatureSettingsRepository
import io.pm.finlight.TestApplication
import io.pm.finlight.data.financeSettingsDataStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class FeatureSettingsRepositoryTest : BaseViewModelTest() {
    private lateinit var context: Application
    private lateinit var repository: FeatureSettingsRepository

    @Before
    override fun setup() {
        super.setup()
        context = ApplicationProvider.getApplicationContext()
        val dataStore = context.financeSettingsDataStore
        runTest {
            dataStore.edit { it.clear() }
        }
        repository = FeatureSettingsRepository(dataStore)
    }

    @Test
    fun `save and get recurring transactions enabled`() =
        runTest {
            repository.getRecurringTransactionsEnabled().test {
                assertFalse(awaitItem()) // Default is false
                repository.saveRecurringTransactionsEnabled(true)
                assertTrue(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `save and get goal income threshold`() =
        runTest {
            repository.getGoalIncomeThreshold().test {
                assertEquals(5000, awaitItem()) // Default is 5000
                repository.saveGoalIncomeThreshold(25000)
                assertEquals(25000, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `save and get goal nudges enabled`() =
        runTest {
            repository.getGoalNudgesEnabled().test {
                assertTrue(awaitItem()) // Default
                repository.saveGoalNudgesEnabled(false)
                assertFalse(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `toggle and get excluded income months`() =
        runTest {
            repository.getExcludedIncomeMonths().test {
                assertEquals(emptySet(), awaitItem()) // Default
                repository.toggleIncomeMonthExclusion("2026-03")
                assertEquals(setOf("2026-03"), awaitItem())
                repository.toggleIncomeMonthExclusion("2026-03")
                assertEquals(emptySet(), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `toggle and get excluded expense months`() =
        runTest {
            repository.getExcludedExpenseMonths().test {
                assertEquals(emptySet(), awaitItem()) // Default
                repository.toggleExpenseMonthExclusion("2026-04")
                assertEquals(setOf("2026-04"), awaitItem())
                repository.toggleExpenseMonthExclusion("2026-04")
                assertEquals(emptySet(), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `constructor with context initializes properly`() {
        val repo = FeatureSettingsRepository(context)
        kotlin.test.assertNotNull(repo)
    }

    @Test
    fun `getters handle IOException by emitting defaults`() =
        runTest {
            val mockDataStore = io.mockk.mockk<androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>>()
            io.mockk.every { mockDataStore.data } returns kotlinx.coroutines.flow.flow { throw java.io.IOException("Disk error") }
            val repo = FeatureSettingsRepository(mockDataStore)

            assertFalse(repo.getRecurringTransactionsEnabled().first())
            assertEquals(5000, repo.getGoalIncomeThreshold().first())
            assertTrue(repo.getGoalNudgesEnabled().first())
            assertTrue(repo.getSmsIngestionEnabled().first())
            assertEquals(emptySet<String>(), repo.getExcludedIncomeMonths().first())
            assertEquals(emptySet<String>(), repo.getExcludedExpenseMonths().first())
            assertEquals(emptySet<String>(), repo.getNotifiedPatternSignatures())
            assertEquals(null, repo.getLastSurplusPrompt().first())
        }

    @Test
    fun `getters handle non-IOException exceptions by emitting defaults`() =
        runTest {
            val mockDataStore = io.mockk.mockk<androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>>()
            io.mockk.every { mockDataStore.data } returns kotlinx.coroutines.flow.flow { throw IllegalStateException("Fatal error") }
            val repo = FeatureSettingsRepository(mockDataStore)

            assertFalse(repo.getRecurringTransactionsEnabled().first())
            assertEquals(5000, repo.getGoalIncomeThreshold().first())
            assertTrue(repo.getGoalNudgesEnabled().first())
            assertTrue(repo.getSmsIngestionEnabled().first())
            assertEquals(emptySet<String>(), repo.getExcludedIncomeMonths().first())
            assertEquals(emptySet<String>(), repo.getExcludedExpenseMonths().first())
            assertEquals(emptySet<String>(), repo.getNotifiedPatternSignatures())
            assertEquals(null, repo.getLastSurplusPrompt().first())
        }

    @Test
    fun `mark, get and clear notified pattern signatures`() =
        runTest {
            assertEquals(emptySet(), repository.getNotifiedPatternSignatures())
            repository.markPatternNotified("sig_1")
            assertEquals(setOf("sig_1"), repository.getNotifiedPatternSignatures())
            repository.markPatternNotified("sig_2")
            assertEquals(setOf("sig_1", "sig_2"), repository.getNotifiedPatternSignatures())
            repository.clearNotifiedPatternSignatures()
            assertEquals(emptySet(), repository.getNotifiedPatternSignatures())
        }

    @Test
    fun `save and get last surplus prompt`() =
        runTest {
            repository.getLastSurplusPrompt().test {
                assertEquals(null, awaitItem())
                repository.saveLastSurplusPrompt(2026, 11)
                assertEquals(Pair(2026, 11), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `get last surplus prompt returns null when only year or only month is stored`() =
        runTest {
            val dataStore = context.financeSettingsDataStore
            dataStore.edit { preferences ->
                preferences[intPreferencesKey("last_surplus_prompt_year")] = 2026
                preferences.remove(intPreferencesKey("last_surplus_prompt_month"))
            }
            assertEquals(null, repository.getLastSurplusPrompt().first())

            dataStore.edit { preferences ->
                preferences.remove(intPreferencesKey("last_surplus_prompt_year"))
                preferences[intPreferencesKey("last_surplus_prompt_month")] = 11
            }
            assertEquals(null, repository.getLastSurplusPrompt().first())
        }

    @Test
    fun `save and get sms ingestion enabled`() =
        runTest {
            repository.getSmsIngestionEnabled().test {
                assertTrue(awaitItem()) // Default is true
                repository.saveSmsIngestionEnabled(false)
                assertFalse(awaitItem())
                repository.saveSmsIngestionEnabled(true)
                assertTrue(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `getSmsIngestionEnabled handles ClassCastException by emitting default true`() =
        runTest {
            val dataStore = context.financeSettingsDataStore
            dataStore.edit { preferences ->
                preferences[stringPreferencesKey("sms_ingestion_enabled")] = "corrupted"
            }
            assertTrue(repository.getSmsIngestionEnabled().first())
        }
}
