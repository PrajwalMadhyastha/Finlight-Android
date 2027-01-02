// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/FinlightBackupAgent.kt
// =================================================================
package io.pm.finlight

import android.app.backup.BackupAgent
import android.app.backup.BackupAgentHelper
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FileBackupHelper
import android.app.backup.FullBackupDataOutput
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.annotation.VisibleForTesting
import io.pm.finlight.data.DataExportService
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.utils.NotificationHelper
import io.pm.finlight.utils.SecureLog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

class FinlightBackupAgent : BackupAgentHelper() {
    companion object {
        // A unique tag for Logcat filtering
        private const val TAG = "FinlightBackup"

        // Relative paths from filesDir for DataStore and snapshot files
        private const val DATASTORE_PREFS_FILE = "datastore/finance_app_settings.preferences_pb"
        private const val DATASTORE_BACKUP_KEY = "finlight_datastore_prefs"
        private const val SNAPSHOT_FILE_NAME = DataExportService.SNAPSHOT_FILE_NAME
        private const val FILES_BACKUP_KEY = "finlight_files"
        private const val SNAPSHOT_TIMEOUT_MS = 30_000L
        private const val SETTING_READ_TIMEOUT_MS = 5_000L
    }

    @VisibleForTesting
    internal var settingReadTimeoutMs: Long = SETTING_READ_TIMEOUT_MS

    override fun onCreate() {
        super.onCreate()
        SecureLog.d(TAG, "onCreate: Initializing BackupAgentHelper...")

        // Helper for backing up user DataStore preferences (internal lifecycle state is excluded)
        FileBackupHelper(this, DATASTORE_PREFS_FILE).also {
            addHelper(DATASTORE_BACKUP_KEY, it)
            SecureLog.d(TAG, "onCreate: FileBackupHelper added for DataStore files.")
        }

        // Retained under stable pre-#459 key for legacy key/value backup/restore compatibility
        FileBackupHelper(this, SNAPSHOT_FILE_NAME).also {
            addHelper(FILES_BACKUP_KEY, it)
            SecureLog.d(TAG, "onCreate: FileBackupHelper added for $SNAPSHOT_FILE_NAME.")
        }
    }

    override fun onFullBackup(data: FullBackupDataOutput?) {
        if (isCloudBackupOptedOut("onFullBackup", isDeviceToDeviceTransfer(data))) return
        performBackupWithSnapshot("onFullBackup") {
            super.onFullBackup(data)
        }
    }

    override fun onBackup(
        oldState: ParcelFileDescriptor?,
        data: BackupDataOutput?,
        newState: ParcelFileDescriptor?,
    ) {
        if (isCloudBackupOptedOut("onBackup", isDeviceToDeviceTransfer(data))) return
        performBackupWithSnapshot("onBackup") {
            super.onBackup(oldState, data, newState)
        }
    }

    private fun isDeviceToDeviceTransfer(data: FullBackupDataOutput?): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            data != null &&
            data.transportFlags and BackupAgent.FLAG_DEVICE_TO_DEVICE_TRANSFER != 0

    private fun isDeviceToDeviceTransfer(data: BackupDataOutput?): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            data != null &&
            data.transportFlags and BackupAgent.FLAG_DEVICE_TO_DEVICE_TRANSFER != 0

    /** True when this run is a cloud backup and the user turned Automatic Daily Backup off. */
    private fun isCloudBackupOptedOut(
        label: String,
        isDeviceTransfer: Boolean,
    ): Boolean {
        if (isDeviceTransfer) return false
        val enabled: Boolean? =
            try {
                runBlocking {
                    withTimeoutOrNull(settingReadTimeoutMs) {
                        ServiceLocator.provideBackupSettingsRepository(applicationContext).getAutoBackupEnabled().first()
                    }
                }
            } catch (e: Exception) {
                SecureLog.e(TAG, "$label: Failed to read automatic backup setting", e)
                true
            }
        if (enabled == null) {
            SecureLog.e(TAG, "$label: Timed out reading automatic backup setting")
        }
        if (enabled == false) {
            SecureLog.i(TAG, "$label: Automatic backup is off; skipping cloud backup.")
        }
        return enabled == false
    }

    private fun performBackupWithSnapshot(
        label: String,
        invokeSuperBackup: () -> Unit,
    ) {
        SecureLog.d(TAG, "$label: Starting backup process...")
        val backupSettingsRepository = ServiceLocator.provideBackupSettingsRepository(applicationContext)

        // 1. Refresh backup_snapshot.gz with a bounded timeout to avoid hanging the backup agent
        val snapshotOk =
            try {
                runBlocking {
                    withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
                        DataExportService.createBackupSnapshot(applicationContext)
                    } ?: false
                }
            } catch (e: Exception) {
                logSnapshotFailure(label, e)
            } catch (e: LinkageError) {
                // e.g. UnsatisfiedLinkError from a native library: settings must still back up below
                logSnapshotFailure(label, e)
            }
        if (!snapshotOk) {
            SecureLog.e(TAG, "$label: Snapshot creation failed or timed out.")
        }

        // 2. Capture timestamp and save only when snapshot creation succeeded
        val backupTime = System.currentTimeMillis()
        if (snapshotOk) {
            try {
                runBlocking { backupSettingsRepository.saveLastBackupTimestamp(backupTime) }
                SecureLog.i(TAG, "$label: Last backup timestamp saved.")
            } catch (e: Exception) {
                SecureLog.e(TAG, "$label: Failed to save last backup timestamp", e)
            }
        }

        // 3. Let the system transport run even if snapshot creation failed so settings still back up
        val transportOk =
            try {
                invokeSuperBackup()
                true
            } catch (e: Exception) {
                SecureLog.e(TAG, "$label: System backup helper failed", e)
                false
            }

        // 4. Notify only when both snapshot creation and transport succeeded
        if (snapshotOk && transportOk) {
            try {
                val notificationsEnabled =
                    runBlocking {
                        backupSettingsRepository.getAutoBackupNotificationEnabled().first()
                    }
                if (notificationsEnabled) {
                    NotificationHelper.showAutoBackupNotification(applicationContext, backupTime)
                }
            } catch (e: Exception) {
                SecureLog.e(TAG, "Failed to send backup notification", e)
            }
        }

        SecureLog.d(TAG, "$label: Backup process finished.")
    }

    private fun logSnapshotFailure(
        label: String,
        error: Throwable,
    ): Boolean {
        SecureLog.e(TAG, "$label: Failed to create backup snapshot", error)
        return false
    }

    override fun onRestore(
        data: BackupDataInput?,
        appVersionCode: Int,
        newState: ParcelFileDescriptor?,
    ) {
        SecureLog.d(TAG, "onRestore: Starting restore process...")
        try {
            super.onRestore(data, appVersionCode, newState)
        } catch (e: Exception) {
            SecureLog.e(TAG, "onRestore: System restore helper failed", e)
        }
        SecureLog.d(TAG, "onRestore: Restore process finished.")
    }
}
