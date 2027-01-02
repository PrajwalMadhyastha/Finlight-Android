package io.pm.finlight

import kotlinx.coroutines.flow.Flow

interface IFirstLaunchSettingsRepository {
    fun getHasSeenOnboarding(): Flow<Boolean>

    suspend fun setHasSeenOnboarding(hasSeen: Boolean)

    fun getIsFirstLaunchComplete(): Flow<Boolean>

    suspend fun setFirstLaunchComplete()

    /**
     * True once a first-launch import attempt of backup_snapshot.gz has started and until the pending restore has
     * durably ended (first launch persisted as complete). False by default (key missing).
     */
    fun getSnapshotImportAttempted(): Flow<Boolean>

    suspend fun setSnapshotImportAttempted(attempted: Boolean)
}
