package io.pm.finlight.utils

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flow
import java.io.IOException

fun throwingPreferencesDataStore(
    error: Throwable = IOException("Disk error"),
): DataStore<Preferences> {
    val mockDataStore = mockk<DataStore<Preferences>>()
    every { mockDataStore.data } returns flow { throw error }
    return mockDataStore
}
