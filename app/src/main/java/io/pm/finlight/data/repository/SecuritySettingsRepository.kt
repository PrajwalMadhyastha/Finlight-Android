package io.pm.finlight

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import io.pm.finlight.data.financeSettingsDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class SecuritySettingsRepository(
    private val dataStore: DataStore<Preferences>,
) : ISecuritySettingsRepository {
    constructor(context: Context) : this(
        context.financeSettingsDataStore,
    )

    companion object {
        private val KEY_APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        private val KEY_PRIVACY_MODE_ENABLED = booleanPreferencesKey("privacy_mode_enabled")
        private val KEY_SIMULATOR_PRIVACY_MODE_ENABLED = booleanPreferencesKey("simulator_privacy_mode_enabled")
    }

    override suspend fun saveAppLockEnabled(isEnabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[KEY_APP_LOCK_ENABLED] = isEnabled
        }
    }

    // A read error (or a wrong-typed value) fails closed for App Lock and Privacy Mode, so the app never
    // opens unauthenticated or shows unmasked amounts because the settings file could not be read.
    // An absent key always means the protection was never switched on.
    override fun getAppLockEnabled(): Flow<Boolean> = booleanFlow(KEY_APP_LOCK_ENABLED, unreadableValue = true)

    override suspend fun savePrivacyModeEnabled(isEnabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[KEY_PRIVACY_MODE_ENABLED] = isEnabled
        }
    }

    override fun getPrivacyModeEnabled(): Flow<Boolean> = booleanFlow(KEY_PRIVACY_MODE_ENABLED, unreadableValue = true)

    override suspend fun saveSimulatorPrivacyModeEnabled(isEnabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[KEY_SIMULATOR_PRIVACY_MODE_ENABLED] = isEnabled
        }
    }

    override fun getSimulatorPrivacyModeEnabled(): Flow<Boolean> =
        booleanFlow(KEY_SIMULATOR_PRIVACY_MODE_ENABLED, unreadableValue = false)

    private fun booleanFlow(
        key: Preferences.Key<Boolean>,
        unreadableValue: Boolean,
    ): Flow<Boolean> =
        dataStore.data
            .map { preferences ->
                try {
                    preferences[key] ?: false
                } catch (_: ClassCastException) {
                    unreadableValue
                }
            }
            .catch { emit(unreadableValue) }
            .distinctUntilChanged()
}
