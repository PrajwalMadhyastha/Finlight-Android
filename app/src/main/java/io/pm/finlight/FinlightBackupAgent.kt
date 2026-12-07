// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/FinlightBackupAgent.kt
// =================================================================
package io.pm.finlight

import android.app.backup.BackupAgentHelper
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FileBackupHelper
import android.os.ParcelFileDescriptor
import io.pm.finlight.di.ServiceLocator
import io.pm.finlight.utils.NotificationHelper
import io.pm.finlight.utils.SecureLog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class FinlightBackupAgent : BackupAgentHelper() {
    companion object {
        // A unique tag for Logcat filtering
        private const val TAG = "FinlightBackup"

        // Relative paths from filesDir for DataStore files
        private const val DATASTORE_PREFS_FILE = "datastore/finance_app_settings.preferences_pb"
        private const val DATASTORE_BACKUP_KEY = "finlight_datastore_prefs"
    }

    override fun onCreate() {
        super.onCreate()
        SecureLog.d(TAG, "onCreate: Initializing BackupAgentHelper...")

        // Helper for backing up user DataStore preferences (internal lifecycle state is excluded)
        FileBackupHelper(this, DATASTORE_PREFS_FILE).also {
            addHelper(DATASTORE_BACKUP_KEY, it)
            SecureLog.d(TAG, "onCreate: FileBackupHelper added for DataStore files.")
        }
    }

    override fun onBackup(
        oldState: ParcelFileDescriptor?,
        data: BackupDataOutput?,
        newState: ParcelFileDescriptor?,
    ) {
        SecureLog.d(TAG, "onBackup: Starting backup process...")
        val backupSettingsRepository = ServiceLocator.provideBackupSettingsRepository(applicationContext)

        // Capture timestamp to use for both saving and notification
        val backupTime = System.currentTimeMillis()

        // 1. Save the timestamp
        runBlocking {
            backupSettingsRepository.saveLastBackupTimestamp(backupTime)
        }
        SecureLog.i(TAG, "onBackup: Last backup timestamp saved.")

        // 2. Let the system helpers do their work
        try {
            super.onBackup(oldState, data, newState)
        } catch (e: Exception) {
            SecureLog.e(TAG, "onBackup: System backup helper failed", e)
        }

        // 3. Trigger notification AFTER the backup is complete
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

        SecureLog.d(TAG, "onBackup: Backup process finished.")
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
