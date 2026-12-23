package io.pm.finlight.utils

import android.content.Context
import io.mockk.coEvery
import io.mockk.mockkObject
import io.pm.finlight.IFirstLaunchSettingsRepository
import io.pm.finlight.data.DataExportService
import io.pm.finlight.data.model.AppDataBackup
import io.pm.finlight.di.ServiceLocator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onStart
import org.junit.Assert.assertArrayEquals
import java.io.File

/** Fixed sentinel payload standing in for a restored backup_snapshot.gz. */
val RESTORED_SNAPSHOT_BYTES: ByteArray = byteArrayOf(0x52, 0x45, 0x53, 0x54, 0x4F, 0x52, 0x45, 0x44)

/** Stateful in-memory [IFirstLaunchSettingsRepository] with read counters, so multi-step tests see marker writes. */
class FakeFirstLaunchSettingsRepository(
    firstLaunchComplete: Boolean,
    snapshotImportAttempted: Boolean,
) : IFirstLaunchSettingsRepository {
    val firstLaunchComplete = MutableStateFlow(firstLaunchComplete)
    val snapshotImportAttempted = MutableStateFlow(snapshotImportAttempted)
    private val hasSeenOnboarding = MutableStateFlow(false)

    var firstLaunchReads = 0
    var importAttemptedReads = 0

    /** When non-null, [setSnapshotImportAttempted] throws it (restricted to [failMarkerWriteValue] when that is set). */
    var failMarkerWritesWith: Throwable? = null
    var failMarkerWriteValue: Boolean? = null

    /** When non-null, [setFirstLaunchComplete] throws it. */
    var failFirstLaunchWritesWith: Throwable? = null

    override fun getHasSeenOnboarding(): Flow<Boolean> = hasSeenOnboarding

    override suspend fun setHasSeenOnboarding(hasSeen: Boolean) {
        hasSeenOnboarding.value = hasSeen
    }

    override fun getIsFirstLaunchComplete(): Flow<Boolean> = firstLaunchComplete.onStart { firstLaunchReads++ }

    override suspend fun setFirstLaunchComplete() {
        failFirstLaunchWritesWith?.let { throw it }
        firstLaunchComplete.value = true
    }

    override fun getSnapshotImportAttempted(): Flow<Boolean> = snapshotImportAttempted.onStart { importAttemptedReads++ }

    override suspend fun setSnapshotImportAttempted(attempted: Boolean) {
        val failure = failMarkerWritesWith
        if (failure != null && (failMarkerWriteValue == null || failMarkerWriteValue == attempted)) throw failure
        snapshotImportAttempted.value = attempted
    }
}

/** Installs (via [ServiceLocator.setFirstLaunchSettingsRepository]) and returns a fake first-launch repository. */
fun stubFirstLaunchState(
    complete: Boolean,
    importAttempted: Boolean = false,
): FakeFirstLaunchSettingsRepository =
    FakeFirstLaunchSettingsRepository(complete, importAttempted).also {
        ServiceLocator.setFirstLaunchSettingsRepository(it)
    }

/**
 * Writes [bytes] as backup_snapshot.gz, installs `stubFirstLaunchState(complete = false, importAttempted)` and returns
 * the installed fake.
 */
fun arrangePendingRestore(
    context: Context,
    bytes: ByteArray = RESTORED_SNAPSHOT_BYTES,
    importAttempted: Boolean = false,
): FakeFirstLaunchSettingsRepository {
    DataExportService.getSnapshotFile(context).writeBytes(bytes)
    return stubFirstLaunchState(complete = false, importAttempted = importAttempted)
}

/** Asserts that backup_snapshot.gz still holds exactly [expected]. */
fun assertSnapshotBytes(
    context: Context,
    expected: ByteArray = RESTORED_SNAPSHOT_BYTES,
) {
    assertArrayEquals(expected, DataExportService.getSnapshotFile(context).readBytes())
}

/**
 * Mocks [DataExportService] so that `buildBackupData` returns an empty export (an empty database) while
 * `createBackupSnapshot` runs its real, guarded code even if an earlier stub replaced it.
 */
fun stubEmptyBackupExport() {
    mockkObject(DataExportService)
    coEvery { DataExportService.buildBackupData(any()) } returns
        AppDataBackup(
            transactions = emptyList(),
            accounts = emptyList(),
            categories = emptyList(),
            budgets = emptyList(),
            merchantMappings = emptyList(),
        )
    coEvery { DataExportService.createBackupSnapshot(any()) } coAnswers { callOriginal() }
}

/** Files in filesDir that were set aside as unimported restored snapshots. */
fun unimportedSnapshotFiles(context: Context): List<File> =
    context.filesDir
        .listFiles { file -> file.name.startsWith(DataExportService.UNIMPORTED_SNAPSHOT_PREFIX) }
        .orEmpty()
        .sortedBy { it.name }

/** Clears the fake repository, the per-process import state, the snapshot, its temp file and every set-aside file. */
fun clearPendingRestore(context: Context) {
    ServiceLocator.setFirstLaunchSettingsRepository(null)
    DataExportService.resetProcessStateForTest()
    val snapshotFile = DataExportService.getSnapshotFile(context)
    snapshotFile.deleteRecursively()
    File(context.filesDir, "${DataExportService.SNAPSHOT_FILE_NAME}.tmp").delete()
    unimportedSnapshotFiles(context).forEach { it.delete() }
}
